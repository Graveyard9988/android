package desu.inugram.helpers.download

import android.util.SparseArray
import desu.inugram.InuConfig
import desu.inugram.ui.DownloadsActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: every place that offers "add to download queue" goes through here
object DownloadEntryPoints {
    @JvmStatic
    fun enabled(): Boolean = InuConfig.DOWNLOAD_MANAGER.value

    @JvmStatic
    fun add(fragment: BaseFragment, files: Array<SparseArray<MessageObject>>) {
        val messages = ArrayList<MessageObject>()
        for (array in files) for (i in 0 until array.size()) messages.add(array.valueAt(i))
        add(fragment, messages)
    }

    @JvmStatic
    fun add(fragment: BaseFragment, messages: Collection<MessageObject>) {
        if (!enabled() || messages.isEmpty()) return
        val manager = DownloadManager.get(fragment.currentAccount)
        val list = ArrayList(messages)
        manager.ensureLoaded {
            val result = manager.enqueue(list)
            if (fragment.parentActivity == null || fragment.isFinished) return@ensureLoaded
            val factory = BulletinFactory.of(fragment)
            if (result.added > 0) {
                factory.createSimpleBulletin(
                    R.raw.ic_download,
                    LocaleController.formatString(R.string.InuDownloadsAdded, result.added),
                    LocaleController.getString(R.string.InuDownloadsShow),
                ) { fragment.presentFragment(DownloadsActivity()) }.show()
            } else {
                factory.createErrorBulletin(LocaleController.getString(R.string.InuDownloadsNothingAdded)).show()
            }
        }
    }
}
