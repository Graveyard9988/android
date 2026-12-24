package desu.inugram.helpers.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.Editable
import android.text.SpannedString
import android.text.TextWatcher
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.Components.TranslateAlert3
import desu.inugram.InuConfig
import desu.inugram.helpers.theme.NonIslandHelper
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.helpers.translate.TranslationMenu
import desu.inugram.helpers.translate.TranslationPreferences
import desu.inugram.helpers.translate.engine.EntinyTranslate

object ChatInputMenuHelper {
    private const val MENU_BUTTON_TAG = "inu_chat_input_menu_button"
    private const val MENU_RIPPLE_SIZE_DP = 32

    @JvmStatic
    fun attach(enterView: ChatActivityEnterView) {
        val container = enterView.messageEditTextContainer ?: return
        val context = enterView.context ?: return
        val theme = enterView.parentFragment?.resourceProvider
        val height = ChatActivityEnterView.DEFAULT_HEIGHT
        val placement = IosInputHelper.isButtonPlacement()
        val width = if (placement) IosInputLayout.MENU_BUTTON_WIDTH_DP else height
        val selectorColor = Theme.getColor(Theme.key_listSelector, theme)

        val button = ImageView(context).apply {
            tag = MENU_BUTTON_TAG
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.ic_ab_other)
            contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
            background = if (placement) {
                Theme.createInsetRoundRectDrawable(
                    selectorColor,
                    dp(MENU_RIPPLE_SIZE_DP / 2f).toFloat(),
                    dp((width - MENU_RIPPLE_SIZE_DP) / 2f),
                    dp((height - MENU_RIPPLE_SIZE_DP) / 2f),
                )
            } else {
                NonIslandHelper.createInputButtonSelector(selectorColor)
            }
            setColorFilter(PorterDuffColorFilter(Theme.getColor(Theme.key_glass_defaultIcon, theme), PorterDuff.Mode.SRC_IN))
            visibility = View.GONE
            ScaleStateListAnimator.apply(this)
            setOnClickListener { showMenu(enterView, this) }
        }

        container.addView(button, LayoutHelper.createFrame(width, height, Gravity.BOTTOM or if (LocaleController.isRTL && !placement) Gravity.LEFT else Gravity.RIGHT))
    }

    @JvmStatic
    fun getMenuButton(enterView: ChatActivityEnterView): View? {
        return enterView.messageEditTextContainer?.findViewWithTag<View>(MENU_BUTTON_TAG)
    }

    @JvmStatic
    fun isMenuButtonVisible(enterView: ChatActivityEnterView): Boolean {
        if (!InuConfig.INPUT_TRANSLATE.value) return false
        val button = getMenuButton(enterView) ?: return false
        return button.visibility == View.VISIBLE
    }

    @JvmStatic
    @JvmOverloads
    fun updateVisibility(enterView: ChatActivityEnterView, animated: Boolean = false) {
        val container = enterView.messageEditTextContainer ?: return
        val button = container.findViewWithTag<View>(MENU_BUTTON_TAG) ?: return

        if (!InuConfig.INPUT_TRANSLATE.value) {
            if (button.visibility != View.GONE) {
                button.visibility = View.GONE
                enterView.inu_updateFieldRight()
            }
            return
        }

        val text = enterView.fieldText
        val shouldShow = !TextUtils.isEmpty(text)
        val isCurrentlyVisible = button.visibility == View.VISIBLE

        if (shouldShow == isCurrentlyVisible) return

        if (shouldShow) {
            button.visibility = View.VISIBLE
            enterView.inu_updateFieldRight()
            if (animated) {
                button.alpha = 0f
                button.scaleX = 0.5f
                button.scaleY = 0.5f
                button.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(150)
                    .setListener(null)
                    .start()
            } else {
                button.alpha = 1f
                button.scaleX = 1f
                button.scaleY = 1f
            }
        } else {
            enterView.inu_updateFieldRight()
            if (animated) {
                button.animate()
                    .alpha(0f)
                    .scaleX(0.5f)
                    .scaleY(0.5f)
                    .setDuration(150)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            button.visibility = View.GONE
                        }
                    })
                    .start()
            } else {
                button.visibility = View.GONE
            }
        }
    }

    private fun outgoingLanguage(enterView: ChatActivityEnterView) =
        (enterView.parentFragment?.let { TranslationPreferences.outgoing(it.currentAccount, it.dialogId) } ?: TranslateHelper.outgoingTargetLanguage()).ifEmpty {
            TranslateAlert2.getToLanguage().orEmpty().ifEmpty { "en" }
        }

    @JvmStatic
    fun addPreviewTranslateItem(enterView: ChatActivityEnterView, options: ItemOptions) {
        if (!InuConfig.TRANSLATE_IN_SEND_PREVIEW.value) return
        if (TextUtils.isEmpty(enterView.fieldText)) return
        options.add(R.drawable.msg_translate, LocaleController.getString(R.string.TranslateMessage)) {
            translateText(enterView)
        }
    }

    private fun snapshot(text: CharSequence) = SpannedString(android.text.SpannableStringBuilder(text))

    private class DraftUndo(
        val account: Int, val dialog: Long, val original: SpannedString, val replacement: SpannedString,
        val start: Int, val end: Int,
    ) : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable) = s.removeSpan(this)
    }

    private fun showMenu(enterView: ChatActivityEnterView, anchor: View) {
        // entiny: the share-to comment field has no parent fragment
        val fragment = enterView.parentFragment ?: LaunchActivity.getSafeLastFragment() ?: return
        val activity = fragment as? ChatActivity
        val options = ItemOptions.makeOptions(fragment, anchor)

        if (activity != null) {
            val isPreviewActive = activity.foundWebPage != null || enterView.isMessageWebPageSearchEnabled
            val linkTitle = if (isPreviewActive) {
                LocaleController.getString(R.string.InuDisableLinkPreview)
            } else {
                LocaleController.getString(R.string.InuEnableLinkPreview)
            }
            options.add(R.drawable.msg_link2, linkTitle) {
                activity.inu_toggleLinkPreview()
            }
        }

        val toLang = outgoingLanguage(enterView)
        val transTitle = "${LocaleController.getString(R.string.TranslateMessage)} (${toLang.uppercase()})"
        options.add(R.drawable.msg_translate, transTitle) {
            translateText(enterView)
        }

        val field = enterView.messageEditText
        val draft = field?.text
        val undo = draft?.getSpans(0, draft.length, DraftUndo::class.java)?.singleOrNull()
        if (undo != null && draft != null && snapshot(draft) == undo.replacement && activity != null && activity.currentAccount == undo.account && activity.dialogId == undo.dialog) {
            options.add(R.drawable.msg_edit, LocaleController.getString(R.string.Undo)) {
                if (enterView.parentFragment === activity && activity.currentAccount == undo.account &&
                    activity.dialogId == undo.dialog && field != null && field.text === draft &&
                    draft.getSpanStart(undo) == 0 && snapshot(draft) == undo.replacement && !activity.isPaused) {
                    enterView.setFieldText(undo.original)
                    val length = field.length()
                    field.setSelection(undo.start.coerceIn(0, length), undo.end.coerceIn(0, length))
                }
            }
        }

        if (activity != null && !activity.isSecretChat && InuConfig.TRANSLATE_CHAT_CONTROLS.value) {
            options.add(R.drawable.entiny_translator, LocaleController.getString(R.string.InuTranslateChatControls)) {
                TranslationMenu.open(activity)
            }
        }
        options.add(R.drawable.msg_edit, LocaleController.getString(R.string.InuReplaceText)) {
            showReplaceDialog(enterView)
        }

        options.add(R.drawable.msg_input_attach2, LocaleController.getString(R.string.AttachMenu)) {
            enterView.inu_openAttach()
        }

        options.show()
    }

    private fun translateText(enterView: ChatActivityEnterView) {
        val editText = enterView.messageEditText ?: return
        val anchor = editText.selectionStart
        val focus = editText.selectionEnd
        val selStart = minOf(anchor, focus)
        val selEnd = maxOf(anchor, focus)
        val hasSelection = selStart in 0 until selEnd
        val textToTranslate = if (hasSelection) {
            editText.text.subSequence(selStart, selEnd)
        } else {
            enterView.fieldText
        }
        if (TextUtils.isEmpty(textToTranslate)) return

        val fragment = enterView.parentFragment
        val account = fragment?.currentAccount ?: org.telegram.messenger.UserConfig.selectedAccount
        val dialog = fragment?.dialogId ?: 0L
        val sourceDraft = editText.text
        val original = snapshot(sourceDraft)
        val alert = TranslateAlert3(enterView.context, fragment?.resourceProvider)
            .setToLanguage(outgoingLanguage(enterView))
            .setText(textToTranslate)
            .setOnUse { translated ->
                if (TextUtils.isEmpty(translated) || editText.text !== sourceDraft) return@setOnUse
                if (enterView.parentFragment !== fragment || snapshot(editText.text) != original || (fragment?.dialogId ?: 0L) != dialog) return@setOnUse
                if (fragment != null && (fragment.currentAccount != account || fragment.isPaused || !enterView.isAttachedToWindow)) return@setOnUse
                if (org.telegram.messenger.UserConfig.selectedAccount != account || enterView.messageEditText !== editText) return@setOnUse
                if (hasSelection) {
                    editText.text.replace(selStart, selEnd, translated)
                } else {
                    enterView.setFieldText(translated)
                }
                val current = editText.text
                if (fragment != null && current.isNotEmpty() && current.toString() != original.toString()) {
                    current.setSpan(DraftUndo(account, dialog, original, snapshot(current), anchor, focus), 0, current.length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                }
            }
        if (EntinyTranslate.isActive(account, dialog)) {
            alert.setTranslationRequest { targetLanguage, result ->
                EntinyTranslate.handleDraft(textToTranslate!!, targetLanguage, account, dialog) { value, _ -> result.run(value) }
            }
        }
        alert.show()
    }

    private fun showReplaceDialog(enterView: ChatActivityEnterView) {
        val context = enterView.context ?: return
        val theme = enterView.parentFragment?.resourceProvider

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(8f), dp(24f), dp(8f))
        }

        val findField = EditTextBoldCursor(context).apply {
            background = null
            gravity = (if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
            setLineColors(
                Theme.getColor(Theme.key_dialogInputField, theme),
                Theme.getColor(Theme.key_dialogInputFieldActivated, theme),
                Theme.getColor(Theme.key_text_RedBold, theme),
            )
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, theme))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, theme))
            hint = LocaleController.getString(R.string.InuReplaceTextFind)
            isSingleLine = true
            setCursorColor(Theme.getColor(Theme.key_dialogInputFieldActivated, theme))
            setCursorSize(dp(20f))
            setCursorWidth(1.5f)
        }

        val replaceField = EditTextBoldCursor(context).apply {
            background = null
            gravity = (if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
            setLineColors(
                Theme.getColor(Theme.key_dialogInputField, theme),
                Theme.getColor(Theme.key_dialogInputFieldActivated, theme),
                Theme.getColor(Theme.key_text_RedBold, theme),
            )
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, theme))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, theme))
            hint = LocaleController.getString(R.string.InuReplaceTextWith)
            isSingleLine = true
            setCursorColor(Theme.getColor(Theme.key_dialogInputFieldActivated, theme))
            setCursorSize(dp(20f))
            setCursorWidth(1.5f)
        }

        val editText = enterView.messageEditText
        if (editText != null && editText.selectionStart in 0 until editText.selectionEnd) {
            findField.setText(editText.text.subSequence(editText.selectionStart, editText.selectionEnd))
            findField.setSelection(findField.length())
        }

        layout.addView(findField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))
        layout.addView(replaceField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        AlertDialog.Builder(context, theme)
            .setTitle(LocaleController.getString(R.string.InuReplaceText))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.InuReplaceTextApply)) { _, _ ->
                val find = findField.text?.toString().orEmpty()
                val replacement = replaceField.text?.toString().orEmpty()
                if (find.isNotEmpty()) {
                    val current = enterView.fieldText?.toString().orEmpty()
                    if (current.contains(find)) {
                        enterView.setFieldText(current.replace(find, replacement))
                    }
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }
}

