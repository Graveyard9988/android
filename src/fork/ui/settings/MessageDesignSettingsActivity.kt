package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.ChatInputSizeHelper
import desu.inugram.helpers.chat.WidePostLayout
import desu.inugram.helpers.pillstack.ExchangeRates
import desu.inugram.helpers.pillstack.PillCurrencies
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class MessageDesignSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuMessageDesign)

    private var messagePreview: MessageDesignPreviewCell? = null
    private var widePostsPreview: WideChannelPostsPreviewCell? = null
    private var widePostsInsetSlider: SliderCell? = null
    private var stickerSizeSlider: SliderCell? = null
    private var chatInputTextSizeSlider: SliderCell? = null
    private var messageTimeSizeSlider: SliderCell? = null
    private var textDivider: View? = null

    private val customizeMessagesGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuCustomizeMessages),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuHideReplyBackground, InuConfig.HIDE_REPLY_BACKGROUND),
            ExpandableBoolGroup.Option(R.string.InuDisableReplyCustomColors, InuConfig.DISABLE_REPLY_CUSTOM_COLORS),
            ExpandableBoolGroup.Option(R.string.InuHideReplyBackgroundEmoji, InuConfig.HIDE_REPLY_BACKGROUND_EMOJI),
        ),
        sectionId = SECTION_CUSTOMIZE_MESSAGES,
    )

    private val compactModeGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.CompactMode),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuCompactModeChannels, InuConfig.COMPACT_MODE_CHANNELS),
            ExpandableBoolGroup.Option(R.string.InuCompactModeGroups, InuConfig.COMPACT_MODE_GROUPS),
            ExpandableBoolGroup.Option(R.string.InuCompactModeDms, InuConfig.COMPACT_MODE_DMS),
        ),
        sectionId = SECTION_COMPACT_MODE,
    ).apply { expanded = true }

    override val expandableGroups: List<ExpandableBoolGroup> get() = listOf(customizeMessagesGroup, compactModeGroup)

    override val headerTabs: List<Int> get() = listOf(R.string.InuCategoryAppearance, R.string.InuBubbles, R.string.InuSettingsTabOther)

    override fun headerPreview(tab: Int): View? {
        val context = context ?: return null
        return messagePreview?.takeIf { it.context === context } ?: MessageDesignPreviewCell(context, this).also { messagePreview = it }
    }

    override fun tabOf(itemId: Int): Int = when (itemId) {
        BUTTON_STICKER_SHAPE, SLIDER_STICKER_SIZE, BUTTON_STICKER_TIME, SLIDER_CHAT_INPUT_TEXT_SIZE, SLIDER_MESSAGE_TIME_SIZE -> 0
        TOGGLE_SHOW_SPOILERS_DIRECTLY, BUTTON_TEXT_SPOILER_MODE, TOGGLE_SPOILER_EXTEND_TO_LINE_END, BUTTON_MEDIA_SPOILER_MODE,
        TOGGLE_LINK_PREVIEW_SPOILER, TOGGLE_DISABLE_CHAT_BACKGROUNDS, TOGGLE_DISABLE_CHAT_THEMES, TOGGLE_DISABLE_BG_PARALLAX,
        BUTTON_CLOCK_FORMAT, TOGGLE_SHOW_SECONDS, TOGGLE_DISABLE_ROUNDING, TOGGLE_CURRENCY_LENS, BUTTON_CURRENCY_LENS_TARGET,
        -> TAB_OTHER
        else -> TAB_BUBBLES
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val context = context ?: return
        when (currentTab) {
            TAB_BUBBLES -> {
                items.add(UItem.asHeader(LocaleController.getString(R.string.InuBubbles)))
                addBubbleControls(items)
                addBubbleExtras(context, items)
            }

            TAB_OTHER -> addOtherControls(items)
            else -> {
                addStickerControls(context, items)
                items.add(UItem.asHeader(LocaleController.getString(R.string.InuMessageDesignTextAndTime)))
                addTextControls(context, items)
            }
        }
    }

    private fun addStickerControls(context: Context, items: ArrayList<UItem>) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuStickers)))
        items.add(UItem.asButton(
            BUTTON_STICKER_SHAPE, LocaleController.getString(R.string.InuStickerShape),
            LocaleController.getString(STICKER_SHAPES[InuConfig.STICKER_SHAPE.value.coerceIn(STICKER_SHAPES.indices)]),
        ))
        if (stickerSizeSlider == null) stickerSizeSlider = SliderCell(
            context,
            min = 4f,
            max = 20f,
            defaultValue = InuConfig.STICKER_SIZE.default,
            initialValue = InuConfig.STICKER_SIZE.value,
            title = LocaleController.getString(R.string.InuStickerSize),
            format = { "%.1f".format(it) },
            onChanged = {
                InuConfig.STICKER_SIZE.value = it
                messagePreview?.invalidate()
            },
            onReleased = { NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface) },
        )
        stickerSizeSlider?.updateColors()
        items.add(UItem.asCustom(SLIDER_STICKER_SIZE, stickerSizeSlider))
        items.add(UItem.asButton(
            BUTTON_STICKER_TIME, LocaleController.getString(R.string.InuStickerTimeMode),
            LocaleController.getString(STICKER_TIMES[(InuConfig.STICKER_TIME_MODE.value - 1).coerceIn(STICKER_TIMES.indices)]),
        ))
        items.add(UItem.asShadow(null))
    }

    private fun addBubbleControls(items: ArrayList<UItem>) {
        items.add(UItem.asCheck(
            TOGGLE_HIDE_ONLINE_DOT,
            LocaleController.getString(R.string.InuHideOnlineDot),
        ).setChecked(!InuConfig.SHOW_ONLINE_INDICATOR.value))
        items.add(
            UItem.asCheck(
                TOGGLE_BUBBLE_TAILS,
                LocaleController.getString(R.string.InuBubbleTails),
            ).setChecked(InuConfig.BUBBLE_TAILS.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_COMPACT_EDITED,
                LocaleController.getString(R.string.InuCompactEdited),
            ).setChecked(InuConfig.COMPACT_EDITED.value)
        )
        items.add(
            UItem.asButton(
                BUTTON_EDITED_MESSAGE_DATE_MODE,
                LocaleController.getString(R.string.InuEditedMessageDateMode),
                editedMessageDateModeLabel(InuConfig.EDITED_MESSAGE_DATE_MODE.value),
            )
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_FORWARD_TIME,
                LocaleController.getString(R.string.InuShowForwardTime),
            ).setChecked(InuConfig.SHOW_FORWARD_TIME.value)
        )
        items.add(
            UItem.asButton(
                BUTTON_FORWARD_HEADER_MODE,
                LocaleController.getString(R.string.InuForwardHeaderMode),
                forwardHeaderModeLabel(InuConfig.FORWARD_HEADER_MODE.value),
            )
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_FORWARDS_COUNT,
                LocaleController.getString(R.string.InuShowForwardsCount),
            ).setChecked(InuConfig.SHOW_FORWARDS_COUNT.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_MEDIA_SIZE,
                LocaleController.getString(R.string.InuShowMediaSize),
            ).setChecked(InuConfig.SHOW_MEDIA_SIZE.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SMALL_GIFS,
                LocaleController.getString(R.string.InuSmallGifs),
            ).setChecked(InuConfig.SMALL_GIFS.value)
        )
        items.add(mkTwoLineCheckItem(TOGGLE_COLLAPSE_LONG_MESSAGES, R.string.InuCollapseLongMessages, R.string.InuCollapseLongMessagesInfo, InuConfig.COLLAPSE_LONG_MESSAGES.value))
        items.add(UItem.asShadow(null))
    }

    private fun addBubbleExtras(context: Context, items: ArrayList<UItem>) {
        if (widePostsPreview == null) widePostsPreview = WideChannelPostsPreviewCell(context, this)
        if (widePostsInsetSlider == null) {
            widePostsInsetSlider = SliderCell(
                context,
                min = 0f,
                max = 24f,
                step = 1f,
                defaultValue = InuConfig.WIDE_CHANNEL_POSTS_INSET.default,
                initialValue = InuConfig.WIDE_CHANNEL_POSTS_INSET.value,
                title = LocaleController.getString(R.string.InuWideChannelPostsInset),
                format = { "${it.toInt()}dp" },
                onChanged = {
                    InuConfig.WIDE_CHANNEL_POSTS_INSET.value = it
                    widePostsPreview?.refreshInset()
                },
                onReleased = { reloadChats() },
            )
        } else {
            widePostsInsetSlider?.updateColors()
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuWideChannelPosts)))
        items.add(UItem.asCustom(widePostsPreview))
        items.add(
            UItem.asCheck(
                TOGGLE_WIDE_CHANNEL_POSTS,
                LocaleController.getString(R.string.InuWideChannelPosts),
            ).setChecked(InuConfig.WIDE_CHANNEL_POSTS.value)
        )
        if (InuConfig.WIDE_CHANNEL_POSTS.value) items.add(UItem.asCustom(widePostsInsetSlider))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_CHAT_VIEWS_BOTTOM,
                R.string.InuChatViewsBottom,
                R.string.InuChatViewsBottomInfo,
                InuConfig.CHAT_VIEWS_BOTTOM.value,
                experimental = true,
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuWideChannelPostsFooter)))

        customizeMessagesGroup.addTo(items) { listView?.adapter?.update(true) }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.CompactMode)))
        compactModeGroup.addTo(items) { listView?.adapter?.update(true) }
        items.add(UItem.asShadow(null))
    }

    private fun addOtherControls(items: ArrayList<UItem>) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuSpoilers)))
        items.add(mkTwoLineCheckItem(TOGGLE_SHOW_SPOILERS_DIRECTLY, R.string.InuShowSpoilersDirectly, R.string.InuShowSpoilersDirectlyInfo, InuConfig.SHOW_SPOILERS_DIRECTLY.value))
        if (!InuConfig.SHOW_SPOILERS_DIRECTLY.value) {
            items.add(
                UItem.asButton(
                    BUTTON_TEXT_SPOILER_MODE,
                    LocaleController.getString(R.string.InuTextSpoilerMode),
                    LocaleController.getString(TEXT_SPOILER_MODES[InuConfig.TEXT_SPOILER_MODE.value.coerceIn(TEXT_SPOILER_MODES.indices)]),
                )
            )
            items.add(mkTwoLineCheckItem(TOGGLE_SPOILER_EXTEND_TO_LINE_END, R.string.InuSpoilerExtendToLineEnd, R.string.InuSpoilerExtendToLineEndInfo, InuConfig.SPOILER_EXTEND_TO_LINE_END.value))
            items.add(
                UItem.asButton(
                    BUTTON_MEDIA_SPOILER_MODE,
                    LocaleController.getString(R.string.InuMediaSpoilerMode),
                    LocaleController.getString(MEDIA_SPOILER_MODES[InuConfig.MEDIA_SPOILER_MODE.value.coerceIn(MEDIA_SPOILER_MODES.indices)]),
                )
            )
            items.add(mkTwoLineCheckItem(TOGGLE_LINK_PREVIEW_SPOILER, R.string.InuLinkPreviewSpoiler, R.string.InuLinkPreviewSpoilerInfo, InuConfig.LINK_PREVIEW_SPOILER.value))
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatBackgroundSection)))
        items.add(mkTwoLineCheckItem(TOGGLE_DISABLE_CHAT_BACKGROUNDS, R.string.InuDisableChatBackgrounds, 0, InuConfig.DISABLE_CHAT_BACKGROUNDS.value))
        items.add(mkTwoLineCheckItem(TOGGLE_DISABLE_CHAT_THEMES, R.string.InuDisableChatThemes, 0, InuConfig.DISABLE_CHAT_THEMES.value))
        items.add(mkTwoLineCheckItem(TOGGLE_DISABLE_BG_PARALLAX, R.string.InuDisableBgParallax, 0, InuConfig.DISABLE_BG_PARALLAX.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuFormatting)))
        items.add(
            UItem.asButton(
                BUTTON_CLOCK_FORMAT,
                LocaleController.getString(R.string.InuClockFormat),
                LocaleController.getString(CLOCK_FORMATS[InuConfig.CLOCK_FORMAT.value.coerceIn(CLOCK_FORMATS.indices)]),
            )
        )
        items.add(mkTwoLineCheckItem(TOGGLE_SHOW_SECONDS, R.string.InuShowSeconds, 0, InuConfig.SHOW_SECONDS.value))
        items.add(mkTwoLineCheckItem(TOGGLE_DISABLE_ROUNDING, R.string.InuDisableRounding, R.string.InuDisableRoundingInfo, InuConfig.DISABLE_ROUNDING.value))
        items.add(mkTwoLineCheckItem(TOGGLE_CURRENCY_LENS, R.string.InuCurrencyLens, R.string.InuCurrencyLensInfo, InuConfig.CURRENCY_LENS.value, experimental = true))
        if (InuConfig.CURRENCY_LENS.value) {
            items.add(
                UItem.asButton(
                    BUTTON_CURRENCY_LENS_TARGET,
                    LocaleController.getString(R.string.InuCurrencyLensTarget),
                    PillCurrencies.getTargetCurrencyLabel(InuConfig.CURRENCY_LENS_TARGET.value),
                )
            )
        }
        items.add(UItem.asShadow(null))
    }

    private fun addTextControls(context: Context, items: ArrayList<UItem>) {
        if (chatInputTextSizeSlider == null) chatInputTextSizeSlider = SliderCell(
            context,
            min = ChatInputSizeHelper.MIN_SIZE,
            max = ChatInputSizeHelper.MAX_SIZE,
            defaultValue = InuConfig.CHAT_INPUT_TEXT_SIZE.default.toFloat(),
            initialValue = ChatInputSizeHelper.clamp(InuConfig.CHAT_INPUT_TEXT_SIZE.value.toFloat()),
            step = 1f,
            title = LocaleController.getString(R.string.InuChatInputTextSize),
            format = { it.toInt().toString() },
            onChanged = {
                InuConfig.CHAT_INPUT_TEXT_SIZE.value = it.toInt()
                messagePreview?.updateInputTextSize()
                ChatInputSizeHelper.applyToOpenChats()
            },
        )
        chatInputTextSizeSlider?.updateColors()
        items.add(UItem.asCustom(SLIDER_CHAT_INPUT_TEXT_SIZE, chatInputTextSizeSlider))
        if (textDivider == null) textDivider = View(context)
        textDivider?.setBackgroundColor(Theme.getColor(Theme.key_divider, resourceProvider))
        items.add(UItem.asCustom(textDivider, 1))

        if (messageTimeSizeSlider == null) messageTimeSizeSlider = SliderCell(
            context,
            min = 10f,
            max = 18f,
            defaultValue = InuConfig.MESSAGE_TIME_SIZE.default.toFloat(),
            initialValue = InuConfig.MESSAGE_TIME_SIZE.value.toFloat(),
            step = 1f,
            title = LocaleController.getString(R.string.InuMessageTimeSize),
            format = { it.toInt().toString() },
            onChanged = {
                InuConfig.MESSAGE_TIME_SIZE.value = it.toInt()
                messagePreview?.updateTimeTextSize()
            },
            onReleased = { reloadChats() },
        )
        messageTimeSizeSlider?.updateColors()
        items.add(UItem.asCustom(SLIDER_MESSAGE_TIME_SIZE, messageTimeSizeSlider))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuMessageTimeSizeInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (customizeMessagesGroup.handleClick(item, view) { listView.adapter.update(true) }) return
        if (compactModeGroup.handleClick(item, view) { listView.adapter.update(true) }) return
        when (item.id) {
            BUTTON_STICKER_SHAPE, BUTTON_STICKER_TIME -> {
                val shape = item.id == BUTTON_STICKER_SHAPE
                val setting = if (shape) InuConfig.STICKER_SHAPE else InuConfig.STICKER_TIME_MODE
                val options = if (shape) STICKER_SHAPES else STICKER_TIMES
                val offset = if (shape) 0 else 1
                RadioItemOptions.show(
                    this, view, options.map { LocaleController.getString(it) },
                    (setting.value - offset).coerceIn(options.indices),
                ) { which ->
                    if (setting.value == which + offset) return@show
                    setting.value = which + offset
                    messagePreview?.invalidate()
                    listView.adapter.update(false)
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                }
            }

            TOGGLE_CHAT_VIEWS_BOTTOM -> {
                val new = InuConfig.CHAT_VIEWS_BOTTOM.toggle()
                view.updateSettingsCheck(new)
            }

            TOGGLE_SHOW_FORWARD_TIME -> {
                val new = InuConfig.SHOW_FORWARD_TIME.toggle()
                (view as? TextCheckCell)?.isChecked = new
                messagePreview?.invalidate()
            }

            BUTTON_FORWARD_HEADER_MODE -> RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuForwardHeaderModeRegular),
                    LocaleController.getString(R.string.InuForwardHeaderModeIcon),
                    LocaleController.getString(R.string.InuForwardHeaderModeCompact),
                ),
                InuConfig.FORWARD_HEADER_MODE.value,
            ) { which ->
                if (InuConfig.FORWARD_HEADER_MODE.value == which) return@show
                InuConfig.FORWARD_HEADER_MODE.value = which
                messagePreview?.invalidate()
                listView.adapter.update(false)
            }

            TOGGLE_SHOW_FORWARDS_COUNT -> {
                val new = InuConfig.SHOW_FORWARDS_COUNT.toggle()
                (view as? TextCheckCell)?.isChecked = new
                messagePreview?.invalidate()
            }

            TOGGLE_SHOW_MEDIA_SIZE -> {
                val new = InuConfig.SHOW_MEDIA_SIZE.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_COMPACT_EDITED -> {
                val new = InuConfig.COMPACT_EDITED.toggle()
                (view as? TextCheckCell)?.isChecked = new
                messagePreview?.invalidate()
            }

            BUTTON_EDITED_MESSAGE_DATE_MODE -> RadioItemOptions.show(
                this, view,
                listOf(
                    LocaleController.getString(R.string.InuEditedMessageDateModeTelegram),
                    LocaleController.getString(R.string.InuEditedMessageDateModeEdit),
                    LocaleController.getString(R.string.InuEditedMessageDateModeSend),
                ),
                InuConfig.EDITED_MESSAGE_DATE_MODE.value,
            ) { which ->
                if (InuConfig.EDITED_MESSAGE_DATE_MODE.value == which) return@show
                InuConfig.EDITED_MESSAGE_DATE_MODE.value = which
                messagePreview?.invalidate()
                listView.adapter.update(false)
            }

            TOGGLE_HIDE_ONLINE_DOT -> {
                val show = InuConfig.SHOW_ONLINE_INDICATOR.toggle()
                (view as? TextCheckCell)?.isChecked = !show
                messagePreview?.invalidate()
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, 0)
            }

            TOGGLE_BUBBLE_TAILS -> {
                val new = InuConfig.BUBBLE_TAILS.toggle()
                (view as? TextCheckCell)?.isChecked = new
                messagePreview?.invalidate()
            }

            TOGGLE_SMALL_GIFS -> {
                val new = InuConfig.SMALL_GIFS.toggle()
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
            }

            TOGGLE_COLLAPSE_LONG_MESSAGES -> {
                view.updateSettingsCheck(InuConfig.COLLAPSE_LONG_MESSAGES.toggle())
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
            }

            TOGGLE_WIDE_CHANNEL_POSTS -> {
                val new = InuConfig.WIDE_CHANNEL_POSTS.toggle()
                (view as? TextCheckCell)?.isChecked = new
                widePostsPreview?.setWide(new)
                reloadChats()
                listView.adapter.update(true)
            }

            TOGGLE_SHOW_SPOILERS_DIRECTLY -> {
                view.updateSettingsCheck(InuConfig.SHOW_SPOILERS_DIRECTLY.toggle())
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                listView.adapter.update(true)
            }

            BUTTON_TEXT_SPOILER_MODE -> RadioItemOptions.show(
                this, view,
                TEXT_SPOILER_MODES.map { LocaleController.getString(it) },
                InuConfig.TEXT_SPOILER_MODE.value.coerceIn(TEXT_SPOILER_MODES.indices),
            ) { which ->
                InuConfig.TEXT_SPOILER_MODE.value = which
                listView.adapter.update(true)
            }

            TOGGLE_SPOILER_EXTEND_TO_LINE_END -> view.updateSettingsCheck(InuConfig.SPOILER_EXTEND_TO_LINE_END.toggle())

            BUTTON_MEDIA_SPOILER_MODE -> RadioItemOptions.show(
                this, view,
                MEDIA_SPOILER_MODES.map { LocaleController.getString(it) },
                InuConfig.MEDIA_SPOILER_MODE.value.coerceIn(MEDIA_SPOILER_MODES.indices),
            ) { which ->
                InuConfig.MEDIA_SPOILER_MODE.value = which
                listView.adapter.update(true)
            }

            TOGGLE_LINK_PREVIEW_SPOILER -> view.updateSettingsCheck(InuConfig.LINK_PREVIEW_SPOILER.toggle())

            TOGGLE_DISABLE_CHAT_BACKGROUNDS -> view.updateSettingsCheck(InuConfig.DISABLE_CHAT_BACKGROUNDS.toggle())

            TOGGLE_DISABLE_CHAT_THEMES -> view.updateSettingsCheck(InuConfig.DISABLE_CHAT_THEMES.toggle())

            TOGGLE_DISABLE_BG_PARALLAX -> view.updateSettingsCheck(InuConfig.DISABLE_BG_PARALLAX.toggle())

            BUTTON_CLOCK_FORMAT -> RadioItemOptions.show(
                this, view,
                CLOCK_FORMATS.map { LocaleController.getString(it) },
                InuConfig.CLOCK_FORMAT.value.coerceIn(CLOCK_FORMATS.indices),
            ) { which ->
                InuConfig.CLOCK_FORMAT.value = which
                InuHooks.syncClockFormat()
                listView.adapter.update(true)
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
            }

            TOGGLE_SHOW_SECONDS -> view.updateSettingsCheck(InuConfig.SHOW_SECONDS.toggle())

            TOGGLE_DISABLE_ROUNDING -> view.updateSettingsCheck(InuConfig.DISABLE_ROUNDING.toggle())

            TOGGLE_CURRENCY_LENS -> {
                view.updateSettingsCheck(InuConfig.CURRENCY_LENS.toggle())
                listView.adapter.update(true)
            }

            BUTTON_CURRENCY_LENS_TARGET -> {
                fun pick() {
                    CurrencyPickerActivity.present(this, CurrencyPickerActivity.MODE_TARGET, InuConfig.CURRENCY_LENS_TARGET.value, null) { code ->
                        InuConfig.CURRENCY_LENS_TARGET.value = code
                        listView?.adapter?.update(true)
                    }
                }
                if (ExchangeRates.getCached() != null) pick()
                else ExchangeRates.fetch { if (parentActivity != null) pick() }
            }
        }
    }

    private fun reloadChats() {
        WidePostLayout.invalidate()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
    }

    companion object {
        private const val TAB_BUBBLES = 1
        private const val TAB_OTHER = 2
        private val BUTTON_STICKER_SHAPE = InuUtils.generateId()
        private val SLIDER_STICKER_SIZE = InuUtils.generateId()
        private val BUTTON_STICKER_TIME = InuUtils.generateId()
        private val STICKER_SHAPES = intArrayOf(
            R.string.InuStickerShapeDefault, R.string.InuStickerShapeRounded, R.string.InuStickerShapeMessage,
        )
        private val STICKER_TIMES = intArrayOf(
            R.string.InuStickerTimeModeShow, R.string.InuStickerTimeModeHideTime,
            R.string.InuStickerTimeModeHideIncoming, R.string.InuStickerTimeModeHideCompletely,
        )
        private val SLIDER_CHAT_INPUT_TEXT_SIZE = InuUtils.generateId()
        private val SLIDER_MESSAGE_TIME_SIZE = InuUtils.generateId()
        private val TOGGLE_CHAT_VIEWS_BOTTOM = InuUtils.generateId()
        private val TOGGLE_SHOW_FORWARD_TIME = InuUtils.generateId()
        private val BUTTON_FORWARD_HEADER_MODE = InuUtils.generateId()
        private val TOGGLE_SHOW_FORWARDS_COUNT = InuUtils.generateId()
        private val TOGGLE_SHOW_MEDIA_SIZE = InuUtils.generateId()
        private val TOGGLE_COMPACT_EDITED = InuUtils.generateId()
        private val BUTTON_EDITED_MESSAGE_DATE_MODE = InuUtils.generateId()
        private val TOGGLE_HIDE_ONLINE_DOT = InuUtils.generateId()
        private val TOGGLE_BUBBLE_TAILS = InuUtils.generateId()
        private val TOGGLE_SMALL_GIFS = InuUtils.generateId()
        private val TOGGLE_COLLAPSE_LONG_MESSAGES = InuUtils.generateId()
        private val TOGGLE_WIDE_CHANNEL_POSTS = InuUtils.generateId()
        private val SECTION_CUSTOMIZE_MESSAGES = InuUtils.generateId()
        private val SECTION_COMPACT_MODE = InuUtils.generateId()
        private val TOGGLE_SHOW_SPOILERS_DIRECTLY = InuUtils.generateId()
        private val BUTTON_TEXT_SPOILER_MODE = InuUtils.generateId()
        private val TOGGLE_SPOILER_EXTEND_TO_LINE_END = InuUtils.generateId()
        private val BUTTON_MEDIA_SPOILER_MODE = InuUtils.generateId()
        private val TOGGLE_LINK_PREVIEW_SPOILER = InuUtils.generateId()
        private val TOGGLE_DISABLE_CHAT_BACKGROUNDS = InuUtils.generateId()
        private val TOGGLE_DISABLE_CHAT_THEMES = InuUtils.generateId()
        private val TOGGLE_DISABLE_BG_PARALLAX = InuUtils.generateId()
        private val BUTTON_CLOCK_FORMAT = InuUtils.generateId()
        private val TOGGLE_SHOW_SECONDS = InuUtils.generateId()
        private val TOGGLE_DISABLE_ROUNDING = InuUtils.generateId()
        private val TOGGLE_CURRENCY_LENS = InuUtils.generateId()
        private val BUTTON_CURRENCY_LENS_TARGET = InuUtils.generateId()

        private val TEXT_SPOILER_MODES = intArrayOf(
            R.string.InuTextSpoilerModeDefault,
            R.string.InuTextSpoilerModeSimple,
            R.string.InuTextSpoilerModeEpstein,
        )
        private val MEDIA_SPOILER_MODES = intArrayOf(
            R.string.InuMediaSpoilerModeTelegram,
            R.string.InuMediaSpoilerModePill,
            R.string.InuMediaSpoilerModeCircle,
        )
        private val CLOCK_FORMATS = intArrayOf(
            R.string.InuClockFormatSystem,
            R.string.InuClockFormat12Hour,
            R.string.InuClockFormat24Hour,
        )

        private fun editedMessageDateModeLabel(value: Int): String = when (value) {
            InuConfig.EditedMessageDateModeItem.EDIT_DATE -> LocaleController.getString(R.string.InuEditedMessageDateModeEdit)
            InuConfig.EditedMessageDateModeItem.SEND_DATE -> LocaleController.getString(R.string.InuEditedMessageDateModeSend)
            else -> LocaleController.getString(R.string.InuEditedMessageDateModeTelegram)
        }

        private fun forwardHeaderModeLabel(value: Int): String = when (value) {
            InuConfig.ForwardHeaderModeItem.COMPACT -> LocaleController.getString(R.string.InuForwardHeaderModeCompact)
            InuConfig.ForwardHeaderModeItem.ICON -> LocaleController.getString(R.string.InuForwardHeaderModeIcon)
            else -> LocaleController.getString(R.string.InuForwardHeaderModeRegular)
        }

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "message-design",
            titleRes = R.string.InuMessageDesign,
            iconRes = R.drawable.entiny_message_design,
            factory = ::MessageDesignSettingsActivity,
            parentTitleRes = R.string.InuRootChats,
            entries = listOf(
                SearchRegistry.Entry("sticker-shape", R.string.InuStickerShape, BUTTON_STICKER_SHAPE),
                SearchRegistry.Entry("sticker-size", R.string.InuStickerSize, SLIDER_STICKER_SIZE),
                SearchRegistry.Entry("sticker-time-mode", R.string.InuStickerTimeMode, BUTTON_STICKER_TIME),
                SearchRegistry.Entry("chat-input-text-size", R.string.InuChatInputTextSize, SLIDER_CHAT_INPUT_TEXT_SIZE),
                SearchRegistry.Entry("message-time-size", R.string.InuMessageTimeSize, SLIDER_MESSAGE_TIME_SIZE),
                SearchRegistry.Entry("chat-views-bottom", R.string.InuChatViewsBottom, TOGGLE_CHAT_VIEWS_BOTTOM),
                SearchRegistry.Entry("show-forward-time", R.string.InuShowForwardTime, TOGGLE_SHOW_FORWARD_TIME),
                SearchRegistry.Entry("compact-forwarded", R.string.InuForwardHeaderMode, BUTTON_FORWARD_HEADER_MODE),
                SearchRegistry.Entry("show-forwards-count", R.string.InuShowForwardsCount, TOGGLE_SHOW_FORWARDS_COUNT),
                SearchRegistry.Entry("show-media-size", R.string.InuShowMediaSize, TOGGLE_SHOW_MEDIA_SIZE),
                SearchRegistry.Entry("compact-edited", R.string.InuCompactEdited, TOGGLE_COMPACT_EDITED),
                SearchRegistry.Entry("edited-message-date", R.string.InuEditedMessageDateMode, BUTTON_EDITED_MESSAGE_DATE_MODE),
                SearchRegistry.Entry("show-online-indicator", R.string.InuHideOnlineDot, TOGGLE_HIDE_ONLINE_DOT,
                    aliases = listOf("presence-color-dots", "online-dots", "chat-presence-dots", "chat-online-dots")),
                SearchRegistry.Entry("bubble-tails", R.string.InuBubbleTails, TOGGLE_BUBBLE_TAILS),
                SearchRegistry.Entry("small-gifs", R.string.InuSmallGifs, TOGGLE_SMALL_GIFS),
                SearchRegistry.Entry("collapse-long-messages", R.string.InuCollapseLongMessages, TOGGLE_COLLAPSE_LONG_MESSAGES),
                SearchRegistry.Entry("wide-channel-posts", R.string.InuWideChannelPosts, TOGGLE_WIDE_CHANNEL_POSTS),
                SearchRegistry.Entry("wide-channel-posts-inset", R.string.InuWideChannelPostsInset, TOGGLE_WIDE_CHANNEL_POSTS),
                SearchRegistry.Entry("customize-messages", R.string.InuCustomizeMessages, SECTION_CUSTOMIZE_MESSAGES, Schemas.LEGACY_ENTRY_SLUGS["customize-messages"].orEmpty()),
                SearchRegistry.Entry("show-spoilers-directly", R.string.InuShowSpoilersDirectly, TOGGLE_SHOW_SPOILERS_DIRECTLY),
                SearchRegistry.Entry("text-spoiler-mode", R.string.InuTextSpoilerMode, BUTTON_TEXT_SPOILER_MODE),
                SearchRegistry.Entry("spoiler-extend-to-line-end", R.string.InuSpoilerExtendToLineEnd, TOGGLE_SPOILER_EXTEND_TO_LINE_END),
                SearchRegistry.Entry("media-spoiler-mode", R.string.InuMediaSpoilerMode, BUTTON_MEDIA_SPOILER_MODE),
                SearchRegistry.Entry("link-preview-spoiler", R.string.InuLinkPreviewSpoiler, TOGGLE_LINK_PREVIEW_SPOILER),
                SearchRegistry.Entry("compact-mode-chat-types", R.string.CompactMode, SECTION_COMPACT_MODE),
                SearchRegistry.Entry("disable-chat-backgrounds", R.string.InuDisableChatBackgrounds, TOGGLE_DISABLE_CHAT_BACKGROUNDS),
                SearchRegistry.Entry("disable-chat-themes", R.string.InuDisableChatThemes, TOGGLE_DISABLE_CHAT_THEMES),
                SearchRegistry.Entry("disable-bg-parallax", R.string.InuDisableBgParallax, TOGGLE_DISABLE_BG_PARALLAX),
                SearchRegistry.Entry("clock-format", R.string.InuClockFormat, BUTTON_CLOCK_FORMAT),
                SearchRegistry.Entry("show-seconds", R.string.InuShowSeconds, TOGGLE_SHOW_SECONDS),
                SearchRegistry.Entry("disable-rounding", R.string.InuDisableRounding, TOGGLE_DISABLE_ROUNDING),
                SearchRegistry.Entry("currency-lens", R.string.InuCurrencyLens, TOGGLE_CURRENCY_LENS),
                SearchRegistry.Entry("currency-lens-target", R.string.InuCurrencyLensTarget, BUTTON_CURRENCY_LENS_TARGET),
            ),
        )
    }
}
