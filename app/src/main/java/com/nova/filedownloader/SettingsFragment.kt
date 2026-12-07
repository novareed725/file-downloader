package com.nova.filedownloader

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.concurrent.thread

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private val store by lazy { SettingsStore(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val container = view.findViewById<LinearLayout>(R.id.settingsContainer)
        container.removeAllViews()

        header(container, getString(R.string.group_general))
        row(
            container,
            R.drawable.ic_download,
            getString(R.string.row_download_settings),
            getString(R.string.row_download_settings_value)
        ) { (activity as? MainActivity)?.openDownloadSettings() }
        switchRow(
            container,
            R.drawable.ic_bell,
            getString(R.string.row_notifications),
            getString(R.string.row_notifications_value),
            store.notifyOnComplete
        ) { checked -> store.notifyOnComplete = checked }
        row(
            container,
            R.drawable.ic_moon,
            getString(R.string.row_theme),
            getString(R.string.row_theme_value)
        ) { unavailable() }

        header(container, getString(R.string.group_tools))
        row(
            container,
            R.drawable.ic_restore,
            getString(R.string.row_restore),
            getString(R.string.row_restore_value)
        ) { restoreFiles() }
        row(
            container,
            R.drawable.ic_clean,
            getString(R.string.row_junk),
            getString(R.string.row_junk_value)
        ) { cleanJunk() }
        row(
            container,
            R.drawable.ic_file,
            getString(R.string.row_large),
            getString(R.string.row_large_value)
        ) { showLargeFiles() }

        row(
            container,
            R.drawable.ic_chat,
            getString(R.string.row_whatsapp),
            getString(R.string.row_whatsapp_value)
        ) { (activity as? MainActivity)?.openStatuses() }

        header(container, getString(R.string.group_clean))
        row(
            container,
            R.drawable.ic_lock,
            getString(R.string.row_vault),
            getString(R.string.row_vault_value)
        ) { unavailable() }
        row(
            container,
            R.drawable.ic_bolt,
            getString(R.string.row_boost),
            getString(R.string.row_boost_value)
        ) { unavailable() }
        row(
            container,
            R.drawable.ic_battery,
            getString(R.string.row_battery),
            getString(R.string.row_battery_value)
        ) { unavailable() }
    }

    private fun header(container: LinearLayout, text: String) {
        val context = context ?: return
        val view = TextView(context)
        view.text = text
        view.textSize = 12f
        view.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.setMargins(dp(6), dp(16), dp(6), dp(6))
        view.layoutParams = params
        container.addView(view)
    }

    private fun row(
        container: LinearLayout,
        icon: Int,
        title: String,
        value: String,
        action: () -> Unit
    ) {
        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.item_setting_row, container, false)
        view.findViewById<ImageView>(R.id.imgRowIcon).setImageResource(icon)
        view.findViewById<TextView>(R.id.tvRowTitle).text = title
        view.findViewById<TextView>(R.id.tvRowValue).text = value
        view.setOnClickListener { action() }
        container.addView(view)
    }

    private fun switchRow(
        container: LinearLayout,
        icon: Int,
        title: String,
        value: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.item_setting_switch, container, false)
        view.findViewById<ImageView>(R.id.imgRowIcon).setImageResource(icon)
        view.findViewById<TextView>(R.id.tvRowTitle).text = title
        view.findViewById<TextView>(R.id.tvRowValue).text = value
        val switch = view.findViewById<SwitchMaterial>(R.id.switchRow)
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        view.setOnClickListener { switch.isChecked = !switch.isChecked }
        container.addView(view)
    }

    private fun unavailable() {
        (activity as? MainActivity)?.toast(getString(R.string.feature_unavailable))
    }

    private fun restoreFiles() {
        val main = activity as? MainActivity ?: return
        val appContext = requireContext().applicationContext
        main.runWithStoragePermission {
            thread {
                val added = try {
                    LibraryTools.restoreMissing(appContext)
                } catch (e: Exception) {
                    0
                }
                main.runOnUiThread {
                    main.toast(
                        if (added > 0) getString(R.string.restore_done, added)
                        else getString(R.string.restore_none)
                    )
                }
            }
        }
    }

    private fun cleanJunk() {
        val main = activity as? MainActivity ?: return
        val removed = try {
            LibraryTools.cleanJunk(requireContext().applicationContext)
        } catch (e: Exception) {
            0
        }
        main.toast(getString(R.string.junk_done, removed))
    }

    private fun showLargeFiles() {
        val context = context ?: return
        val items = LibraryTools.downloadsBySize(context)
        if (items.isEmpty()) {
            (activity as? MainActivity)?.toast(getString(R.string.large_none))
            return
        }
        val labels = items.map { it.name + "  ·  " + sizeText(it.size) }.toTypedArray()
        val checked = BooleanArray(items.size)
        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_large_files)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                var removed = 0
                items.forEachIndexed { index, item ->
                    if (checked[index]) {
                        LibraryTools.deleteFile(requireContext().applicationContext, item)
                        removed++
                    }
                }
                (activity as? MainActivity)?.toast(
                    if (removed > 0) getString(R.string.delete_done) else getString(R.string.large_none)
                )
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun sizeText(bytes: Long): String {
        if (bytes <= 0L) return "-"
        val kb = 1024.0
        return when {
            bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
            bytes < 1024L * 1024L * 1024L ->
                String.format(java.util.Locale.US, "%.1f MB", bytes / (kb * kb))
            else -> String.format(java.util.Locale.US, "%.2f GB", bytes / (kb * kb * kb))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
