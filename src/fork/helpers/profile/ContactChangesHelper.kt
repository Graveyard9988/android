package desu.inugram.helpers.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.ImageSpan
import android.view.View
import android.widget.ImageView
import org.telegram.messenger.Utilities
import android.util.Base64
import java.io.ByteArrayOutputStream
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLoader
import desu.inugram.InuConfig
import desu.inugram.helpers.InuDatabaseHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment

object ContactChangesHelper {
    const val FIELD_FIRST_NAME = "first_name"
    const val FIELD_LAST_NAME = "last_name"
    const val FIELD_USERNAME = "username"
    const val FIELD_BIO = "bio"
    const val FIELD_PHOTO = "photo"

    @JvmStatic
    fun onUserChanged(account: Int, old: TLRPC.User?, new: TLRPC.User) {
        if (!new.bot && !new.deleted && !new.self) desu.inugram.helpers.security.SavedLastSeen.record(account, new.id, new.status)
        if (!InuConfig.SAVE_USER_INFO.value || old == null || old === new || old is TLRPC.TL_userEmpty || new is TLRPC.TL_userEmpty) return
        val date = (System.currentTimeMillis() / 1000L).toInt()
        val changes = ArrayList<Triple<String, String?, String?>>()
        if (old.first_name.orEmpty() != new.first_name.orEmpty()) changes.add(Triple(FIELD_FIRST_NAME, old.first_name, new.first_name))
        if (old.last_name.orEmpty() != new.last_name.orEmpty()) changes.add(Triple(FIELD_LAST_NAME, old.last_name, new.last_name))
        if (old.username.orEmpty() != new.username.orEmpty()) changes.add(Triple(FIELD_USERNAME, old.username, new.username))
        if ((old.photo?.photo_id ?: 0L) != (new.photo?.photo_id ?: 0L)) changes.add(Triple(FIELD_PHOTO, null, null))
        val previous = old.photo?.takeIf {
            it.photo_id != 0L && old.contact && !old.self && !old.bot && !new.min && InuConfig.SAVE_CONTACT_PHOTOS.value
        }
        write(account, new.id, changes, date, previous)
    }

    @JvmStatic
    fun onFullUserChanged(account: Int, userId: Long, old: TLRPC.UserFull?, new: TLRPC.UserFull?) {
        if (!InuConfig.SAVE_USER_INFO.value || old == null || new == null) return
        if (old.about.orEmpty() == new.about.orEmpty()) return
        val date = (System.currentTimeMillis() / 1000L).toInt()
        write(account, userId, listOf(Triple(FIELD_BIO, old.about, new.about)), date)
    }

    private fun write(account: Int, userId: Long, changes: List<Triple<String, String?, String?>>, date: Int, previous: TLRPC.UserProfilePhoto? = null) {
        if (changes.isEmpty()) return
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            val db = storage.database ?: return@postRunnable
            for ((field, oldValue, newValue) in changes) {
                val thumbnail = if (field == FIELD_PHOTO && previous != null &&
                    InuConfig.SAVE_USER_INFO.value && InuConfig.SAVE_CONTACT_PHOTOS.value
                ) encodePhoto(account, previous) else null
                InuDatabaseHelper.saveContactChange(db, userId, field, thumbnail ?: oldValue, newValue, date)
                if (thumbnail != null) InuDatabaseHelper.trimContactPhotos(db, userId)
            }
        }
    }

    private fun encodePhoto(account: Int, photo: TLRPC.UserProfilePhoto): String? = runCatching {
        val quality = InuConfig.CONTACT_PHOTO_QUALITY.value.takeIf { it in 0..2 } ?: 0
        val limit = when (quality) {
            2 -> 1280
            1 -> 320
            else -> 96
        }
        val locations = listOfNotNull(photo.photo_big.takeIf { quality > 0 }, photo.photo_small)
        for (location in locations) {
            val encoded = runCatching cached@{
                val file = FileLoader.getInstance(account).getPathToAttach(location, true)
                if (!file.isFile || file.length() !in 1L..4194304L) return@cached null
                val bytes = file.readBytes()
                val bitmap = decodePhoto(bytes, limit) ?: return@cached null
                if (quality == 2 && bytes.size <= 1048576) Base64.encodeToString(bytes, Base64.NO_WRAP)
                else compressPhoto(bitmap, limit)
            }.getOrNull()
            if (encoded != null) return encoded
        }
        val thumb = photo.stripped_thumb?.takeIf { it.size > 3 } ?: return null
        compressPhoto(ImageLoader.getStrippedPhotoBitmap(thumb, null) ?: return null, 96)
    }.getOrNull()

    private fun decodePhoto(bytes: ByteArray, limit: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth !in 1..4096 || options.outHeight !in 1..4096) return null
        val side = maxOf(options.outWidth, options.outHeight)
        while (side / options.inSampleSize >= limit * 2) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun compressPhoto(bitmap: Bitmap, limit: Int): String? {
        val scale = minOf(1f, limit.toFloat() / maxOf(bitmap.width, bitmap.height))
        val preview = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        val bytes = ByteArrayOutputStream()
        if (!preview.compress(Bitmap.CompressFormat.JPEG, if (limit == 96) 82 else 90, bytes)) return null
        if (bytes.size() > 1048576) return null
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    private fun openPhoto(fragment: BaseFragment, value: String) {
        Utilities.globalQueue.postRunnable {
            val bitmap = runCatching { decodePhoto(Base64.decode(value, Base64.NO_WRAP), 1024) }.getOrNull()
                ?: return@postRunnable
            AndroidUtilities.runOnUIThread {
                val activity = fragment.parentActivity ?: return@runOnUIThread
                if (!InuConfig.SAVE_CONTACT_PHOTOS.value || !InuConfig.SAVE_USER_INFO.value) return@runOnUIThread
                val image = ImageView(activity).apply {
                    adjustViewBounds = true
                    setImageBitmap(bitmap)
                }
                AlertDialog.Builder(activity).setView(image)
                    .setPositiveButton(LocaleController.getString(R.string.OK), null).show()
            }
        }
    }

    @JvmStatic
    fun showLog(fragment: BaseFragment, account: Int, userId: Long) {
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            val db = storage.database ?: return@postRunnable
            val rows = InuDatabaseHelper.loadContactChanges(db, userId)
            val photos = if (InuConfig.SAVE_CONTACT_PHOTOS.value) rows.mapIndexedNotNull { index, row ->
                if (row.field != FIELD_PHOTO) return@mapIndexedNotNull null
                val value = row.oldValue ?: return@mapIndexedNotNull null
                runCatching {
                    val bytes = Base64.decode(value, Base64.NO_WRAP)
                    decodePhoto(bytes, 96)?.let { index to it }
                }.getOrNull()
            }.toMap() else emptyMap()
            AndroidUtilities.runOnUIThread {
                val activity = fragment.parentActivity ?: return@runOnUIThread
                val text: CharSequence = if (rows.isEmpty()) {
                    LocaleController.getString(R.string.InuContactChangesEmpty)
                } else {
                    SpannableStringBuilder().apply {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) append("\n\n")
                            append(formatRow(row))
                            photos[index]?.let { bitmap ->
                                val drawable = BitmapDrawable(activity.resources, bitmap)
                                val size = AndroidUtilities.dp(80f)
                                drawable.setBounds(0, 0, size, size)
                                append("\n\uFFFC")
                                setSpan(object : ClickableSpan() {
                                    override fun onClick(widget: View) {
                                        row.oldValue?.let { openPhoto(fragment, it) }
                                    }
                                }, length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                setSpan(ImageSpan(drawable), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        }
                    }
                }
                AlertDialog.Builder(activity)
                    .setTitle(LocaleController.getString(R.string.InuContactChanges))
                    .setMessage(text)
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show()
            }
        }
    }

    private fun formatRow(row: InuDatabaseHelper.ContactChangeRow): String {
        val date = LocaleController.formatDateTime(row.date.toLong(), false)
        val body = when (row.field) {
            FIELD_PHOTO -> LocaleController.getString(R.string.InuContactChangePhoto)
            else -> LocaleController.formatString(
                R.string.InuContactChangeLine,
                LocaleController.getString(fieldLabel(row.field)),
                row.oldValue.orEmpty(),
                row.newValue.orEmpty(),
            )
        }
        return "$date\n$body"
    }

    private fun fieldLabel(field: String): Int = when (field) {
        FIELD_FIRST_NAME -> R.string.InuContactFieldFirstName
        FIELD_LAST_NAME -> R.string.InuContactFieldLastName
        FIELD_USERNAME -> R.string.InuContactFieldUsername
        else -> R.string.InuContactFieldBio
    }
}
