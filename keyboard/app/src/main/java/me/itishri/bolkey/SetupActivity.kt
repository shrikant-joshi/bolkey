package me.itishri.bolkey

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsetsController

/** Hosts [SettingsUi]: themes the window, forwards back, resume, and folder picks. */
class SetupActivity : Activity(), SettingsHost {
    private lateinit var ui: SettingsUi
    /** First-run setup, shown instead of settings until finished or skipped. */
    private var guide: Onboarding? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Health.installCrashLog(this)
        super.onCreate(savedInstanceState)
        Retired.cleanUp(this)
        val dark = Palette(this).dark
        setTheme(if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        ui = SettingsUi(this, this)
        ui.root.fitsSystemWindows = true
        if (!fromKeyboard(intent)) intent = Intent(intent).apply { removeExtra(EDIT_CLIP); removeExtra(EDIT_SNIPPET) }
        val editing = intent?.hasExtra(EDIT_CLIP) == true || intent?.hasExtra(EDIT_SNIPPET) == true
        if (!editing && Onboarding.needed(this)) {
            guide = Onboarding(this, this) { guide = null; ui.render(); setContentView(ui.root); ui.resume() }
                .also { it.root.fitsSystemWindows = true; setContentView(it.root) }
        } else setContentView(ui.root)
        openEditor(intent)
        window.decorView.post {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
            } else if (!dark) {
                // Android 10: the older flags (the call above does not exist there and would crash).
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        }
    }

    companion object {
        const val EDIT_CLIP = "editClip"; const val EDIT_SNIPPET = "editSnippet"; const val TOKEN = "token"
        /**
         * This screen is open to other apps (it is the launcher icon), so an editor request counts only
         * if it carries the one-time token the keyboard made in this same process.
         */
        @Volatile private var token: String? = null
        fun newToken(): String = java.util.UUID.randomUUID().toString().also { token = it }
        private fun fromKeyboard(i: Intent?): Boolean {
            val t = i?.getStringExtra(TOKEN) ?: return false
            return t == token
        }
    }

    @Deprecated("Fine without predictive back")
    override fun onBackPressed() { if (guide != null || !ui.back()) super.onBackPressed() }

    override fun onResume() { super.onResume(); guide?.resume() ?: ui.resume() }
    override fun onPause() { super.onPause(); guide?.pause() ?: ui.pause() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The keyboard picker is a dialog, so onResume does not fire after it.
        if (hasFocus) guide?.render() ?: ui.render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        guide?.render() ?: ui.render()
    }

    override fun open(intent: Intent) = startActivity(intent)
    override fun pickFolder(requestCode: Int) = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), requestCode)
    override fun pickFolderAt(requestCode: Int, initial: android.net.Uri?) = startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { if (initial != null) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initial) }, requestCode)
    override fun pickFile(requestCode: Int) = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), requestCode)
    override fun createFile(requestCode: Int, name: String, mime: String) = startActivityForResult(
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), requestCode)
    override fun done() { if (intent?.hasExtra(EDIT_CLIP) == true || intent?.hasExtra(EDIT_SNIPPET) == true) finish() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!fromKeyboard(intent)) { intent.removeExtra(EDIT_CLIP); intent.removeExtra(EDIT_SNIPPET) }
        setIntent(intent)
        if (guide != null && (intent.hasExtra(EDIT_CLIP) || intent.hasExtra(EDIT_SNIPPET))) {
            guide?.pause(); guide = null; setContentView(ui.root)
        }
        openEditor(intent)
    }

    /** Opened from the keyboard to edit one clipboard item or snippet. */
    private fun openEditor(i: Intent?) {
        i?.getStringExtra(EDIT_CLIP)?.let { ui.editClip(it) }
        i?.getStringExtra(EDIT_SNIPPET)?.let { k -> ui.editShortcut(k.ifEmpty { null }, prefs(k), fromKeyboard = true) }
    }

    private fun prefs(k: String) = if (k.isEmpty()) null else Prefs(this).shortcuts[k]
    override fun askMic() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    override fun restart() = recreate()
    override fun runOnUi(f: () -> Unit) = runOnUiThread(f)

    @Deprecated("Activity result API is fine for one picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            SettingsUi.PICK_PACK, SettingsUi.PICK_BACKUP_SAVE, SettingsUi.PICK_BACKUP_OPEN -> ui.onFilePicked(requestCode, uri)
            else -> ui.onFolderPicked(requestCode, uri)
        }
    }
}
