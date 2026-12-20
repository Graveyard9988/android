package desu.inugram.ui.settings

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import desu.inugram.helpers.LocaleHelper
import desu.inugram.helpers.cloud.SettingsArchive
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.StickerImageView

class SettingsImportConfirmSheet(
    context: Context,
    private val changedMerge: Int,
    private val changedReplace: Int,
    plugins: List<SettingsArchive.Plugin>,
    private val onConfirm: (List<SettingsArchive.Plugin>) -> Unit,
    private val onReplace: (List<SettingsArchive.Plugin>) -> Unit,
) : BottomSheet(context, false) {

    init {
        setApplyBottomPadding(false)
        setApplyTopPadding(false)
        fixNavigationBar(getThemedColor(Theme.key_windowBackgroundWhite))

        var handled = false
        val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val sticker = StickerImageView(context, UserConfig.selectedAccount).apply {
            setStickerNum(9)
            imageReceiver.setAutoRepeat(1)
        }
        if (plugins.isEmpty()) container.addView(sticker, LayoutHelper.createLinear(110, 110, Gravity.CENTER_HORIZONTAL, 0, 26, 0, 0))

        val title = TextView(context).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            typeface = AndroidUtilities.bold()
            text = LocaleController.getString(R.string.InuBackupImportSheetTitle)
        }
        container.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 21, 20, 21, 0))

        val descText = when {
            changedMerge == 0 && changedReplace == 0 -> LocaleController.getString(R.string.InuBackupImportNoChanges)
            changedMerge == 0 -> LocaleHelper.formatPluralString(
                R.plurals.InuBackupImportSheetReplaceOnly,
                changedReplace,
            )
            changedReplace != changedMerge -> buildString {
                append(LocaleHelper.formatPluralString(R.plurals.InuBackupImportSheetChanges, changedMerge))
                append('\n')
                append(LocaleHelper.formatPluralString(R.plurals.InuBackupImportSheetReplaceChanges, changedReplace))
            }
            else -> LocaleHelper.formatPluralString(R.plurals.InuBackupImportSheetChanges, changedMerge)
        }

        val description = TextView(context).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray3))
            setLineSpacing(lineSpacingExtra, lineSpacingMultiplier * 1.1f)
            text = AndroidUtilities.replaceTags(descText)
        }
        container.addView(description, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 28, 7, 28, 0))

        val selected = LinkedHashSet<SettingsArchive.Plugin>()
        if (plugins.isNotEmpty()) {
            val summary = TextView(context).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                text = LocaleController.getString(R.string.InuBackupPluginConsent)
            }
            container.addView(summary, LayoutHelper.createLinear(-1, -2, 0, 20, 16, 20, 8))
            // #if PLUGINS
            val rows = plugins.associateWith { plugin ->
                val engine = if (plugin.engine == "inugram") "JavaScript" else "Python"
                val state = LocaleController.getString(if (plugin.enabled) R.string.InuPluginsEnabled else R.string.InuPullDownActionDisabled)
                val check = CheckBox(context).apply {
                    text = listOfNotNull(plugin.id, plugin.version, engine, state).joinToString(" · ")
                    setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                    isEnabled = false
                    setOnCheckedChangeListener { _, checked -> if (checked) selected.add(plugin) else selected.remove(plugin) }
                }
                val status = TextView(context).apply {
                    text = LocaleController.getString(R.string.InuPluginScanPending)
                    setTextColor(Theme.getColor(Theme.key_dialogTextGray3))
                }
                container.addView(check, LayoutHelper.createLinear(-1, -2, 0, 16, 8, 16, 0))
                container.addView(status, LayoutHelper.createLinear(-1, -2, 0, 24, 0, 24, 8))
                check to status
            }
            var blocked = 0
            container.post {
                desu.inugram.helpers.plugins.PluginBackup.scan(plugins, { !handled && isShowing }) { plugin, review, issue ->
                    val (check, status) = rows.getValue(plugin)
                    check.isEnabled = issue == null
                    if (review.label == R.string.InuPluginScanBlocked) blocked++
                    val labels = listOfNotNull(review.label, issue).distinct().map { LocaleController.getString(it) }
                    status.text = labels.joinToString(" · ")
                    status.setTextColor(Theme.getColor(if (issue != null) Theme.key_text_RedRegular else Theme.key_dialogTextBlue))
                    if (review.result != null && issue == null) {
                        status.setOnClickListener {
                            PluginScanSheet.show(context, null, review.result, plugin.source.toString(Charsets.UTF_8))
                        }
                    }
                    summary.text = LocaleController.getString(R.string.InuBackupPluginConsent) + "\n" +
                        LocaleController.formatString(R.string.InuBackupPluginCount, plugins.size, blocked)
                }
            }
            // #else
            summary.text = LocaleController.getString(R.string.InuPluginsPluginlessBuild) + "\n\n" +
                plugins.joinToString("\n") { listOfNotNull(it.id, it.version, it.engine).joinToString(" · ") }
            // #endif
        }
        if (changedMerge > 0 || plugins.isNotEmpty()) {
            val confirmBtn = TextView(context).apply {
                gravity = Gravity.CENTER
                ellipsize = TextUtils.TruncateAt.END
                isSingleLine = true
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                typeface = AndroidUtilities.bold()
                text = LocaleController.getString(R.string.InuBackupImportSheetApply)
                setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText))
                background = Theme.createSimpleSelectorRoundRectDrawable(
                    AndroidUtilities.dp(8f),
                    Theme.getColor(Theme.key_featuredStickers_addButton),
                    ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite), 120)
                )
                setOnClickListener {
                    if (handled) return@setOnClickListener
                    handled = true
                    dismiss()
                    onConfirm(plugins.filter { it in selected })
                }
            }
            container.addView(confirmBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 14, 28, 14, 6))
        }

        val replaceBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = AndroidUtilities.bold()
            text = LocaleController.getString(R.string.InuBackupImportSheetReplace)
            setTextColor(Theme.getColor(Theme.key_text_RedBold))
            background = Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(8f),
                Color.TRANSPARENT,
                ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_text_RedBold), 120)
            )
            setOnClickListener {
                if (handled) return@setOnClickListener
                handled = true
                dismiss()
                onReplace(plugins.filter { it in selected })
            }
        }
        val replaceTopMargin = if (changedMerge > 0) 8 else 28
        if (plugins.isEmpty() || changedReplace > 0) container.addView(replaceBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 14, replaceTopMargin, 14, 6))

        val cancelBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = AndroidUtilities.bold()
            text = LocaleController.getString(R.string.InuBackupImportSheetCancel)
            setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton))
            background = Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(8f),
                Color.TRANSPARENT,
                ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_featuredStickers_addButton), 120)
            )
            setOnClickListener { dismiss() }
        }
        container.addView(cancelBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 14, 0, 14, 6))

        val scroll = NestedScrollView(context).apply { addView(container) }
        setCustomView(scroll)
    }
}
