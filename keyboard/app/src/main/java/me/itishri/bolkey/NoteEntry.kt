package me.itishri.bolkey

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** The ways into Quick Note. Each one opens [NoteActivity], which starts the recording. */
object NoteEntry {
    fun intent(ctx: Context) = Intent(ctx, NoteActivity::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pending(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 7, intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** Home-screen widget: one mic button. */
class NoteWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(ctx.packageName, R.layout.note_widget).apply {
            setOnClickPendingIntent(R.id.note_widget, NoteEntry.pending(ctx))
        }
        mgr.updateAppWidget(ids, views)
    }

    companion object {
        /** Ask the launcher to place the widget (Android shows its own "Add" dialog). */
        fun requestPin(ctx: Context): Boolean {
            val mgr = ctx.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!mgr.isRequestPinAppWidgetSupported) return false
            return mgr.requestPinAppWidget(ComponentName(ctx, NoteWidget::class.java), null, null)
        }
    }
}

/** Quick Settings tile. Works on the lock screen too: the sheet shows over it, and saving needs no unlock. */
class NoteTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.note_short)
            updateTile()
        }
    }

    // Android 14+ takes a PendingIntent; Android 10-13 only have the Intent version.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(NoteEntry.pending(this))
        else @Suppress("DEPRECATION") startActivityAndCollapse(NoteEntry.intent(this))
    }

    companion object {
        /** Android 13+: ask to add the tile to Quick Settings (Android shows its own dialog). */
        fun requestAdd(ctx: Context): Boolean {
            if (android.os.Build.VERSION.SDK_INT < 33) return false
            val sbm = ctx.getSystemService(android.app.StatusBarManager::class.java) ?: return false
            sbm.requestAddTileService(ComponentName(ctx, NoteTile::class.java), ctx.getString(R.string.note_short),
                Icon.createWithResource(ctx, R.drawable.ic_mic), ctx.mainExecutor) { }
            return true
        }
    }
}

/** "Quick note" in the app icon's long-press menu. Made in code, so the dev build's app ID works too. */
object Shortcuts {
    fun publish(ctx: Context) {
        runCatching {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            if (sm.dynamicShortcuts.any { it.id == ID }) return
            val s = ShortcutInfo.Builder(ctx, ID)
                .setShortLabel(ctx.getString(R.string.note_short))
                .setLongLabel(ctx.getString(R.string.note_start))
                .setIcon(Icon.createWithResource(ctx, R.drawable.ic_shortcut_note))
                .setIntent(Intent(Intent.ACTION_VIEW).setClass(ctx, NoteActivity::class.java))
                .build()
            sm.addDynamicShortcuts(listOf(s))
        }
    }

    private const val ID = "quick_note"
}
