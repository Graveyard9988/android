package desu.inugram.helpers.tools

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import desu.inugram.InuConfig
import desu.inugram.helpers.media.AttachVoiceHelper
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.PhotoAlbumPickerActivity
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// entiny: a custom name and thumbnail per file, chosen before sending and applied when the document is built
object FileDressHelper {
    class Dress(val key: String, val originalName: String) {
        var name: String? = null
        var iconPath: String? = null
        val originalBase: String = if (originalName.lastIndexOf('.') > 0) originalName.substringBeforeLast('.') else originalName
        val originalExt: String = if (originalName.lastIndexOf('.') > 0) originalName.substringAfterLast('.') else ""
        var base: String = originalBase
        var ext: String = originalExt
    }

    // entiny: one prompt per send; a second picker callback or a stale dialog can no longer send the same files twice
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "wma", "3gp")

    private class Session(val items: List<Dress>, val send: Runnable) {
        var sent = false
        var dialog: AlertDialog? = null
    }

    private var openSession: Session? = null

    private val pending = ConcurrentHashMap<String, Dress>()

    private fun keyOf(path: String?, uri: Uri?): String? = uri?.toString()?.takeIf { pending.containsKey(it) } ?: path?.takeIf { pending.containsKey(it) }

    @JvmStatic
    fun has(path: String?, uri: Uri?): Boolean = pending.isNotEmpty() && keyOf(path, uri) != null

    @JvmStatic
    fun apply(document: TLRPC.TL_document?, path: String?, uri: Uri?, encrypted: Boolean) {
        if (document == null || pending.isEmpty()) return
        val key = keyOf(path, uri) ?: return
        val dress = pending.remove(key) ?: return
        try {
            dress.name?.trim()?.takeIf { it.isNotEmpty() }?.let { finalName ->
                val attr = document.attributes.firstOrNull { it is TLRPC.TL_documentAttributeFilename } as? TLRPC.TL_documentAttributeFilename
                if (attr != null) attr.file_name = finalName else document.attributes.add(TLRPC.TL_documentAttributeFilename().apply { file_name = finalName })
            }
            dress.iconPath?.let { iconPath ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(iconPath, options)
                var sample = 1
                while (options.outWidth / sample > 640 || options.outHeight / sample > 640) sample *= 2
                val bitmap = BitmapFactory.decodeFile(iconPath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@let
                val thumb = ImageLoader.scaleAndSaveImage(bitmap, 320f, 320f, 80, encrypted)
                bitmap.recycle()
                if (thumb != null) {
                    document.thumbs.clear()
                    document.thumbs.add(thumb)
                    document.flags = document.flags or 1
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun displayName(path: String?, uri: Uri?): String {
        if (uri != null) {
            try {
                ApplicationLoader.applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { return it }
                }
            } catch (_: Throwable) {
            }
            return uri.lastPathSegment ?: "file"
        }
        return path?.let { File(it).name } ?: "file"
    }

    // entiny: returns false when the feature is off so the caller sends right away
    @JvmStatic
    fun prompt(fragment: BaseFragment?, paths: List<String>?, uris: List<Uri>?, send: Runnable): Boolean {
        if (fragment?.parentActivity == null) return false
        // entiny: a single audio file may become a voice message first; picking "as file" continues into the rename card
        val singleAudio = InuConfig.SEND_AS_VOICE.value && uris.isNullOrEmpty() && paths?.size == 1 &&
            AUDIO_EXT.contains(paths[0].substringAfterLast('.', "").lowercase())
        val chat = fragment as? ChatActivity
        if (singleAudio && chat != null && !AttachVoiceHelper.isBypassed()) {
            val shown = AttachVoiceHelper.prompt(chat, paths!![0]) {
                if (!InuConfig.FILE_DRESS.value || !prompt(fragment, paths, uris, send)) send.run()
            }
            if (shown) return true
        }
        if (!InuConfig.FILE_DRESS.value) return false
        val items = ArrayList<Dress>()
        paths?.forEach { items.add(Dress(it, displayName(it, null))) }
        uris?.forEach { items.add(Dress(it.toString(), displayName(null, it))) }
        if (items.isEmpty()) return false
        openSession?.dialog?.dismiss()
        val session = Session(items, send)
        openSession = session
        // entiny: close the attach sheet first; left open it sits over the chat and the plain Send (no icon round-trip to dismiss it) does nothing
        (fragment as? ChatActivity)?.chatAttachAlert?.let { if (it.isShowing) it.dismiss() }
        showList(fragment, session)
        return true
    }

    // entiny: one card per file, icon on the side and the name editable in place, so nothing hides behind nested dialogs
    private fun showList(fragment: BaseFragment, session: Session) {
        if (session.sent || openSession !== session) return
        val context = fragment.parentActivity ?: return
        session.dialog?.dismiss()
        val items = session.items
        val theme = fragment.resourceProvider
        val textColor = Theme.getColor(Theme.key_dialogTextBlack, theme)
        val gray = Theme.getColor(Theme.key_dialogTextGray2, theme)
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, theme)
        val fields = ArrayList<EditText>()
        val extFields = ArrayList<EditText>()
        var dialog: AlertDialog? = null

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(4f), AndroidUtilities.dp(16f), AndroidUtilities.dp(4f))
        }
        for (dress in items) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f))
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(12f), Theme.multAlpha(textColor, 0.06f))
            }
            val icon = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(10f), Theme.multAlpha(accent, 0.15f))
                val bitmap = dress.iconPath?.let { decodePreview(it) }
                if (bitmap != null) setImageBitmap(bitmap) else {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageResource(R.drawable.msg_filehq)
                    setColorFilter(accent)
                }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, AndroidUtilities.dp(10f).toFloat())
                    }
                }
                setOnClickListener {
                    collect(items, fields, extFields)
                    dialog?.dismiss()
                    pickIcon(fragment, { path -> dress.iconPath = path; showList(fragment, session) }, { showList(fragment, session) })
                }
            }
            card.addView(icon, LinearLayout.LayoutParams(AndroidUtilities.dp(56f), AndroidUtilities.dp(56f)))

            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val nameRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val field = EditText(context).apply {
                setText(dress.base)
                setTextColor(textColor)
                setHintTextColor(gray)
                hint = dress.originalBase
                textSize = 15f
                isSingleLine = true
                background = null
                setPadding(0, 0, 0, AndroidUtilities.dp(2f))
            }
            fields.add(field)
            nameRow.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            nameRow.addView(TextView(context).apply {
                text = "."
                setTextColor(gray)
                textSize = 15f
            })
            val extField = EditText(context).apply {
                setText(dress.ext)
                setTextColor(accent)
                setHintTextColor(gray)
                hint = LocaleController.getString(R.string.InuFileDressExtHint)
                textSize = 15f
                isSingleLine = true
                minWidth = AndroidUtilities.dp(36f)
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(6f), Theme.multAlpha(accent, 0.10f))
                setPadding(AndroidUtilities.dp(6f), AndroidUtilities.dp(2f), AndroidUtilities.dp(6f), AndroidUtilities.dp(2f))
                filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            }
            extFields.add(extField)
            nameRow.addView(extField, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            column.addView(nameRow)
            val hint = TextView(context).apply {
                text = LocaleController.getString(if (dress.iconPath != null) R.string.InuFileDressIconSet else R.string.InuFileDressIconHint)
                setTextColor(if (dress.iconPath != null) accent else gray)
                textSize = 12f
            }
            column.addView(hint)
            card.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = AndroidUtilities.dp(12f); rightMargin = AndroidUtilities.dp(12f) })

            if (dress.iconPath != null) {
                val clear = ImageView(context).apply {
                    setImageResource(R.drawable.msg_close)
                    setColorFilter(gray)
                    setOnClickListener {
                        collect(items, fields, extFields)
                        dress.iconPath = null
                        dialog?.dismiss()
                        showList(fragment, session)
                    }
                }
                card.addView(clear, LinearLayout.LayoutParams(AndroidUtilities.dp(28f), AndroidUtilities.dp(28f)))
            }
            list.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = AndroidUtilities.dp(8f) })
        }
        val scroll = ScrollView(context).apply { addView(list) }

        dialog = AlertDialog.Builder(context, theme)
            .setTitle(LocaleController.getString(R.string.InuFileDressTitle))
            .setView(scroll)
            .setPositiveButton(LocaleController.getString(R.string.Send)) { _, _ ->
                if (session.sent) return@setPositiveButton
                session.sent = true
                if (openSession === session) openSession = null
                collect(items, fields, extFields)
                for (d in items) if (d.name != null || d.iconPath != null) pending[d.key] = d
                session.send.run()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel)) { _, _ ->
                session.sent = true
                if (openSession === session) openSession = null
            }
            .create()
        session.dialog = dialog
        dialog?.show()
    }

    private fun collect(items: List<Dress>, fields: List<EditText>, extFields: List<EditText>) {
        items.forEachIndexed { i, d ->
            val base = fields.getOrNull(i)?.text?.toString()?.trim().orEmpty().ifEmpty { d.originalBase }
            val ext = extFields.getOrNull(i)?.text?.toString()?.trim()?.trimStart('.')?.replace(Regex("[\\\\/:*?\"<>|\\s]"), "").orEmpty()
            d.base = base
            d.ext = ext
            val full = if (ext.isNotEmpty()) "$base.$ext" else base
            d.name = full.takeIf { it != d.originalName }
        }
    }

    private fun decodePreview(path: String): android.graphics.Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (_: Throwable) {
        null
    }

    private fun pickIcon(fragment: BaseFragment, done: (String) -> Unit, cancelled: () -> Unit) {
        var picked = false
        val picker = object : PhotoAlbumPickerActivity(PhotoAlbumPickerActivity.SELECT_TYPE_QR, false, false, null) {
            override fun onFragmentDestroy() {
                super.onFragmentDestroy()
                if (!picked) AndroidUtilities.runOnUIThread { cancelled() }
            }
        }
        picker.setMaxSelectedPhotos(1, false)
        picker.setAllowSearchImages(false)
        picker.setDelegate(object : PhotoAlbumPickerActivity.PhotoAlbumPickerActivityDelegate {
            override fun didSelectPhotos(photos: ArrayList<SendMessagesHelper.SendingMediaInfo>, notify: Boolean, scheduleDate: Int) {
                if (picked) return
                val path = photos.firstOrNull()?.path ?: return
                picked = true
                AndroidUtilities.runOnUIThread({ done(path) }, 300)
            }

            override fun startPhotoSelectActivity() {}
        })
        fragment.presentFragment(picker)
    }
}
