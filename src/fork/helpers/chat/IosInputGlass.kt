package desu.inugram.helpers.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import desu.inugram.helpers.theme.NonIslandHelper
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.utils.DrawableUtils
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.ChatActivityEnterViewAnimatedIconView
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProviderThemed

class IosInputGlass {
    @JvmField val recording = IosRecordingGlass()
    @JvmField var nearWidthDp = 0

    private var factory: BlurredBackgroundDrawableViewFactory? = null
    private var colorProvider: BlurredBackgroundColorProviderThemed? = null
    private var whiteSendProvider: BlurredBackgroundColorProviderThemed? = null
    private var accentSendProvider: BlurredBackgroundColorProviderThemed? = null
    private var currentSendProvider: BlurredBackgroundColorProviderThemed? = null

    private var audioVideoFilter: PorterDuffColorFilter? = null
    private var lastAudioVideoColor = 0
    private var audioVideoColorApplied = false

    @JvmField var fieldPill: BlurredBackgroundDrawable? = null
    @JvmField var attach: BlurredBackgroundDrawable? = null
    @JvmField var topView: BlurredBackgroundDrawable? = null
    @JvmField var send: BlurredBackgroundDrawable? = null
    @JvmField var voice: BlurredBackgroundDrawable? = null
    @JvmField var done: BlurredBackgroundDrawable? = null
    @JvmField var emoji: BlurredBackgroundDrawable? = null
    @JvmField var expandStickers: BlurredBackgroundDrawable? = null
    @JvmField var cancelBot: BlurredBackgroundDrawable? = null
    @JvmField var sendSlotAttach: BlurredBackgroundDrawable? = null
    @JvmField var ai: BlurredBackgroundDrawable? = null
    @JvmField var rich: BlurredBackgroundDrawable? = null
    private var recordDelete: BlurredBackgroundDrawable? = null

    fun setFactory(
        v: ChatActivityEnterView,
        factory: BlurredBackgroundDrawableViewFactory?,
        colorProvider: BlurredBackgroundColorProviderThemed?,
        currentAccount: Int,
        resourcesProvider: Theme.ResourcesProvider?,
    ) {
        this.factory = factory
        this.colorProvider = colorProvider
        whiteSendProvider = ActionButtonStyle.createWhiteSendBubbleColorProvider(currentAccount, resourcesProvider)
        accentSendProvider = ActionButtonStyle.createAccentBubbleColorProvider(resourcesProvider)
        send = null
        recordDelete = null
        ensureCreated(v)
        v.doneButton?.inu_actionBubbleColorProvider = sendColorProvider()
    }

    fun sendColorProvider(): BlurredBackgroundColorProviderThemed? =
        ActionButtonStyle.resolveBubbleColorProvider(whiteSendProvider, colorProvider, accentSendProvider)

    fun ensureCreated(v: ChatActivityEnterView) {
        if (!IosInputHelper.isAppearance()) return
        val factory = factory ?: return
        val provider = colorProvider ?: return
        if (send != null) return
        val field = v.messageEditTextContainer ?: return
        val sendSlot = v.sendButtonContainer ?: return
        val textField = v.textFieldContainer ?: return
        val sendProvider = sendColorProvider()
        currentSendProvider = sendProvider
        fieldPill = factory.bubble(field, provider)
        attach = factory.bubble(field, provider)
        emoji = factory.bubble(field, provider)
        topView = factory.bubble(v, provider)
        voice = factory.bubble(sendSlot, sendProvider)
        expandStickers = factory.bubble(sendSlot, provider)
        cancelBot = factory.bubble(sendSlot, provider)
        sendSlotAttach = factory.bubble(sendSlot, provider)
        done = factory.bubble(textField, sendProvider)
        ai = factory.bubble(textField, provider)
        rich = factory.bubble(textField, provider)
        send = factory.bubble(sendSlot, sendProvider)
    }

    fun recordDelete(panel: View): BlurredBackgroundDrawable? {
        if (recordDelete == null && IosInputHelper.isAppearance()) {
            val factory = factory ?: return null
            val provider = colorProvider ?: return null
            recordDelete = factory.bubble(panel, provider)
        }
        return recordDelete
    }

    fun syncSendColor(): BlurredBackgroundColorProviderThemed? {
        if (colorProvider == null) return null
        val target = sendColorProvider()
        if (send != null && target !== currentSendProvider) {
            currentSendProvider = target
            send?.setColorProvider(target)
            voice?.setColorProvider(target)
            done?.setColorProvider(target)
        }
        return target
    }

    fun syncSendButtons(v: ChatActivityEnterView) {
        val sendButton = v.sendButtonInternal as? ChatActivityEnterView.SendButton
        sendButton?.updateColors()
        sendButton?.invalidate()
        v.doneButton?.updateColors()
        v.doneButton?.invalidate()
        val target = syncSendColor() ?: return
        sendButton?.inu_actionBubbleColorProvider = target
        v.doneButton?.inu_actionBubbleColorProvider = target
    }

    fun onResume(v: ChatActivityEnterView) {
        ensureCreated(v)
        syncSendButtons(v)
        updateAudioVideoIconColor(v)
    }

    fun updateColors(v: ChatActivityEnterView) {
        whiteSendProvider?.updateColors()
        accentSendProvider?.updateColors()
        updateAudioVideoIconColor(v)
    }

    fun updateAudioVideoIconColor(v: ChatActivityEnterView) {
        val icon = v.audioVideoSendButton ?: return
        val appearance = IosInputHelper.isAppearance()
        if (appearance) {
            val container = v.audioVideoButtonContainer
            if (container != null && container.background != null) {
                container.background = null
            }
        }
        val color = if (!appearance && (v.audioVideoButtonContainerForbidden || NonIslandHelper.chatElements())) {
            Theme.getColor(Theme.key_glass_defaultIcon, v.resourcesProvider)
        } else {
            ActionButtonStyle.resolveIconColor(v.resourcesProvider)
        }
        if (!audioVideoColorApplied || color != lastAudioVideoColor || audioVideoFilter == null) {
            audioVideoColorApplied = true
            lastAudioVideoColor = color
            audioVideoFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            icon.colorFilter = audioVideoFilter
        }
        if (appearance) {
            v.micOutline?.colorFilter = audioVideoFilter
            v.cameraOutline?.colorFilter = audioVideoFilter
        }
    }

    fun refreshVoiceButton(v: ChatActivityEnterView) {
        if (!IosInputHelper.isAppearance()) return
        syncSendButtons(v)
        updateAudioVideoIconColor(v)
        v.audioVideoButtonContainer?.invalidate()
        val icon = v.audioVideoSendButton ?: return
        icon.setState(
            if (v.isInVideoMode) ChatActivityEnterViewAnimatedIconView.State.VIDEO
            else ChatActivityEnterViewAnimatedIconView.State.VOICE,
            false,
        )
        icon.invalidate()
    }

    fun onHideSendButtonAnimEnd(v: ChatActivityEnterView) {
        if (!IosInputHelper.isAppearance()) return
        v.sendButtonInternal?.visibility = View.GONE
        v.cancelBotButton?.visibility = View.GONE
        v.expandStickersButton?.visibility = View.GONE
    }

    fun drawTextFieldChild(canvas: Canvas, v: ChatActivityEnterView, child: View) {
        if (!IosInputHelper.isAppearance()) return
        when {
            child === v.doneButton -> IosInputHelper.drawBubble(canvas, done, child)
            !IosInputHelper.isButtonPlacement() && child === v.aiButton -> IosInputHelper.drawBubble(canvas, ai, child)
            child === v.richButton -> IosInputHelper.drawBubble(canvas, rich, child)
        }
    }

    fun drawMessageFieldChild(canvas: Canvas, v: ChatActivityEnterView, child: View) {
        if (!IosInputHelper.isAppearance() || recording.isMerging) return
        val placement = IosInputHelper.isButtonPlacement()
        val outsideLeftButton = if (placement) v.attachButton else v.emojiButton
        if (child === outsideLeftButton) {
            IosInputHelper.drawBubble(canvas, if (placement) attach else emoji, child)
        }
    }

    fun drawSendSlotChild(canvas: Canvas, v: ChatActivityEnterView, child: View) {
        if (!IosInputHelper.isAppearance()) return
        when {
            child === v.sendButtonInternal -> {
                if (child.visibility == View.VISIBLE) {
                    drawCorner(canvas, send, child.right, child.bottom, ChatActivityEnterView.DEFAULT_HEIGHT, child.alpha, child.scaleX)
                }
            }
            child === v.expandStickersButton -> IosInputHelper.drawBubbleSquare(canvas, expandStickers, child, ChatActivityEnterView.DEFAULT_HEIGHT)
            child === v.cancelBotButton -> IosInputHelper.drawBubbleSquare(canvas, cancelBot, child, ChatActivityEnterView.DEFAULT_HEIGHT)
            child === v.attachButton -> IosInputHelper.drawBubble(canvas, sendSlotAttach, child)
        }
    }

    fun drawRecordDeleteChild(canvas: Canvas, v: ChatActivityEnterView, panel: View, child: View) {
        if (v.isStories || !IosInputHelper.isAppearance() || recording.isMerging) return
        if (child === v.recordDeleteImageView) {
            IosInputHelper.drawBubble(canvas, recordDelete(panel), child)
        }
    }

    fun drawVoiceButtonBackground(
        canvas: Canvas,
        v: ChatActivityEnterView,
        container: View,
        paint: Paint,
        backgroundRect: RectF,
    ): Boolean {
        if (v.isLiveComment) return false
        val appearance = IosInputHelper.isAppearance()
        if (!appearance && v.audioVideoButtonContainerForbidden) return false
        var s = 1f
        val expand = v.expandStickersButton
        if (expand != null && expand.visibility == View.VISIBLE) {
            s = 1f - expand.alpha
        }
        canvas.save()
        canvas.scale(s, s, container.measuredWidth - dpf2(22f), container.measuredHeight - dpf2(22f))
        val voiceBubble = voice
        val icon = v.audioVideoSendButton
        if (appearance && voiceBubble != null && icon != null) {
            drawCorner(
                canvas,
                voiceBubble,
                container.measuredWidth,
                container.measuredHeight,
                ChatActivityEnterView.DEFAULT_HEIGHT,
                s * icon.alpha,
                icon.scaleX,
            )
        } else {
            val r = dpf2(18f)
            paint.color = ActionButtonStyle.resolveBackgroundColor(v.resourcesProvider)
            val margin = dpf2(4f)
            val size = dpf2(36f)
            backgroundRect.set(
                container.measuredWidth - size - margin,
                container.measuredHeight - size - margin,
                container.measuredWidth - margin,
                container.measuredHeight - margin,
            )
            if (!NonIslandHelper.chatElements()) {
                canvas.drawRoundRect(backgroundRect, r, r, paint)
            }
        }
        canvas.restore()
        return true
    }

    fun drawTopView(canvas: Canvas, child: View) {
        if (!IosInputHelper.isAppearance()) return
        drawTopView(canvas, topView, child)
    }

    fun drawFieldPill(canvas: Canvas, v: ChatActivityEnterView) {
        if (!IosInputHelper.isAppearance()) return
        val fieldPill = fieldPill ?: return
        val container = v.messageEditTextContainer ?: return
        val textField = v.textFieldContainer ?: return
        if (container.width == 0) return

        val placement = IosInputHelper.isButtonPlacement()
        val gapPx = dp(IosInputLayout.gapDp().toFloat())
        val attachBtn = v.attachButton
        val emojiBtn = v.emojiButton
        val outsideLeftButton = when {
            !v.isStories && placement && attachBtn != null && attachBtn.parent === container -> attachBtn
            !v.isStories && !placement && emojiBtn != null -> emojiBtn
            else -> null
        }
        var pillLeft = if (outsideLeftButton != null && outsideLeftButton.visibility == View.VISIBLE && outsideLeftButton.alpha > 0f) {
            outsideLeftButton.right + gapPx
        } else {
            0
        }
        if (pillLeft == 0 && !v.isStories) {
            val recPanel = v.recordedAudioPanel
            val recDelete = v.recordDeleteImageView
            if (recPanel != null && recDelete != null && recPanel.visibility == View.VISIBLE && recPanel.alpha > 0f) {
                pillLeft = recDelete.right + gapPx
            }
        }

        canvas.save()
        canvas.translate((textField.left + container.left).toFloat(), (textField.top + container.top).toFloat())
        val inset = IosInputHelper.bubbleInsetPx()
        val right = container.width - gapPx
        val bottom = container.height - inset
        val button = if (placement) attach else emoji
        if (recording.isMerging && button != null && outsideLeftButton != null && outsideLeftButton.right + gapPx < right) {
            recording.draw(canvas, fieldPill, button, outsideLeftButton.right, gapPx, right, bottom)
        } else {
            fieldPill.setBounds(pillLeft, inset, right, bottom)
            fieldPill.draw(canvas)
        }
        val rc = v.recordCircle
        if (recording.isActive && v.isRecordingAudioVideo && rc != null &&
            rc.rimK > 0.003f && SystemClock.uptimeMillis() - rc.rimFrameMs <= 100L
        ) {
            val inputContainer = v.findInputViewsContainer()
            if (inputContainer != null && !inputContainer.drawInputBackground && inputContainer.voiceRimDrawer != null &&
                rc.rimEligible() && canvas.isHardwareAccelerated
            ) {
                inputContainer.voiceRimDrawer.draw(canvas, fieldPill.paddedBounds)
            } else {
                recording.drawPulse(
                    canvas,
                    fieldPill.paddedBounds,
                    Theme.getColor(Theme.key_telegram_color, v.resourcesProvider),
                    rc.rimK,
                    rc.bigWaveDrawable.amplitude,
                )
            }
        }
        canvas.restore()
    }

    private fun BlurredBackgroundDrawableViewFactory.bubble(
        view: View,
        provider: BlurredBackgroundColorProviderThemed?,
    ): BlurredBackgroundDrawable =
        create(view, provider).setRadius(dp(RADIUS_DP.toFloat()).toFloat())

    companion object {
        private const val RADIUS_DP = 22

        @JvmStatic
        fun drawCorner(
            canvas: Canvas,
            bubble: BlurredBackgroundDrawable?,
            right: Int,
            bottom: Int,
            sizeDp: Int,
            alpha: Float,
            scale: Float,
        ) {
            if (bubble == null) return
            val size = dp(sizeDp.toFloat())
            val inset = dp(2f)
            bubble.setBounds(right - size + inset, bottom - size + inset, right - inset, bottom - inset)
            bubble.alpha = (255 * alpha).toInt()
            DrawableUtils.drawWithScale(canvas, bubble, scale)
        }

        @JvmStatic
        fun drawTopView(canvas: Canvas, bubble: BlurredBackgroundDrawable?, child: View) {
            if (bubble == null || child.visibility != View.VISIBLE || child.alpha <= 0) return
            val translationY = child.translationY.toInt()
            bubble.setRadius(child.height / 2f)
            bubble.setBounds(child.left, child.top + translationY, child.right, child.bottom + translationY)
            bubble.alpha = (255 * child.alpha).toInt()
            bubble.draw(canvas)
        }

        @JvmStatic
        fun attachPreviewSendButton(
            factory: BlurredBackgroundDrawableViewFactory,
            previewButton: ChatActivityEnterView.SendButton,
            anchorButton: ChatActivityEnterView.SendButton,
        ): BlurredBackgroundDrawable? {
            if (anchorButton.shouldDrawInternalCircle()) return null
            val provider = anchorButton.inu_actionBubbleColorProvider ?: return null
            val drawable = factory.create(previewButton, provider)
            previewButton.setBlurredBackgroundDrawable(drawable)
            return drawable
        }
    }
}
