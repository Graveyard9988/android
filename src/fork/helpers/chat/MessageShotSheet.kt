package desu.inugram.helpers.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildVars
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Stories.recorder.ButtonWithCounterView
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MessageShotSheet(
    private val fragment: ChatActivity,
    selected: List<MessageObject>,
) : BottomSheet(fragment.parentActivity, false, fragment.resourceProvider) {

    private val messages = selected.sortedWith(compareBy<MessageObject> { it.messageOwner.date }.thenBy { it.id })
    private val column = ShotColumn(context)
    private val scroll = ScrollView(context)
    private var busy = false

    init {
        currentAccount = fragment.currentAccount
        fixNavigationBar()
        val showSenders = fragment.currentChat != null || UserObject.isUserSelf(fragment.currentUser)
        messages.forEachIndexed { index, message ->
            val cell = ChatMessageCell(context, currentAccount, false, null, resourcesProvider)
            cell.setDelegate(object : ChatMessageCell.ChatMessageCellDelegate {})
            cell.isChat = showSenders
            val pinnedTop = isSameRun(messages.getOrNull(index - 1), message)
            val pinnedBottom = isSameRun(message, messages.getOrNull(index + 1))
            cell.setMessageObject(message, null, pinnedBottom, pinnedTop, index == 0)
            column.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
        scroll.addView(column, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP))

        val shareButton = button(LocaleController.getString(R.string.ShareFile), true) { export(::share) }
        val saveButton = button(LocaleController.getString(R.string.SaveToGallery), false) {
            if (canWriteGallery()) export(::saveToGallery)
        }

        val root = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (AndroidUtilities.displaySize.y * 0.8f).toInt()
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
            }
        }
        root.orientation = LinearLayout.VERTICAL
        root.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f))
        root.addView(shareButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 14f, 10f, 14f, 0f))
        root.addView(saveButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 14f, 4f, 14f, 10f))
        setCustomView(root)
    }

    private fun button(text: CharSequence, filled: Boolean, action: () -> Unit): View =
        ButtonWithCounterView(context, filled, resourcesProvider).apply {
            setText(text, false)
            setOnClickListener { action() }
        }

    private fun isSameRun(first: MessageObject?, second: MessageObject?): Boolean {
        if (first == null || second == null) return false
        return first.senderId == second.senderId && first.isOutOwner == second.isOutOwner &&
            abs(second.messageOwner.date - first.messageOwner.date) <= SAME_RUN_SECONDS
    }

    override fun canDismissWithSwipe(): Boolean = scroll.scrollY <= 0

    private fun export(then: (File) -> Unit) {
        if (busy) return
        val bitmap = render() ?: return fail()
        busy = true
        Utilities.globalQueue.postRunnable {
            val file = write(bitmap)
            bitmap.recycle()
            AndroidUtilities.runOnUIThread {
                busy = false
                if (file == null) fail() else then(file)
            }
        }
    }

    private fun render(): Bitmap? {
        val width = column.width
        val height = column.height
        if (width <= 0 || height <= 0) return null
        val scale = min(1f, sqrt(MAX_PIXELS / (width.toFloat() * height)))
        return try {
            val bitmap = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            column.draw(canvas)
            bitmap
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }

    private fun write(bitmap: Bitmap): File? = try {
        val folder = AndroidUtilities.getSharingDirectory()
        folder.mkdirs()
        val file = File(folder, "shot_${System.currentTimeMillis()}.png")
        if (FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }) {
            file
        } else {
            file.delete()
            null
        }
    } catch (e: Exception) {
        FileLog.e(e)
        null
    }

    private fun share(file: File) {
        val activity = fragment.parentActivity ?: return
        try {
            val uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file)
            val intent = Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivityForResult(Intent.createChooser(intent, LocaleController.getString(R.string.ShareFile)), 500)
            dismiss()
        } catch (e: Exception) {
            FileLog.e(e)
            fail()
        }
    }

    private fun canWriteGallery(): Boolean {
        val activity = fragment.parentActivity ?: return false
        if (Build.VERSION.SDK_INT > 28 && !BuildVars.NO_SCOPED_STORAGE) return true
        if (activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true
        activity.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 4)
        return false
    }

    private fun saveToGallery(file: File) {
        val activity = fragment.parentActivity ?: return
        MediaController.saveFile(file.absolutePath, activity, 0, null, null) {
            dismiss()
            BulletinFactory.of(fragment).createDownloadBulletin(BulletinFactory.FileType.PHOTO).show()
        }
    }

    private fun fail() {
        BulletinFactory.of(container, resourcesProvider).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
    }

    // entiny: the chat list draws the wallpaper and avatars, so the picture has to do both itself
    private class ShotColumn(context: Context) : LinearLayout(context) {
        private val savedBounds = Rect()

        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            setPadding(0, AndroidUtilities.dp(8f), 0, AndroidUtilities.dp(8f))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            for (i in 0 until childCount) {
                val cell = getChildAt(i) as? ChatMessageCell ?: continue
                cell.setVisibleOnScreen(true, 0f, 0f)
                cell.setVisiblePart(0, cell.height, height, cell.top.toFloat(), 0f, width, height, 0, 0, 0)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val wallpaper = Theme.getCachedWallpaperNonBlocking()
            if (wallpaper == null) {
                canvas.drawColor(Theme.getColor(Theme.key_chat_wallpaper))
                return
            }
            savedBounds.set(wallpaper.bounds)
            val bitmap = (wallpaper as? BitmapDrawable)?.bitmap
            if (bitmap == null) {
                wallpaper.setBounds(0, 0, width, height)
                wallpaper.draw(canvas)
            } else {
                val scale = max(width / bitmap.width.toFloat(), 1f)
                val tileWidth = (bitmap.width * scale).toInt()
                val tileHeight = max(1, (bitmap.height * scale).toInt())
                val left = (width - tileWidth) / 2
                var top = 0
                while (top < height) {
                    wallpaper.setBounds(left, top, left + tileWidth, top + tileHeight)
                    wallpaper.draw(canvas)
                    top += tileHeight
                }
            }
            wallpaper.bounds = savedBounds
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            for (i in 0 until childCount) {
                val cell = getChildAt(i) as? ChatMessageCell ?: continue
                if (cell.isPinnedBottom) continue
                val avatar = cell.avatarImage ?: continue
                avatar.imageY = (cell.top + cell.layoutHeight - AndroidUtilities.dp(44f)).toFloat()
                avatar.setVisible(true, false)
                avatar.draw(canvas)
            }
        }
    }

    companion object {
        const val MAX_MESSAGES = 50
        private const val MAX_PIXELS = 16_000_000f
        private const val SAME_RUN_SECONDS = 300
    }
}
