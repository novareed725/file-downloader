package com.nova.filedownloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity(), DownloadController.Listener {

    private lateinit var bottomNav: BottomNavigationView
    private var pendingAction: (() -> Unit)? = null
    private var extractJob: Job? = null
    private var progressDialog: AlertDialog? = null
    private var ticker: Handler? = null

    private val storagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingAction
            pendingAction = null
            if (granted) action?.invoke() else toast(getString(R.string.err_permission))
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        DownloadController.init(this)

        bottomNav = findViewById(R.id.bottomNav)
        bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }
        if (savedInstanceState == null) {
            bottomNav.selectedItemId = R.id.tab_download
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        askNotificationPermission()
        handleShareIntent(intent)

        // warm the extraction engine in the background so the first link is fast
        Thread {
            StreamExtractor.warmUp(applicationContext)
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    /** A link shared from another app opens the search screen, prefilled and ready to extract. */
    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val type = intent.type.orEmpty()
        if (!type.startsWith("text/") && type != "*/*") return
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val url = firstUrl(shared)
        intent.action = null
        if (url == null) {
            toast(getString(R.string.err_bad_url))
            return
        }
        openSearch(url, true)
    }

    private fun firstUrl(text: String): String? {
        val match = Regex("https?://\\S+").find(text)
        return if (match != null) FileDownloader.normalizeUrl(match.value) else FileDownloader.normalizeUrl(text)
    }

    override fun onStart() {
        super.onStart()
        DownloadController.addListener(this)
    }

    override fun onStop() {
        DownloadController.removeListener(this)
        super.onStop()
    }

    // ---------- DownloadController.Listener ----------

    override fun onState(state: DownloadController.State) {
        // screens that show progress subscribe on their own
    }

    override fun onLibraryChanged() {
        // the play tab refreshes on its own
    }

    override fun onAutoExtract(pageUrl: String) {
        startExtraction(pageUrl)
    }

    // ---------- navigation ----------

    private fun showTab(itemId: Int) {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        val fragment = when (itemId) {
            R.id.tab_play -> PlayFragment()
            R.id.tab_settings -> SettingsFragment()
            else -> HomeFragment()
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commitAllowingStateLoss()
    }

    fun openSearch(prefill: String?, autoExtract: Boolean) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, SearchFragment.newInstance(prefill, autoExtract))
            .addToBackStack("search")
            .commit()
    }

    fun openWebSearch(platform: String, query: String?) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, WebSearchFragment.newInstance(platform, query))
            .addToBackStack("web_" + platform)
            .commit()
    }

    fun openDownloadSettings() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, DownloadSettingsFragment())
            .addToBackStack("download_settings")
            .commit()
    }

    // ---------- downloads ----------

    fun startDirectDownload(url: String, name: String? = null) {
        runWithStoragePermission { DownloadController.startDirect(this, url, name) }
    }

    fun startOption(result: ExtractResult, option: MediaOption) {
        when {
            option.needsMerge -> runWithStoragePermission {
                DownloadController.startMerged(this, result, option)
            }
            option.url.isBlank() -> toast(getString(R.string.err_no_streams))
            else -> runWithStoragePermission {
                DownloadController.startDirect(this, option.url, mediaFileName(result.title, option))
            }
        }
    }

    // ---------- extraction ----------

    fun startExtraction(pageUrl: String) {
        if (extractJob?.isActive == true) {
            toast(getString(R.string.err_extracting_busy))
            return
        }
        progressDialog?.dismiss()
        progressDialog = AlertDialog.Builder(this)
            .setMessage(getString(R.string.status_extracting))
            .setCancelable(false)
            .show()

        val started = System.currentTimeMillis()
        val handler = Handler(Looper.getMainLooper())
        ticker = handler
        handler.postDelayed(object : Runnable {
            override fun run() {
                val seconds = ((System.currentTimeMillis() - started) / 1000L).toInt()
                progressDialog?.setMessage(
                    getString(R.string.status_extracting) + " (" + seconds + " ث)"
                )
                if (ticker === handler) handler.postDelayed(this, 1000L)
            }
        }, 1000L)

        extractJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    StreamExtractor.listOptions(this@MainActivity, pageUrl)
                }
                dismissProgressDialog()
                if (result.options.isEmpty()) {
                    fail(getString(R.string.err_page_not_file))
                } else {
                    showOptionsDialog(result)
                }
            } catch (e: Exception) {
                dismissProgressDialog()
                val detail = e.message ?: getString(R.string.err_extract_failed)
                fail(getString(R.string.err_page_not_file) + ": " + detail)
            }
        }
    }

    private fun fail(message: String) {
        DownloadController.reportMessage(message, true)
        toast(message)
    }

    private fun dismissProgressDialog() {
        ticker?.removeCallbacksAndMessages(null)
        ticker = null
        try {
            progressDialog?.dismiss()
        } catch (e: Exception) {
            // already gone
        }
        progressDialog = null
    }

    private fun showOptionsDialog(result: ExtractResult) {
        if (isFinishing || isDestroyed) return
        if (result.options.isEmpty()) return
        QualitySheet(this, result).show()
    }

    // ---------- helpers ----------

    fun runWithStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        action()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
