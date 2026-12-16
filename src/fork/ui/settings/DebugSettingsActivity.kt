package desu.inugram.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.CrashReporter
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.LogsHelper
import desu.inugram.helpers.SystemInfo
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.LaunchActivity

class DebugSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuLogsAndDebug)

    private var logsRow: View? = null
    private var logsSizeText: TextView? = null
    private var logsSize: Long = -1L
    private var heapRow: View? = null
    private var heapUsageText: TextView? = null

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuLogs)))
        items.add(
            UItem.asCheck(
                TOGGLE_LOGS_ENABLED,
                LocaleController.getString(R.string.InuLogsEnabled),
            ).setChecked(LogsHelper.isEnabled())
        )
        if (LogsHelper.isEnabled()) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_LOGS_REDACT,
                    R.string.InuLogsRedact,
                    R.string.InuLogsRedactInfo,
                    InuConfig.LOGS_REDACT.value,
                )
            )
            items.add(UItem.asCustom(getOrCreateLogsRow()))
            items.add(UItem.asCustom(getOrCreateHeapRow()))
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asButton(BUTTON_COPY_SYSINFO, R.drawable.entiny_about, LocaleController.getString(R.string.InuLogsCopySystemInfo)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_SETTINGS_WEB_LINKS,
                R.string.InuSettingsWebLinks,
                R.string.InuSettingsWebLinksInfo,
                InuConfig.SETTINGS_WEB_LINKS.value,
                slug = "settings-web-links",
            )
        )
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_LOGS_REDACT -> view.updateSettingsCheck(InuConfig.LOGS_REDACT.toggle())

            TOGGLE_SETTINGS_WEB_LINKS -> {
                view.updateSettingsCheck(InuConfig.SETTINGS_WEB_LINKS.toggle())
                SearchRegistry.refreshLinks()
            }

            TOGGLE_LOGS_ENABLED -> {
                if (LogsHelper.isEnabled()) {
                    setLogsEnabled(false, view)
                } else {
                    AlertDialog.Builder(parentActivity ?: return)
                        .setTitle(LocaleController.getString(R.string.InuLogsPrivacyTitle))
                        .setMessage(LocaleController.getString(R.string.InuLogsPrivacyText))
                        .setPositiveButton(LocaleController.getString(R.string.InuLogsEnableAction)) { _, _ -> setLogsEnabled(true, view) }
                        .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                        .show()
                }
            }

            BUTTON_COPY_SYSINFO -> {
                AndroidUtilities.addToClipboard(SystemInfo.build())
                BulletinFactory.of(this).createCopyBulletin(
                    LocaleController.getString(R.string.InuLogsSystemInfoCopied)
                ).show()
            }
        }
    }

    private fun getOrCreateLogsRow(): View {
        logsRow?.let { return it }
        val ctx = context!!
        val row = object : LinearLayout(ctx) {
            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                canvas.drawLine(
                    dp(20f).toFloat(),
                    height - 1f,
                    width.toFloat(),
                    height.toFloat(),
                    Theme.dividerPaint,
                )
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(50f)
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            setPadding(dp(21f), 0, dp(8f), 0)
        }
        val size = TextView(ctx).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            text = logsSizeLabel(logsSize)
        }
        logsSizeText = size
        row.addView(size, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(buildLogsIconButton(ctx, R.drawable.entiny_cache_clear, R.string.InuLogsClear) {
            FileLog.cleanupLogs()
            refreshLogsSize()
            BulletinFactory.of(this).createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.InuLogsCleared),
            ).show()
        })
        row.addView(buildLogsIconButton(ctx, R.drawable.entiny_share_logs, R.string.InuLogsShare) { anchor ->
            showShareMenu(anchor)
        })
        logsRow = row
        refreshLogsSize()
        return row
    }

    private fun buildLogsIconButton(
        ctx: Context, iconRes: Int, contentDescRes: Int, onClick: (anchor: View) -> Unit,
    ): ImageView = ImageView(ctx).apply {
        setImageResource(iconRes)
        setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon), PorterDuff.Mode.MULTIPLY)
        background = Theme.createSelectorDrawable(
            Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP,
        )
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = LocaleController.getString(contentDescRes)
        layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
        setOnClickListener { onClick(this) }
    }

    private fun showShareMenu(anchor: View) {
        val opts = ItemOptions.makeOptions(this, anchor)
        opts.add(R.drawable.msg_archive, LocaleController.getString(R.string.InuLogsShareZip)) {
            val activity = parentActivity as? LaunchActivity ?: return@add
            LogsHelper.shareZip(activity, ::onShareDone)
        }
        opts.add(R.drawable.msg_log, LocaleController.getString(R.string.InuLogsShareCurrent)) {
            val activity = parentActivity as? LaunchActivity ?: return@add
            LogsHelper.shareCurrent(activity, ::onShareDone)
        }
        opts.setGravity(Gravity.END).show()
    }

    private fun setLogsEnabled(enabled: Boolean, view: View) {
        LogsHelper.setEnabled(enabled)
        (view as? TextCheckCell)?.isChecked = enabled
        if (enabled) refreshLogsSize()
        listView?.adapter?.update(true)
    }

    private fun onShareDone(ok: Boolean) {
        if (!ok) BulletinFactory.of(this).createErrorBulletin(
            LocaleController.getString(R.string.InuLogsShareError)
        ).show()
    }

    private fun getOrCreateHeapRow(): View {
        heapRow?.let { refreshHeapUsage(); return it }
        val ctx = context!!
        val row = object : LinearLayout(ctx) {
            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                canvas.drawLine(
                    dp(20f).toFloat(),
                    height - 1f,
                    width.toFloat(),
                    height.toFloat(),
                    Theme.dividerPaint,
                )
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(50f)
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            setPadding(dp(21f), 0, dp(8f), 0)
        }
        val usage = TextView(ctx).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        }
        heapUsageText = usage
        row.addView(usage, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(buildLogsIconButton(ctx, R.drawable.entiny_cache_temp, R.string.InuLogsRunGc) {
            val rt = Runtime.getRuntime()
            rt.gc()
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuLogsGcFinished)).show()
            refreshHeapUsage()
        })
        row.addView(buildLogsIconButton(ctx, R.drawable.entiny_backup_export, R.string.InuLogsMakeHeapDump) {
            confirmAndMakeHeapDump()
        })
        heapRow = row
        refreshHeapUsage()
        return row
    }

    private fun confirmAndMakeHeapDump() {
        val activity = parentActivity as? LaunchActivity ?: return
        AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuLogsMakeHeapDump))
            .setMessage(AndroidUtilities.replaceTags(LocaleController.getString(R.string.InuLogsHeapDumpWarning)))
            .setPositiveButton(LocaleController.getString(R.string.Continue)) { _, _ -> makeHeapDump(activity) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun makeHeapDump(activity: LaunchActivity) {
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_MESSAGE).apply {
            setMessage(LocaleController.getString(R.string.InuLogsMakingHeapDump))
            setCanCancel(false)
        }
        progress.show()
        AndroidUtilities.runOnUIThread({
            var ok = true
            try {
                CrashReporter.dumpAndSaveHeap(activity)
            } catch (e: Throwable) {
                ok = false
                FileLog.e(e)
            } finally {
                progress.dismiss()
                refreshHeapUsage()
            }
            if (!ok) BulletinFactory.of(this).createErrorBulletin(
                LocaleController.getString(R.string.InuLogsShareError)
            ).show()
        }, 150)
    }

    private fun refreshHeapUsage() {
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        heapUsageText?.text = LocaleController.formatString(
            R.string.InuLogsHeapUsage,
            AndroidUtilities.formatFileSize(used),
            AndroidUtilities.formatFileSize(rt.maxMemory()),
        )
    }

    private fun logsSizeLabel(size: Long): String = LocaleController.formatString(
        R.string.InuLogsSize,
        if (size < 0) "…" else AndroidUtilities.formatFileSize(size),
    )

    private fun refreshLogsSize() {
        logsSize = -1L
        logsSizeText?.text = logsSizeLabel(-1L)
        Utilities.globalQueue.postRunnable {
            val size = LogsHelper.computeSize()
            AndroidUtilities.runOnUIThread {
                logsSize = size
                logsSizeText?.text = logsSizeLabel(size)
            }
        }
    }

    companion object {
        private val TOGGLE_LOGS_ENABLED = InuUtils.generateId()
        private val TOGGLE_LOGS_REDACT = InuUtils.generateId()
        private val BUTTON_COPY_SYSINFO = InuUtils.generateId()
        private val TOGGLE_SETTINGS_WEB_LINKS = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "debug",
            titleRes = R.string.InuLogsAndDebug,
            iconRes = R.drawable.entiny_terminal,
            factory = ::DebugSettingsActivity,
            autoCollect = false,
            parentTitleRes = R.string.InuRootSystem,
            entries = listOf(
                SearchRegistry.Entry("copy-system-info", R.string.InuLogsCopySystemInfo, BUTTON_COPY_SYSINFO),
                SearchRegistry.Entry("logs-enabled", R.string.InuLogsEnabled, TOGGLE_LOGS_ENABLED),
                SearchRegistry.Entry("logs-redact", R.string.InuLogsRedact, TOGGLE_LOGS_REDACT),
                SearchRegistry.Entry("settings-web-links", R.string.InuSettingsWebLinks, TOGGLE_SETTINGS_WEB_LINKS),
            ),
        )
    }
}
