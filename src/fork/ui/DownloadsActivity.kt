package desu.inugram.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.helpers.download.DownloadCategory
import desu.inugram.helpers.download.DownloadManager
import desu.inugram.helpers.download.DownloadQueueLogic
import desu.inugram.helpers.download.DownloadRecord
import desu.inugram.helpers.download.DownloadStatus
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeDescription
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.LineProgressView
import org.telegram.ui.Components.RecyclerListView

// entiny: the explicit download queue, see DownloadManager
class DownloadsActivity : BaseFragment(), DownloadManager.Listener {

    private lateinit var manager: DownloadManager
    private var listView: RecyclerListView? = null
    private var emptyView: TextView? = null

    override fun onFragmentCreate(): Boolean {
        manager = DownloadManager.get(currentAccount)
        manager.addListener(this)
        manager.ensureLoaded()
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        manager.removeListener(this)
        super.onFragmentDestroy()
    }

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(LocaleController.getString(R.string.InuDownloads))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_PAUSE_ALL -> manager.pauseAll()
                    MENU_RESUME_ALL -> manager.resumeAll()
                    MENU_CLEAR_FINISHED -> manager.clearFinished()
                }
            }
        })
        val other = actionBar.createMenu().addItem(0, R.drawable.ic_ab_other)
        other.addSubItem(MENU_PAUSE_ALL, R.drawable.ic_pause, LocaleController.getString(R.string.InuDownloadsPauseAll))
        other.addSubItem(MENU_RESUME_ALL, R.drawable.msg_download, LocaleController.getString(R.string.InuDownloadsResumeAll))
        other.addSubItem(MENU_CLEAR_FINISHED, R.drawable.msg_clear, LocaleController.getString(R.string.InuDownloadsClearFinished))

        val frameLayout = FrameLayout(context)
        frameLayout.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))

        val recycler = RecyclerListView(context).apply {
            setItemAnimator(null)
            setLayoutAnimation(null)
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)
            setVerticalScrollBarEnabled(true)
            adapter = DownloadsAdapter(context)
            setOnItemClickListener { view, position ->
                val record = manager.items.getOrNull(position) ?: return@setOnItemClickListener
                showMenu(view, record)
            }
        }
        listView = recycler
        frameLayout.addView(recycler, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        val empty = TextView(context).apply {
            text = LocaleController.getString(R.string.InuDownloadsEmpty)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2))
            gravity = Gravity.CENTER
            setPadding(AndroidUtilities.dp(32f), 0, AndroidUtilities.dp(32f), 0)
            visibility = View.GONE
        }
        emptyView = empty
        frameLayout.addView(empty, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER))

        fragmentView = frameLayout
        updateEmpty()
        return frameLayout
    }

    override fun onDownloadsChanged() {
        listView?.adapter?.notifyDataSetChanged()
        updateEmpty()
    }

    private fun updateEmpty() {
        emptyView?.visibility = if (manager.items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showMenu(anchor: View, record: DownloadRecord) {
        val message = manager.messageOf(record)
        val canShowInChat = record.dialogId != 0L && !DialogObject.isEncryptedDialog(record.dialogId)
        val completed = record.status == DownloadStatus.COMPLETED
        val canPause = DownloadQueueLogic.isPending(record.status)
        val canResume = record.status == DownloadStatus.PAUSED || record.status == DownloadStatus.FAILED
        ItemOptions.makeOptions(this, anchor)
            .addIf(canPause, R.drawable.ic_pause, LocaleController.getString(R.string.InuDownloadsPause)) { manager.pause(record.key) }
            .addIf(canResume, R.drawable.msg_retry, LocaleController.getString(if (record.status == DownloadStatus.FAILED) R.string.InuDownloadsRetry else R.string.InuDownloadsResume)) { manager.resume(record.key) }
            .addIf(completed && message != null, R.drawable.msg_openin, LocaleController.getString(R.string.InuDownloadsOpen)) {
                val activity = parentActivity
                if (activity != null && message != null) AndroidUtilities.openForView(message, activity, null, false)
            }
            .addIf(completed, R.drawable.msg_download, LocaleController.getString(R.string.SaveToDownloads)) {
                manager.savePublic(record.key)
                BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_download, LocaleController.getString(R.string.InuDownloadsSaved)).show()
            }
            .addIf(canShowInChat, R.drawable.msg_msgbubble, LocaleController.getString(R.string.InuShowInChat)) { showInChat(record) }
            .add(R.drawable.msg_delete, LocaleController.getString(R.string.InuDownloadsRemove), true) { manager.remove(listOf(record.key)) }
            .show()
    }

    private fun showInChat(record: DownloadRecord) {
        val args = Bundle()
        if (record.dialogId < 0) args.putLong("chat_id", -record.dialogId) else args.putLong("user_id", record.dialogId)
        args.putInt("message_id", record.messageId)
        presentFragment(ChatActivity(args))
    }

    override fun getThemeDescriptions(): ArrayList<ThemeDescription> = ArrayList()

    private inner class DownloadsAdapter(private val context: Context) : RecyclerListView.SelectionAdapter() {
        override fun isEnabled(holder: RecyclerView.ViewHolder): Boolean = true

        override fun getItemCount(): Int = manager.items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            RecyclerListView.Holder(DownloadCell(context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(64f)) })

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val record = manager.items.getOrNull(position) ?: return
            (holder.itemView as DownloadCell).bind(record)
        }
    }

    private class DownloadCell(context: Context) : FrameLayout(context) {
        private val icon = ImageView(context)
        private val title = TextView(context)
        private val subtitle = TextView(context)
        private val progress = LineProgressView(context)

        init {
            setWillNotDraw(false)
            val rtl = LocaleController.isRTL
            val start = if (rtl) Gravity.RIGHT else Gravity.LEFT
            // entiny: the icon sits on the start side, so the text column starts after it and ends at the far edge
            val textLeft = if (rtl) 16f else 64f
            val textRight = if (rtl) 64f else 16f
            icon.scaleType = ImageView.ScaleType.CENTER
            icon.colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon), PorterDuff.Mode.MULTIPLY)
            addView(icon, LayoutHelper.createFrame(40, 40f, start or Gravity.CENTER_VERTICAL, 12f, 0f, 12f, 0f))

            title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            title.isSingleLine = true
            title.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            title.gravity = start
            addView(title, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, textLeft, 10f, textRight, 0f))

            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            subtitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2))
            subtitle.isSingleLine = true
            subtitle.gravity = start
            addView(subtitle, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, textLeft, 34f, textRight, 0f))

            progress.setProgressColor(Theme.getColor(Theme.key_progressCircle))
            progress.setBackColor(Theme.getColor(Theme.key_divider))
            addView(progress, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 2f, Gravity.BOTTOM, textLeft, 0f, textRight, 8f))
        }

        fun bind(record: DownloadRecord) {
            icon.setImageResource(
                when (record.category) {
                    DownloadCategory.PHOTO -> R.drawable.msg_photos
                    DownloadCategory.VIDEO -> R.drawable.msg_video
                    DownloadCategory.AUDIO, DownloadCategory.VOICE -> R.drawable.files_music
                    else -> R.drawable.msg_download
                }
            )
            title.text = record.name
            val size = if (record.size > 0) AndroidUtilities.formatFileSize(record.size) else ""
            subtitle.text = when (record.status) {
                DownloadStatus.DOWNLOADING ->
                    if (record.size > 0) {
                        LocaleController.formatString(R.string.InuDownloadsProgress, AndroidUtilities.formatFileSize(record.downloaded), size)
                    } else {
                        AndroidUtilities.formatFileSize(record.downloaded)
                    }
                DownloadStatus.PAUSED -> LocaleController.getString(R.string.InuDownloadsPaused)
                DownloadStatus.COMPLETED -> LocaleController.getString(R.string.InuDownloadsDone) + if (size.isEmpty()) "" else " · $size"
                DownloadStatus.FAILED -> LocaleController.getString(R.string.InuDownloadsFailed)
                else -> LocaleController.getString(R.string.InuDownloadsQueued) + if (size.isEmpty()) "" else " · $size"
            }
            val showProgress = record.status == DownloadStatus.DOWNLOADING || (record.status == DownloadStatus.PAUSED && record.downloaded > 0)
            progress.visibility = if (showProgress) View.VISIBLE else View.INVISIBLE
            if (showProgress) progress.setProgress(DownloadQueueLogic.progress(record.downloaded, record.size), false)
        }

        override fun onDraw(canvas: Canvas) {
            val inset = AndroidUtilities.dp(64f).toFloat()
            if (LocaleController.isRTL) {
                canvas.drawLine(0f, (height - 1).toFloat(), width - inset, (height - 1).toFloat(), Theme.dividerPaint)
            } else {
                canvas.drawLine(inset, (height - 1).toFloat(), width.toFloat(), (height - 1).toFloat(), Theme.dividerPaint)
            }
        }
    }

    companion object {
        private const val MENU_PAUSE_ALL = 1
        private const val MENU_RESUME_ALL = 2
        private const val MENU_CLEAR_FINISHED = 3
    }
}
