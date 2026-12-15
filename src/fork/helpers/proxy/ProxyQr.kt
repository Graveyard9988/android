package desu.inugram.helpers.proxy

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.widget.ImageView
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File

internal object ProxyQr {
    private fun bitmap(data: String): Bitmap {
        val size = 768
        val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun fail(fragment: BaseFragment) {
        if (fragment.parentActivity != null) BulletinFactory.of(fragment)
            .createErrorBulletin(LocaleController.getString(R.string.InuProxyQrError)).show()
    }

    fun show(fragment: BaseFragment, links: List<String>) {
        val pages = runCatching { qrPages(links) }.getOrNull() ?: return fail(fragment)
        preview(fragment, pages, 0)
    }

    private fun preview(fragment: BaseFragment, pages: List<String>, index: Int) {
        Utilities.globalQueue.postRunnable {
            val image = runCatching { bitmap(pages[index]) }.getOrNull()
            AndroidUtilities.runOnUIThread {
                val activity = fragment.parentActivity ?: return@runOnUIThread
                if (image == null) return@runOnUIThread fail(fragment)
                val view = ImageView(activity).apply {
                    adjustViewBounds = true
                    setImageBitmap(image)
                }
                val dialog = AlertDialog.Builder(activity)
                    .setTitle(LocaleController.getString(R.string.QrCode) + " · ${index + 1}/${pages.size}")
                    .setView(view)
                    .setPositiveButton(LocaleController.getString(R.string.ShareFile)) { _, _ -> send(fragment, pages) }
                    .setNegativeButton(LocaleController.getString(R.string.Close), null)
                if (pages.size > 1) dialog.setNeutralButton(LocaleController.getString(R.string.Next)) { _, _ ->
                    preview(fragment, pages, (index + 1) % pages.size)
                }
                fragment.showDialog(dialog.create())
            }
        }
    }

    private fun send(fragment: BaseFragment, pages: List<String>) {
        val context = ApplicationLoader.applicationContext
        Utilities.globalQueue.postRunnable {
            val uris = runCatching {
                val dir = File(context.filesDir, "cache/proxy-qr")
                dir.mkdirs()
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3600000L }?.forEach { it.delete() }
                pages.mapTo(ArrayList<Uri>()) { page ->
                    val file = File.createTempFile("qr-", ".png", dir)
                    val image = bitmap(page)
                    try {
                        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    } finally {
                        image.recycle()
                    }
                    AndroidUtilities.runOnUIThread({ file.delete() }, 3600000L)
                    FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file)
                }
            }.getOrNull()
            AndroidUtilities.runOnUIThread {
                val activity = fragment.parentActivity ?: return@runOnUIThread
                if (uris.isNullOrEmpty()) return@runOnUIThread fail(fragment)
                val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                send.type = "image/png"
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { activity.startActivity(Intent.createChooser(send, LocaleController.getString(R.string.QrCode))) }
                    .onFailure { fail(fragment) }
            }
        }
    }
}
