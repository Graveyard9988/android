package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import desu.inugram.helpers.archive.ArchiveFiles
import java.io.File
import java.util.PriorityQueue
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.CacheControlActivity
import org.telegram.ui.CachedMediaLayout
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.NumberTextView
import org.telegram.ui.Storage.CacheModel

class ArchiveMediaActivity : BaseFragment() {
    private class Item(val file: File, val size: Long, val modified: Long = file.lastModified())
    private val pages = ArrayList<Item>()
    private var next: Item? = null
    private var previousButton: View? = null
    private var nextButton: View? = null
    private var sortBySize = false
    private var request = 0

    private var mediaLayout: CachedMediaLayout? = null
    private var model: CacheModel? = null
    private var selectedCount: NumberTextView? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(LocaleController.getString(R.string.InuCacheMediaCategory))
        val menu = actionBar.createMenu()
        val width = AndroidUtilities.dp(42f)
        previousButton = menu.addItemWithWidth(MENU_PREVIOUS, R.drawable.msg_arrowright, width, LocaleController.getString(R.string.Back)).apply { scaleX = -1f }
        nextButton = menu.addItemWithWidth(MENU_NEXT, R.drawable.msg_arrowright, width, LocaleController.getString(R.string.Next))
        menu.addItemWithWidth(MENU_SORT, R.drawable.msg_list, width, LocaleController.getString(R.string.SortBy))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> if (actionBar.isActionModeShowed) clearSelection() else finishFragment()
                    MENU_SORT -> chooseSort()
                    MENU_DELETE -> confirmDelete()
                    MENU_NEXT -> next?.let { pages.add(it); load() }
                    MENU_PREVIOUS -> if (pages.isNotEmpty()) {
                        pages.removeAt(pages.lastIndex)
                        load()
                    }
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

    private fun chooseSort() {
        val options = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuArchiveSortNormal),
            LocaleController.getString(R.string.InuArchiveSortSize),
        )
        showDialog(
            RadioDialogBuilder(parentActivity ?: return)
                .setTitle(LocaleController.getString(R.string.SortBy))
                .setItems(options, if (sortBySize) 1 else 0) { _, index ->
                    val bySize = index == 1
                    if (bySize != sortBySize) {
                        sortBySize = bySize
                        pages.clear()
                        load()
                    }
                }
                .create(),
        )
    }

    private fun load() {
        val token = ++request
        val before = pages.lastOrNull()
        model = null
        next = null
        previousButton?.visibility = View.GONE
        nextButton?.visibility = View.GONE
        actionBar.setSubtitle(LocaleController.getString(R.string.InuArchiveMediaCounting))
        val normal = compareByDescending<Item> { it.modified }.thenBy { it.file.path }
        val order = if (sortBySize) compareByDescending<Item> { it.size }.then(normal) else normal
        ArchiveFiles.post {
            val page = PriorityQueue(PAGE_SIZE, order.reversed())
            var hasMore = false
            fun consider(file: File, size: Long) {
                val item = Item(file, size)
                if (before != null && order.compare(item, before) <= 0) return
                if (page.size == PAGE_SIZE) {
                    hasMore = true
                    if (order.compare(item, page.peek()) >= 0) return
                    page.poll()
                }
                page.add(item)
            }
            ArchiveFiles.forEachFile(::consider)
            val result = CacheModel(true)
            for (item in page.sortedWith(order)) {
                val type = typeOf(item.file)
                result.add(type, CacheModel.FileInfo(item.file).also {
                    it.type = type
                    it.size = item.size
                })
            }
            AndroidUtilities.runOnUIThread {
                if (isFinished || request != token) return@runOnUIThread
                model = result
                next = if (hasMore) page.peek() else null
                mediaLayout?.setCacheModel(result)
                previousButton?.visibility = if (before != null) View.VISIBLE else View.GONE
                nextButton?.visibility = if (hasMore) View.VISIBLE else View.GONE
                actionBar.setSubtitle(if (before != null || hasMore) (pages.size + 1).toString() else null)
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
                .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                    val selected = current.selectedFiles.map { it.file }
                    clearSelection()
                    ArchiveFiles.delete(selected) { success ->
                        if (!isFinished) {
                            if (!success) org.telegram.ui.Components.BulletinFactory.of(this)
                                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.ErrorOccurred)).show()
                            load()
                        }
                    }
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .makeRed(AlertDialog.BUTTON_POSITIVE)
                .create(),
            true,
            null,
        )
    }

    companion object {
        private const val MENU_DELETE = 1
        private const val MENU_PREVIOUS = 2
        private const val MENU_NEXT = 3
        private const val MENU_SORT = 4
        private const val PAGE_SIZE = 500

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
