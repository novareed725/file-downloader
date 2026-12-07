package com.nova.filedownloader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.switchmaterial.SwitchMaterial

class DownloadSettingsFragment : Fragment(R.layout.fragment_download_settings) {

    private val store by lazy { SettingsStore(requireContext()) }
    private var container: LinearLayout? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<View>(R.id.btnDsBack).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        container = view.findViewById(R.id.dsContainer)
        render()
    }

    private fun render() {
        val root = container ?: return
        root.removeAllViews()

        row(
            root,
            R.drawable.ic_folder,
            getString(R.string.ds_path),
            getString(R.string.ds_path_value)
        ) { copyPath() }

        row(
            root,
            R.drawable.ic_download,
            getString(R.string.ds_max_tasks),
            getString(R.string.ds_tasks_value, store.maxConcurrent)
        ) { pickTasks() }

        row(
            root,
            R.drawable.ic_speed,
            getString(R.string.ds_speed),
            speedLabel(store.speedLimitKbps)
        ) { pickSpeed() }

        switchRow(
            root,
            R.drawable.ic_link,
            getString(R.string.ds_mobile),
            getString(R.string.ds_mobile_sub),
            store.allowMobileData
        ) { checked -> store.allowMobileData = checked }

        switchRow(
            root,
            R.drawable.ic_bell,
            getString(R.string.ds_notify),
            getString(R.string.ds_notify_sub),
            store.notifyOnComplete
        ) { checked -> store.notifyOnComplete = checked }
    }

    private fun row(
        root: LinearLayout,
        icon: Int,
        title: String,
        value: String,
        action: () -> Unit
    ) {
        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.item_setting_row, root, false)
        view.findViewById<ImageView>(R.id.imgRowIcon).setImageResource(icon)
        view.findViewById<TextView>(R.id.tvRowTitle).text = title
        view.findViewById<TextView>(R.id.tvRowValue).text = value
        view.setOnClickListener { action() }
        root.addView(view)
    }

    private fun switchRow(
        root: LinearLayout,
        icon: Int,
        title: String,
        value: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.item_setting_switch, root, false)
        view.findViewById<ImageView>(R.id.imgRowIcon).setImageResource(icon)
        view.findViewById<TextView>(R.id.tvRowTitle).text = title
        view.findViewById<TextView>(R.id.tvRowValue).text = value
        val switch = view.findViewById<SwitchMaterial>(R.id.switchRow)
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        view.setOnClickListener { switch.isChecked = !switch.isChecked }
        root.addView(view)
    }

    private fun pickTasks() {
        val values = intArrayOf(1, 2, 3)
        val labels = values.map { getString(R.string.ds_tasks_value, it) }.toTypedArray()
        val current = values.indexOf(store.maxConcurrent).coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_max_tasks)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                store.maxConcurrent = values[which]
                render()
                dialog.dismiss()
            }
            .show()
    }

    private fun pickSpeed() {
        val values = intArrayOf(0, 512, 1024, 2048, 5120)
        val labels = values.map { speedLabel(it) }.toTypedArray()
        val current = values.indexOf(store.speedLimitKbps).coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_speed)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                store.speedLimitKbps = values[which]
                render()
                dialog.dismiss()
            }
            .show()
    }

    private fun speedLabel(kbps: Int): String =
        if (kbps <= 0) getString(R.string.ds_speed_unlimited)
        else getString(R.string.ds_speed_value, kbps)

    private fun copyPath() {
        val context = context ?: return
        val path = getString(R.string.ds_path_value)
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("path", path))
        (activity as? MainActivity)?.toast(getString(R.string.copied_path))
    }
}
