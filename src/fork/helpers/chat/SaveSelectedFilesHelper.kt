package desu.inugram.helpers.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.SparseArray
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.lang.ref.WeakReference

object SaveSelectedFilesHelper {
    private const val DOWNLOAD_TIMEOUT_MS = 15 * 60 * 1000L

    @JvmStatic
    fun save(fragment: BaseFragment, files: Array<SparseArray<MessageObject>>) {
        val messages = ArrayList<MessageObject>()
        for (array in files) for (i in 0 until array.size()) messages.add(array.valueAt(i))
        save(fragment, messages)
    }

    @JvmStatic
    fun save(fragment: BaseFragment, messages: Collection<MessageObject>) {
        val activity = fragment.parentActivity ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 4)
            return
        }
        val appContext = activity.applicationContext
        val host = WeakReference(fragment)
        val list = ArrayList(messages)
        Thread {
            list.forEach { requestLoad(it) }
            val deadline = SystemClock.elapsedRealtime() + DOWNLOAD_TIMEOUT_MS
            var saved = 0
            for (message in list) {
                try {
                    if (saveOne(message, appContext, deadline)) saved++
                } catch (e: Throwable) {
                    Log.d("SaveSelectedFiles", "failed to save", e)
                }
            }
            AndroidUtilities.runOnUIThread {
                val origin = host.get()?.takeIf { it.parentActivity != null && !it.isFinished } ?: return@runOnUIThread
                val factory = BulletinFactory.of(origin)
                if (saved > 0) {
                    factory.createDownloadBulletin(BulletinFactory.FileType.UNKNOWN, saved, origin.resourceProvider).show()
                } else {
                    factory.createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
                }
            }
        }.start()
    }

    private fun requestLoad(message: MessageObject) {
        val owner = message.messageOwner ?: return
        val loader = FileLoader.getInstance(message.currentAccount)
        val file = loader.getPathToMessage(owner)
        if (file != null && file.exists()) return
        val document = message.document
        if (document != null) {
            loader.loadFile(document, message, FileLoader.PRIORITY_NORMAL, 0)
            return
        }
        val media = MessageObject.getMedia(owner)
        if (media !is TLRPC.TL_messageMediaPhoto) return
        val photo = media.photo ?: return
        val size = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true) ?: return
        loader.loadFile(ImageLocation.getForPhoto(size, photo), message, "jpg", FileLoader.PRIORITY_NORMAL, 0)
    }

    private fun saveOne(message: MessageObject, context: Context, deadline: Long): Boolean {
        val owner = message.messageOwner ?: return false
        val document = message.document
        val media = MessageObject.getMedia(owner)
        if (document == null && media !is TLRPC.TL_messageMediaPhoto) return false
        val loader = FileLoader.getInstance(message.currentAccount)
        var file = loader.getPathToMessage(owner)
        if (file == null || !file.exists()) {
            while (SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(500)
                file = loader.getPathToMessage(owner)
                if (file != null && file.exists()) break
            }
            if (file == null || !file.exists()) return false
        }
        val type = if (document == null) 0 else if (message.isVideo) 1 else 2
        val name = (document?.let { FileLoader.getDocumentFileName(it) }).takeUnless { it.isNullOrEmpty() } ?: file.name
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return MediaController.saveFileInternal(type, file, name) != null
        }
        AndroidUtilities.runOnUIThread { MediaController.saveFile(file.absolutePath, context, type, name, document?.mime_type) }
        return true
    }
}
