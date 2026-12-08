package desu.inugram.ui.settings

import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.ActionButtonStyle
import desu.inugram.helpers.theme.GlassGlareHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem

internal object ScreenSettingsHelpers {
    private val KEY_GLASS_PREVIEW = InuUtils.generateId()
    private val KEY_GLASS_SLIDERS = InuUtils.generateId()
    private val KEY_INPUT_PREVIEW = InuUtils.generateId()
    private val GLASS_GLARE_MODES = intArrayOf(R.string.Disable, R.string.Default, R.string.InuGlassGlareSolid)

    fun glassPreviewItem(page: SchemaPageActivity, id: Int): UItem {
        val cell = page.remember(KEY_GLASS_PREVIEW) { GlassPreviewCell(page.context!!, page.resourceProvider) }
        return UItem.asCustom(id, cell)
    }

    fun glassGlareLabel(): String = LocaleController.getString(GLASS_GLARE_MODES[GlassGlareHelper.mode])

    fun showGlassGlare(page: SchemaPageActivity) {
        val ctx = page.context ?: return
        page.showDialog(
            RadioDialogBuilder(ctx, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuGlassGlare))
                .setItems(
                    GLASS_GLARE_MODES.map { RadioDialogBuilder.Item(LocaleController.getString(it)) },
                    GlassGlareHelper.mode,
                ) { _, which ->
                    if (GlassGlareHelper.mode == which) return@setItems
                    GlassGlareHelper.setMode(which)
                    page.peek<GlassPreviewCell>(KEY_GLASS_PREVIEW)?.refreshGlass()
                    page.refresh()
                }.create()
        )
    }

    fun glassSliderItem(
        page: SchemaPageActivity,
        id: Int,
        titleRes: Int,
        setting: InuConfig.IntItem,
        range: IntRange,
        unit: String = "%",
    ): UItem {
        val sliders = page.remember(KEY_GLASS_SLIDERS) { HashMap<InuConfig.IntItem, SliderCell>() }
        val cell = sliders.getOrPut(setting) {
            var changed = false
            SliderCell(
                page.context!!,
                min = range.first.toFloat(),
                max = range.last.toFloat(),
                defaultValue = setting.default.toFloat(),
                initialValue = setting.value.coerceIn(range).toFloat(),
                step = 1f,
                title = LocaleController.getString(titleRes),
                format = { "${it.toInt()}$unit" },
                onChanged = {
                    setting.value = it.toInt()
                    changed = true
                    page.peek<GlassPreviewCell>(KEY_GLASS_PREVIEW)?.refreshGlass()
                },
                onReleased = {
                    if (changed) {
                        changed = false
                        GlassGlareHelper.invalidateLiquidGlass()
                        page.peek<GlassPreviewCell>(KEY_GLASS_PREVIEW)?.refreshGlass()
                        if (setting === InuConfig.LIQUID_GLASS_BLUR) page.showRestart()
                    }
                },
            )
        }
        cell.updateColors()
        return UItem.asCustom(id, cell)
    }

    fun resetGlass(page: SchemaPageActivity) {
        val blurChanged = InuConfig.LIQUID_GLASS_BLUR.value != InuConfig.LIQUID_GLASS_BLUR.default
        val sliders = page.peek<HashMap<InuConfig.IntItem, SliderCell>>(KEY_GLASS_SLIDERS)
        InuConfig.prefs.edit {
            InuConfig.LIQUID_GLASS_ANGLE.unsafeSet(InuConfig.LIQUID_GLASS_ANGLE.default, this)
            InuConfig.LIQUID_GLASS_INTENSITY.unsafeSet(InuConfig.LIQUID_GLASS_INTENSITY.default, this)
            InuConfig.LIQUID_GLASS_TINT.unsafeSet(InuConfig.LIQUID_GLASS_TINT.default, this)
            InuConfig.LIQUID_GLASS_BLUR.unsafeSet(InuConfig.LIQUID_GLASS_BLUR.default, this)
            InuConfig.IOS_BOTTOM_BAR_TRANSPARENCY.unsafeSet(InuConfig.IOS_BOTTOM_BAR_TRANSPARENCY.default, this)
            InuConfig.DISABLE_GLASS_GLARE.unsafeSet(InuConfig.DISABLE_GLASS_GLARE.default, this)
            InuConfig.GLASS_GLARE_SOLID.unsafeSet(InuConfig.GLASS_GLARE_SOLID.default, this)
        }
        sliders?.forEach { (setting, slider) -> slider.updateValue(setting.default.toFloat()) }
        GlassGlareHelper.invalidateLiquidGlass()
        page.peek<GlassPreviewCell>(KEY_GLASS_PREVIEW)?.refreshGlass()
        page.refresh()
        if (blurChanged) page.showRestart()
    }

    fun inputBarPreviewItem(page: SchemaPageActivity, id: Int): UItem {
        val cell = page.remember(KEY_INPUT_PREVIEW) { InputBarPreviewCell(page.context!!, page.resourceProvider) }
        return UItem.asCustom(id, cell)
    }

    fun updateInputPreview(page: SchemaPageActivity) {
        page.peek<InputBarPreviewCell>(KEY_INPUT_PREVIEW)?.updateInputBarState()
    }

    fun actionButtonStyleLabel(): String = when (InuConfig.ACTION_BUTTON_STYLE.value) {
        ActionButtonStyle.NEUTRAL -> LocaleController.getString(R.string.InuActionButtonStyleNeutral)
        ActionButtonStyle.WHITE -> LocaleController.getString(R.string.InuActionButtonStyleWhite)
        else -> LocaleController.getString(R.string.InuActionButtonStyleAccent)
    }

    fun showActionButtonStyle(page: SchemaPageActivity) {
        val ctx = page.context ?: return
        val styleItems = listOf(
            RadioDialogBuilder.Item(LocaleController.getString(R.string.InuActionButtonStyleAccent)),
            RadioDialogBuilder.Item(LocaleController.getString(R.string.InuActionButtonStyleNeutral)),
            RadioDialogBuilder.Item(LocaleController.getString(R.string.InuActionButtonStyleWhite)),
        )
        page.showDialog(
            RadioDialogBuilder(ctx, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuActionButtonStyle))
                .setItems(styleItems, InuConfig.ACTION_BUTTON_STYLE.value) { _, which ->
                    if (InuConfig.ACTION_BUTTON_STYLE.value == which) return@setItems
                    InuConfig.ACTION_BUTTON_STYLE.value = which
                    updateInputPreview(page)
                    page.refresh()
                }.create()
        )
    }

    fun stickerSizeItem(page: SchemaPageActivity, id: Int): UItem {
        val cell = page.remember(id) {
            SliderCell(
                page.context!!,
                min = 4f,
                max = 20f,
                defaultValue = InuConfig.STICKER_SIZE.default,
                initialValue = InuConfig.STICKER_SIZE.value,
                title = LocaleController.getString(R.string.InuStickerSize),
                format = { "%.1f".format(it) },
                onChanged = { InuConfig.STICKER_SIZE.value = it },
            )
        }
        cell.updateColors()
        return UItem.asCustom(id, cell)
    }

    fun stickerTimeModeLabel(): String = when (InuConfig.STICKER_TIME_MODE.value) {
        InuConfig.StickerTimeModeItem.HIDE_TIME -> LocaleController.getString(R.string.InuStickerTimeModeHideTime)
        InuConfig.StickerTimeModeItem.HIDE_FULL -> LocaleController.getString(R.string.InuStickerTimeModeHideCompletely)
        InuConfig.StickerTimeModeItem.HIDE_INCOMING -> LocaleController.getString(R.string.InuStickerTimeModeHideIncoming)
        else -> LocaleController.getString(R.string.InuStickerTimeModeShow)
    }

    fun showStickerTimeMode(page: SchemaPageActivity, anchor: android.view.View) {
        RadioItemOptions.show(
            page, anchor,
            listOf(
                LocaleController.getString(R.string.InuStickerTimeModeShow),
                LocaleController.getString(R.string.InuStickerTimeModeHideTime),
                LocaleController.getString(R.string.InuStickerTimeModeHideIncoming),
                LocaleController.getString(R.string.InuStickerTimeModeHideCompletely),
            ),
            InuConfig.STICKER_TIME_MODE.value - 1,
        ) { which ->
            InuConfig.STICKER_TIME_MODE.value = which + 1
            page.refresh()
        }
    }

    fun stickerShapeItem(page: SchemaPageActivity, id: Int): UItem {
        val cell = page.remember(id) {
            StickerShapeCell(page.context!!) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
            }
        }
        return UItem.asCustom(id, cell)
    }
}
