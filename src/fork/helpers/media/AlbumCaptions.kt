package desu.inugram.helpers.media

import android.text.SpannableStringBuilder
import android.text.TextUtils
import desu.inugram.InuConfig
import org.telegram.messenger.MediaController.MediaEditState
import org.telegram.messenger.MediaController.SearchImage
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.AnimatedEmojiSpan
import org.telegram.ui.Components.ChatAttachAlert
import org.telegram.ui.PhotoViewer
import java.util.WeakHashMap

object AlbumCaptions {
    private val firstKeys = WeakHashMap<ChatAttachAlert, Any>()
    private val mirroring = WeakHashMap<ChatAttachAlert, Boolean>()

    @JvmStatic
    fun enabled(sheet: ChatAttachAlert): Boolean {
        if (!InuConfig.ALBUM_CAPTIONS.value || sheet.baseFragment !is ChatActivity ||
            sheet.isPhotoPicker || sheet.isPollAttach || sheet.storyMediaPicker || sheet.editingMessageObject != null) return false
        val layout = sheet.currentAttachLayout ?: return false
        return layout === sheet.photoLayout || layout === sheet.photoPreviewLayout
    }

    // entiny: SearchImage shadows the caption field inherited from MediaEditState.
    private fun MediaEditState.text() = if (this is SearchImage) this.caption else caption

    private fun MediaEditState.display(): CharSequence {
        val copy = SpannableStringBuilder(text() ?: "")
        entities?.let { MessageObject.addEntitiesToText(copy, it, false, false, false, false) }
        return copy
    }

    private fun MediaEditState.store(sheet: ChatAttachAlert, value: CharSequence) {
        val copy = arrayOf<CharSequence>(SpannableStringBuilder(value))
        entities = if (value.isEmpty()) null else MediaDataController.getInstance(sheet.currentAccount).getEntities(copy, false)
        val detached = copy[0].takeIf { it.isNotEmpty() }
        if (this is SearchImage) this.caption = detached else caption = detached
    }

    @JvmStatic
    fun changed(sheet: ChatAttachAlert, value: CharSequence) {
        if (!enabled(sheet) || mirroring.containsKey(sheet)) return
        val layout = sheet.photoLayout ?: return
        val key = layout.getSelectedPhotosOrder().firstOrNull() ?: return
        (layout.getSelectedPhotos()[key] as? MediaEditState)?.store(sheet, value)
    }

    @JvmStatic
    fun sync(sheet: ChatAttachAlert, fromViewer: Boolean) {
        if (!enabled(sheet) || mirroring.containsKey(sheet)) return
        val layout = sheet.photoLayout ?: return
        val key = layout.getSelectedPhotosOrder().firstOrNull() ?: run {
            firstKeys.remove(sheet)
            return
        }
        val first = layout.getSelectedPhotos()[key] as? MediaEditState ?: return
        val field = sheet.commentView ?: return
        if (firstKeys.put(sheet, key) == key && !fromViewer) return
        val typed = field.getText() ?: ""
        if (!fromViewer && typed.isNotEmpty() && first.text().isNullOrEmpty() &&
            layout.getSelectedPhotos().values.none { it is MediaEditState && TextUtils.equals(it.text(), typed) }) {
            first.store(sheet, typed)
            return
        }
        mirroring[sheet] = true
        try {
            field.setText(AnimatedEmojiSpan.cloneSpans(first.display(), AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW))
        } finally {
            mirroring.remove(sheet)
        }
    }

    @JvmStatic
    fun rescue(sheet: ChatAttachAlert?): ArrayList<CharSequence>? {
        if (sheet == null || !enabled(sheet) || !sheet.isShowing || sheet.sent) return null
        val layout = sheet.photoLayout ?: return null
        val preview = sheet.photoPreviewLayout?.takeIf { it === sheet.currentAttachLayout }
        preview?.inu_syncAlbumSelection()
        if (PhotoViewer.hasInstance()) {
            PhotoViewer.getInstance().inu_applyAlbumCaption(sheet)
            preview?.inu_syncAlbumSelection()
        }
        val captions = ArrayList<CharSequence>()
        for (key in layout.getSelectedPhotosOrder()) {
            val entry = layout.getSelectedPhotos()[key] as? MediaEditState ?: continue
            if (!entry.text().isNullOrEmpty()) captions.add(entry.display())
        }
        if (captions.isEmpty()) {
            val typed = sheet.commentView?.getText()
            if (!typed.isNullOrEmpty()) captions.add(SpannableStringBuilder(typed))
        }
        return captions.takeIf { it.isNotEmpty() }
    }

    @JvmStatic
    fun mergeDraft(draft: CharSequence?, captions: List<CharSequence>): CharSequence? {
        val result = SpannableStringBuilder(draft ?: "")
        val seen = hashSetOf(result.toString())
        for (caption in captions) {
            if (!seen.add(caption.toString())) continue
            if (result.isNotEmpty()) result.append("\n\n")
            result.append(caption)
        }
        return result.takeIf { it.length > (draft?.length ?: 0) }
    }
}
