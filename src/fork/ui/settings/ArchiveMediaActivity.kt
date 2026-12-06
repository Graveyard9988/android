package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ArchiveCache
import desu.inugram.helpers.archive.ArchiveMediaHelper
import desu.inugram.helpers.archive.ArchiveStore
import desu.inugram.helpers.archive.KeptMedia
import java.io.File
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.CacheControlActivity
import org.telegram.ui.CachedMediaLayout
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.NumberTextView
import org.telegram.ui.Storage.CacheModel

class ArchiveMediaActivity(private val owner: Long, private val prepareCleanup: Boolean = false) : BaseFragment() {
    private val account = (0 until UserConfig.MAX_ACCOUNT_COUNT).firstOrNull {
        UserConfig.getInstance(it).clientUserId == owner
    }
    private val generation = account?.let(InuHooks::slotGeneration)
    private var offerCleanup = prepareCleanup

    init {
        account?.let(::setCurrentAccount)
    }
    private var mediaLayout: CachedMediaLayout? = null
    private var model: CacheModel? = null
    private var selectedCount: NumberTextView? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(LocaleController.getString(R.string.InuCacheMediaCategory))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> if (actionBar.isActionModeShowed) clearSelection() else finishFragment()
                    MENU_DELETE -> confirmDelete()
                }
            }
        })
        val actionMode = actionBar.createActionMode()
        selectedCount = NumberTextView(context).apply {
            setTextSize(18)
            setTypeface(AndroidUtilities.bold())
            setTextColor(Theme.getColor(Theme.key_actionBarActionModeDefaultIcon))
        }
        actionMode.addView(selectedCount, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1.0f, 72, 0, 0, 0))
        actionMode.addItemWithWidth(MENU_DELETE, R.drawable.msg_delete, AndroidUtilities.dp(54f), LocaleController.getString(R.string.Delete))

        val layout = object : CachedMediaLayout(context, this@ArchiveMediaActivity, null) {
            override fun showActionMode(show: Boolean) {
                if (show) actionBar.showActionMode() else actionBar.hideActionMode()
            }

            override fun actionModeIsVisible(): Boolean = actionBar.isActionModeShowed
        }
        layout.setDelegate(object : CachedMediaLayout.Delegate {
            override fun onItemSelected(entities: CacheControlActivity.DialogFileEntities?, fileInfo: CacheModel.FileInfo?, longPress: Boolean) {
                val current = model ?: return
                fileInfo ?: return
                current.toggleSelect(fileInfo)
                layout.updateVisibleRows()
                updateActionMode()
            }

            override fun clear() = confirmDelete()

            override fun clearSelection() = this@ArchiveMediaActivity.clearSelection()
        })
        mediaLayout = layout
        fragmentView = FrameLayout(context).apply {
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            addView(layout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        }
        load()
        return fragmentView
    }

    private fun isCurrent(): Boolean {
        val slot = account ?: return (0 until UserConfig.MAX_ACCOUNT_COUNT).none {
            UserConfig.getInstance(it).clientUserId == owner
        }
        return generation != null && InuHooks.isCurrentSlot(slot, generation) &&
            UserConfig.getInstance(slot).clientUserId == owner
    }

    private fun load() {
        fun scan(paths: List<String>) {
            ArchiveMediaHelper.postMediaWork {
                if (!isCurrent()) return@postMediaWork
                val copies = ArchiveMediaHelper.scanSavedCopies(owner).files.filter(ArchiveMediaHelper::isStaleOrFinal)
                val files = if (prepareCleanup) copies else ArchiveMediaHelper.mergeSavedMedia(copies, paths)
                val result = CacheModel(true)
                files.map { it to it.lastModified() }.sortedByDescending { it.second }.forEach { (file, _) ->
                    val type = typeOf(file)
                    result.add(type, CacheModel.FileInfo(file).also {
                        it.type = type
                        it.size = file.length()
                    })
                }
                if (prepareCleanup) result.selectAllFiles()
                AndroidUtilities.runOnUIThread {
                    if (isFinished || !isCurrent()) return@runOnUIThread
                    model = result
                    mediaLayout?.setCacheModel(result)
                    if (offerCleanup && result.getSelectedFiles() > 0) {
                        offerCleanup = false
                        updateActionMode()
                        confirmDelete()
                    }
                }
            }
        }
        val storage = account?.let(MessagesStorage::getInstance)
        if (storage == null) {
            scan(emptyList())
        } else {
            storage.storageQueue.postRunnable {
                if (!isCurrent()) return@postRunnable
                val paths = if (prepareCleanup) emptyList() else {
                    runCatching { storage.database?.let(ArchiveStore::savedMediaPaths).orEmpty() }
                        .onFailure { FileLog.e(it) }.getOrDefault(emptyList())
                }
                scan(paths)
            }
        }
    }

    private fun updateActionMode() {
        val count = model?.getSelectedFiles() ?: 0
        if (count > 0) {
            selectedCount?.setNumber(count, actionBar.isActionModeShowed)
            if (!actionBar.isActionModeShowed) actionBar.showActionMode()
        } else {
            actionBar.hideActionMode()
        }
    }

    private fun clearSelection() {
        val current = model ?: return
        current.clearSelection()
        mediaLayout?.updateVisibleRows()
        actionBar.hideActionMode()
    }

    private fun confirmDelete() {
        val current = model ?: return
        if (current.getSelectedFiles() == 0) return
        showDialog(
            AlertDialog.Builder(parentActivity ?: return)
                .setTitle(LocaleController.getString(R.string.ClearSelectedCache))
                .setMessage(LocaleController.getString(R.string.InuArchiveMediaDeleteSelected))
                .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> delete(current, current.selectedFiles.toList()) }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .makeRed(AlertDialog.BUTTON_POSITIVE)
                .create(),
            true,
            null,
        )
    }

    private fun delete(current: CacheModel, files: List<CacheModel.FileInfo>) {
        ArchiveMediaHelper.postMediaWork {
            val deleted = files.filter { entry ->
                if (!isCurrent()) return@filter false
                val file = entry.file
                if (ArchiveMediaHelper.isOwnedCopy(owner, file)) {
                    ArchiveMediaHelper.deleteManagedCopy(owner, file)
                } else {
                    account != null && ArchiveMediaHelper.isTelegramMediaFile(file) && runCatching { file.delete() }.getOrDefault(false)
                }
            }
            val slot = account
            fun update() = AndroidUtilities.runOnUIThread {
                if (isFinished) return@runOnUIThread
                deleted.forEach(current::onFileDeleted)
                clearSelection()
                mediaLayout?.update()
            }
            val storage = slot?.let(MessagesStorage::getInstance)
            if (storage == null) {
                update()
            } else {
                storage.storageQueue.postRunnable {
                    if (slot != null && isCurrent()) {
                        runCatching {
                            storage.database?.let { db ->
                                val removed = deleted.mapTo(HashSet()) { it.file.absolutePath }
                                val paths = ArchiveStore.savedMediaPaths(db).filter { path ->
                                    path in removed || runCatching { File(path).canonicalPath in removed }.getOrDefault(false)
                                }
                                if (paths.isNotEmpty()) {
                                    ArchiveStore.detachMediaPaths(db, paths)
                                    KeptMedia.release(slot, db)
                                }
                            }
                            ArchiveCache.invalidateMediaCache(slot)
                        }.onFailure { FileLog.e(it) }
                    }
                    update()
                }
            }
        }
    }

    companion object {
        private const val MENU_DELETE = 1

        private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "heic", "bmp")
        private val VIDEO = setOf("mp4", "mov", "mkv", "webm", "3gp", "avi")
        private val VOICE = setOf("ogg", "oga", "opus")
        private val MUSIC = setOf("mp3", "m4a", "flac", "wav", "aac")

        private fun typeOf(file: File): Int = when (file.extension.lowercase()) {
            in PHOTO -> CacheControlActivity.TYPE_PHOTOS
            in VIDEO -> CacheControlActivity.TYPE_VIDEOS
            in VOICE -> CacheControlActivity.TYPE_VOICE
            in MUSIC -> CacheControlActivity.TYPE_MUSIC
            else -> CacheControlActivity.TYPE_DOCUMENTS
        }
    }
}
