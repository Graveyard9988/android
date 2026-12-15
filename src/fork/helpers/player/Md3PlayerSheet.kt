package desu.inugram.helpers.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString as str
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AudioPlayerAlert
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.LaunchActivity
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Md3PlayerSheet(context: Context, private val rp: Theme.ResourcesProvider?) :
    BottomSheet(context, false, rp), NotificationCenter.NotificationCenterDelegate {

    companion object {
        @JvmField
        var instance: Md3PlayerSheet? = null

        private val SPEEDS = floatArrayOf(1f, 1.2f, 1.5f, 1.7f, 2f, 0.5f)

        private fun formatTime(seconds: Int): String =
            if (seconds >= 3600) String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            else String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }

    private val activity: LaunchActivity? = (AndroidUtilities.findActivity(context) as? LaunchActivity) ?: LaunchActivity.instance
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val playingAtStart: MessageObject? = MediaController.getInstance().playingMessageObject
    private val account = playingAtStart?.currentAccount ?: UserConfig.selectedAccount
    private val dark = Md3PlayerColors.isDark(rp)
    private val fallbackSeed = Md3PlayerColors.fallbackSeed(rp)
    private var colors = Md3PlayerColors.fromSeed(Md3PlayerArt.cachedSeed(playingAtStart) ?: fallbackSeed, dark)

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val backgroundRect = RectF()
    private var detached = false
    private var colorAnimator: ValueAnimator? = null
    private var current: MessageObject? = null
    private var currentKey: String? = null
    private var seeking = false
    private var seekProgress = 0f
    private var lightBars: Boolean? = null
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragTracking = false
    private var dragActive = false
    private var coverAnimating = false
    private var menu: ItemOptions? = null
    private var touchInLyrics = false
    private var lastTimeNow = -1
    private var lastTimeDuration = -1
    private var speedFormatLocale: Locale? = null
    private var speedFormat: DecimalFormat? = null

    private val bulletinDelegate = object : Bulletin.Delegate {
        override fun getBottomOffset(tag: Int): Int = getBottomInset()
    }

    private val root: FrameLayout = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY))
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (morph.isActive) return true
            val action = ev.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                touchInLyrics = lyrics.lyricsMode && lyrics.lyricsView.visibility == VISIBLE && hitInRoot(lyrics.lyricsView, ev.x, ev.y)
            }
            val result = super.dispatchTouchEvent(ev)
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && touchInLyrics) {
                touchInLyrics = false
                this@Md3PlayerSheet.container.requestDisallowInterceptTouchEvent(false)
            }
            return result
        }

        override fun setTranslationY(translationY: Float) {
            super.setTranslationY(translationY)
            invalidate()
        }

        override fun dispatchDraw(canvas: Canvas) {
            if (!morph.isMorphing) {
                super.dispatchDraw(canvas)
                return
            }
            morph.drawMorphBackground(canvas)
            super.dispatchDraw(canvas)
            morph.drawMorphForeground(canvas)
        }

        override fun onDraw(canvas: Canvas) {
            if (morph.isMorphing) return
            val r = dp(28f) * clamp01(translationY / dp(56f))
            backgroundPaint.color = colors.surface
            backgroundRect.set(0f, 0f, width.toFloat(), height + r)
            canvas.drawRoundRect(backgroundRect, r, r, backgroundPaint)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            Bulletin.addDelegate(this, bulletinDelegate)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            Bulletin.removeDelegate(this)
        }
    }

    private val layout = PlayerLayout(context)
    private val header = FrameLayout(context)
    private val collapseIcon = Md3PlayerIcon.stroke(Md3PlayerIcon.CHEVRON_DOWN, 24f)
    private val moreIcon = Md3PlayerIcon.fill(Md3PlayerIcon.MORE, 24f)
    private val collapseButton = ImageView(context)
    private val moreButton = ImageView(context)
    private val headerLabel = TextView(context)
    private val headerTitle = TextView(context)
    private val cover = Md3CoverImage(context, 120f)
    private val titleRow = LinearLayout(context)
    private val titleView = TextView(context)
    private val artistView = TextView(context)
    private val heartIcon = Md3PlayerIcon.stroke(Md3PlayerIcon.HEART, 24f)
    private val likeButton = Md3MorphButton(context, heartIcon)
    private val seekBar = Md3WavySeekBar(context)
    private val bubble = TextView(context)
    private val bubbleBg = GradientDrawable()
    private val timeRow = LinearLayout(context)
    private val timeNow = TextView(context)
    private val timeLeft = TextView(context)
    private val controls = Md3ControlsRow(context)
    private val group = LinearLayout(context)
    private val speedButton = Md3MorphButton(context, Md3PlayerIcon.stroke(Md3PlayerIcon.SPEED, 20f))
    private val queueButton = Md3MorphButton(context, Md3PlayerIcon.stroke(Md3PlayerIcon.QUEUE, 20f))
    private val lyricsButton = Md3MorphButton(context, Md3PlayerIcon.stroke(Md3PlayerIcon.LYRICS, 20f))

    private val lyrics = Md3PlayerLyricsController(
        context = context,
        cover = cover,
        titleRow = titleRow,
        lyricsButton = lyricsButton,
        getCurrent = { current },
        getCurrentKey = { currentKey },
        getPositionMs = { positionMs() },
    )

    private val morph = Md3PlayerMorphController(
        root = root,
        layout = layout,
        activity = activity,
        cover = cover,
        smallCover = lyrics.smallCover,
        host = object : Md3PlayerMorphController.Host {
            override fun getColors(): Md3PlayerColors = colors
            override fun isLyricsHalfOrMore(): Boolean = lyrics.lyricsFraction >= 0.5f
            override fun isLyricsFull(): Boolean = lyrics.lyricsFraction >= 1f
            override fun endLyricsAnimator() = lyrics.endAnimatorIfRunning()
            override fun isDismissed(): Boolean = this@Md3PlayerSheet.isDismissed()
            override fun isMenuShown(): Boolean = menu?.isShown() == true
            override fun getDimAlpha(): Int = if (dimBehind) dimBehindAlpha else 0
            override fun setBackAlpha(alpha: Int) { backDrawable.setAlpha(alpha) }
            override fun setBars(lightStatus: Boolean, lightNav: Boolean) = this@Md3PlayerSheet.setBars(lightStatus, lightNav)
            override fun applySystemBars(force: Boolean) = this@Md3PlayerSheet.applySystemBars(force)
            override fun cancelSheetAnimation() = this@Md3PlayerSheet.cancelSheetAnimation()
            override fun onDismissRequest() = dismiss()
            override fun onBackPressedRequest() = onBackPressed()
            override fun finishMorphClose() = this@Md3PlayerSheet.finishMorphClose()
            override fun onOpenMorphEnd() {
                onOpenAnimationEnd()
                delegate?.onOpenAnimationEnd()
            }
        },
    )

    init {
        occupyNavigationBar = true
        drawNavigationBar = false
        setApplyTopPadding(false)
        setApplyBottomPadding(false)
        currentAccount = account

        root.setWillNotDraw(false)
        containerView = root
        root.addView(layout, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        collapseButton.scaleType = ImageView.ScaleType.CENTER
        collapseButton.setImageDrawable(collapseIcon)
        collapseButton.background = Theme.createSelectorDrawable(colors.ripple(), Theme.RIPPLE_MASK_CIRCLE_20DP)
        collapseButton.contentDescription = str(R.string.Close)
        collapseButton.setOnClickListener { dismiss() }
        header.addView(collapseButton, FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.LEFT or Gravity.CENTER_VERTICAL))
        moreButton.scaleType = ImageView.ScaleType.CENTER
        moreButton.setImageDrawable(moreIcon)
        moreButton.background = Theme.createSelectorDrawable(colors.ripple(), Theme.RIPPLE_MASK_CIRCLE_20DP)
        moreButton.contentDescription = str(R.string.AccDescrMoreOptions)
        moreButton.setOnClickListener { showMenu(it) }
        header.addView(moreButton, FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.RIGHT or Gravity.CENTER_VERTICAL))
        val headerCenter = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        headerLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        headerLabel.letterSpacing = 0.08f
        headerLabel.isAllCaps = true
        headerLabel.setSingleLine(true)
        headerLabel.ellipsize = TextUtils.TruncateAt.END
        headerCenter.addView(headerLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        headerTitle.typeface = AndroidUtilities.bold()
        headerTitle.setSingleLine(true)
        headerTitle.ellipsize = TextUtils.TruncateAt.END
        headerCenter.addView(headerTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2f)
        })
        header.addView(headerCenter, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            leftMargin = dp(56f)
            rightMargin = dp(56f)
        })
        layout.addView(header)

        cover.setRadius(dp(28f))
        cover.setListener(fallbackSeed) { mo, seed -> onSeed(mo, seed) }
        cover.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(28f).toFloat())
            }
        }
        cover.elevation = dp(14f).toFloat()
        cover.setOnTouchListener { v, e -> onCoverTouch(v, e) }
        layout.addView(cover)

        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f)
        titleView.typeface = AndroidUtilities.bold()
        titleView.setSingleLine(true)
        titleView.ellipsize = TextUtils.TruncateAt.END
        titles.addView(titleView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        artistView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        artistView.setSingleLine(true)
        artistView.ellipsize = TextUtils.TruncateAt.END
        titles.addView(artistView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
        titleRow.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        likeButton.setRadius(dp(24f).toFloat(), false)
        likeButton.setOnClickListener { toggleProfile() }
        titleRow.addView(likeButton, LinearLayout.LayoutParams(dp(48f), dp(48f)).apply {
            gravity = Gravity.CENTER_VERTICAL
            leftMargin = dp(12f)
        })
        layout.addView(titleRow)

        layout.addView(lyrics.panel)

        seekBar.contentDescription = str(R.string.InuMd3PlayerSeek)
        seekBar.delegate = object : Md3WavySeekBar.Delegate {
            override fun onSeekStart() {
                seeking = true
                bubble.animate().cancel()
                bubble.visibility = View.VISIBLE
                bubble.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()
            }

            override fun onSeekMove(progress: Float) {
                seekProgress = progress
                updateTimes()
                layoutBubble()
            }

            override fun onSeekEnd(progress: Float, commit: Boolean) {
                seeking = false
                val mo = current
                if (commit && mo != null) {
                    MediaController.getInstance().seekToProgress(mo, progress)
                    mo.audioProgress = progress
                    mo.audioProgressSec = (mo.duration * progress).toInt()
                }
                bubble.animate().cancel()
                bubble.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(150).withEndAction { bubble.visibility = View.GONE }.start()
                updateProgress()
            }
        }
        layout.addView(seekBar)

        timeRow.orientation = LinearLayout.HORIZONTAL
        timeNow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        timeNow.fontFeatureSettings = "tnum"
        timeRow.addView(timeNow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        timeLeft.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        timeLeft.fontFeatureSettings = "tnum"
        timeLeft.gravity = Gravity.RIGHT
        timeRow.addView(timeLeft, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        layout.addView(timeRow)

        controls.shuffle.setOnClickListener {
            MediaController.getInstance().setPlaybackOrderType(if (SharedConfig.shuffleMusic) 0 else 2)
            updateModes(true)
        }
        controls.repeat.setOnClickListener {
            val mode = SharedConfig.repeatMode
            SharedConfig.setRepeatMode(if (mode == 0) 1 else if (mode == 1) 2 else 0)
            updateModes(true)
        }
        controls.prev.setOnClickListener { MediaController.getInstance().playPreviousMessage() }
        controls.next.setOnClickListener { MediaController.getInstance().playNextMessage() }
        controls.play.setOnClickListener { Md3PlayerHelper.togglePlay() }
        controls.shuffle.contentDescription = str(R.string.ShuffleList)
        controls.prev.contentDescription = str(R.string.AccDescrPrevious)
        controls.next.contentDescription = str(R.string.Next)
        layout.addView(controls)

        group.orientation = LinearLayout.HORIZONTAL
        speedButton.setRadius(dp(26f).toFloat(), dp(8f).toFloat(), false)
        speedButton.setOnClickListener { cycleSpeed() }
        group.addView(speedButton, LinearLayout.LayoutParams(0, dp(52f), 1f))
        lyricsButton.setText(str(R.string.InuMd3PlayerLyrics))
        lyricsButton.setRadius(dp(8f).toFloat(), false)
        lyricsButton.setOnClickListener { lyrics.setMode(!lyrics.lyricsMode, true) }
        group.addView(lyricsButton, LinearLayout.LayoutParams(0, dp(52f), 1f).apply {
            leftMargin = dp(4f)
            rightMargin = dp(4f)
        })
        queueButton.setText(str(R.string.InuMd3PlayerQueue))
        queueButton.setRadius(dp(8f).toFloat(), dp(26f).toFloat(), false)
        queueButton.setOnClickListener { openQueue() }
        group.addView(queueButton, LinearLayout.LayoutParams(0, dp(52f), 1f))
        layout.addView(group)

        bubble.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        bubble.typeface = AndroidUtilities.bold()
        bubble.fontFeatureSettings = "tnum"
        bubble.setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        bubbleBg.cornerRadius = dp(16f).toFloat()
        bubble.background = bubbleBg
        bubble.visibility = View.GONE
        bubble.alpha = 0f
        layout.addView(bubble)

        applyColors(colors)
        playingAtStart?.let { bind(it, false) }
    }

    override fun canDismissWithSwipe(): Boolean = !morph.isActive && (!touchInLyrics || !lyrics.lyricsView.canScrollUp())

    private fun hitInRoot(view: View, x: Float, y: Float): Boolean {
        var left = 0f
        var top = 0f
        var v: View = view
        while (v !== root) {
            left += v.left + v.translationX
            top += v.top + v.translationY
            v = v.parent as? View ?: return false
        }
        return x >= left && x < left + view.width && y >= top && y < top + view.height
    }

    fun refreshModes() {
        updateModes(true)
    }

    override fun show() {
        super.show()
        morph.registerBack(this)
        instance = this
        val nc = NotificationCenter.getInstance(account)
        nc.addObserver(this, NotificationCenter.messagePlayingDidReset)
        nc.addObserver(this, NotificationCenter.messagePlayingPlayStateChanged)
        nc.addObserver(this, NotificationCenter.messagePlayingDidStart)
        nc.addObserver(this, NotificationCenter.messagePlayingProgressDidChanged)
        nc.addObserver(this, NotificationCenter.fileLoaded)
        nc.addObserver(this, NotificationCenter.musicIdsLoaded)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.messagePlayingSpeedChanged)
        applySystemBars(true)
    }

    fun setTransitionSource(source: Md3MiniPlayerView?) {
        morph.setTransitionSource(source)
    }

    fun dismissImmediately() {
        morph.skipMorph = true
        dismiss()
    }

    override fun dismiss() {
        if (morph.closing) return
        if (morph.tryStartCloseMorph { detach() }) return
        detach()
        morph.cancelOnImmediateDismiss()
        super.dismiss()
    }

    private fun finishMorphClose() {
        root.visibility = View.INVISIBLE
        backDrawable.setAlpha(0)
        skipDismissAnimation()
        super.dismiss()
    }

    override fun dismissInternal() {
        morph.restoreMiniSource()
        detach()
        super.dismissInternal()
    }

    override fun onCustomOpenAnimation(): Boolean = morph.tryStartOpenMorph()

    private fun detach() {
        if (detached) return
        detached = true
        morph.unregisterBack(this)
        lyrics.cancelAnimator()
        if (instance === this) instance = null
        val nc = NotificationCenter.getInstance(account)
        nc.removeObserver(this, NotificationCenter.messagePlayingDidReset)
        nc.removeObserver(this, NotificationCenter.messagePlayingPlayStateChanged)
        nc.removeObserver(this, NotificationCenter.messagePlayingDidStart)
        nc.removeObserver(this, NotificationCenter.messagePlayingProgressDidChanged)
        nc.removeObserver(this, NotificationCenter.fileLoaded)
        nc.removeObserver(this, NotificationCenter.musicIdsLoaded)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.messagePlayingSpeedChanged)
        colorAnimator?.cancel()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        when (id) {
            NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingDidReset -> {
                val mo = MediaController.getInstance().playingMessageObject
                if (mo == null || !mo.isMusic) dismissImmediately() else bind(mo, true)
            }
            NotificationCenter.messagePlayingPlayStateChanged -> {
                updatePlayState(true)
                updateProgress()
            }
            NotificationCenter.messagePlayingProgressDidChanged -> updateProgress()
            NotificationCenter.fileLoaded -> {
                val mo = current
                if (mo?.document != null && TextUtils.equals(args.getOrNull(0) as? String, FileLoader.getAttachFileName(mo.document))) {
                    cover.bind(mo)
                    lyrics.onFileLoaded(mo)
                }
            }
            NotificationCenter.musicIdsLoaded -> updateLike(true)
            NotificationCenter.messagePlayingSpeedChanged -> updateSpeed()
        }
    }

    private fun bind(mo: MessageObject, animated: Boolean) {
        val key = Md3PlayerArt.key(mo)
        val changed = !TextUtils.equals(key, currentKey)
        current = mo
        currentKey = key
        titleView.text = mo.musicTitle
        artistView.text = mo.musicAuthor
        cover.bind(mo)
        if (changed) {
            val seed = Md3PlayerArt.cachedSeed(mo)
            if (seed != null) {
                animateColors(Md3PlayerColors.fromSeed(seed, dark), animated)
            } else if (Md3PlayerArt.fileCover(mo) == null && Md3PlayerArt.fullLocation(mo) == null && Md3PlayerArt.thumbLocation(mo) == null) {
                animateColors(Md3PlayerColors.fromSeed(fallbackSeed, dark), animated)
            }
        }
        lyrics.bindTrack(mo, changed)
        updateHeader()
        updateLike(animated)
        updateModes(animated)
        updateSpeed()
        updatePlayState(animated)
        updateProgress()
    }

    private fun onSeed(mo: MessageObject, seed: Int) {
        if (mo === current) animateColors(Md3PlayerColors.fromSeed(seed, dark), true)
    }

    private fun updateHeader() {
        val mo = current ?: return
        val saved = MediaController.getInstance().currentSavedMusicList
        if (saved != null) {
            headerLabel.text = str(R.string.InuMd3PlayerFromProfile)
            headerTitle.text = DialogObject.getShortName(saved.currentAccount, saved.dialogId)
        } else if (MediaController.getInstance().currentPlaylistIsGlobalSearch()) {
            headerLabel.text = str(R.string.InuMd3PlayerFromSearch)
            headerTitle.text = str(R.string.AttachMusic)
        } else {
            val did = mo.dialogId
            headerLabel.text = str(R.string.InuMd3PlayerFromChat)
            headerTitle.text = if (did == UserConfig.getInstance(account).getClientUserId()) str(R.string.SavedMessages) else DialogObject.getName(account, did)
        }
    }

    private fun updateLike(animated: Boolean) {
        val mo = current
        val visible = mo?.document != null && !Md3PlayerActions.noForwards(mo)
        likeButton.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible || mo == null) return
        val saved = Md3PlayerActions.isSavedToProfile(mo)
        likeButton.setActive(saved, animated)
        likeButton.setRadius(dp(if (saved) 14f else 24f).toFloat(), animated)
        heartIcon.setFillStroke(saved)
        likeButton.contentDescription = str(if (saved) R.string.ProfilePlaylistRemoveFromProfile else R.string.AudioSaveToMyProfile)
    }

    private fun toggleProfile() {
        val mo = current ?: return
        if (Md3PlayerActions.isProfileSavePending(mo)) return
        val save = !Md3PlayerActions.isSavedToProfile(mo)
        likeButton.setActive(save, true)
        likeButton.setRadius(dp(if (save) 14f else 24f).toFloat(), true)
        heartIcon.setFillStroke(save)
        Md3PlayerActions.saveToProfile(mo, save) { error ->
            val provider = colors.provider(rp)
            if (error != null) {
                updateLike(true)
                BulletinFactory.of(root, provider).showForError(error)
                return@saveToProfile
            }
            val list = MediaController.getInstance().currentSavedMusicList
            if (!save && list != null && list.dialogId == UserConfig.getInstance(mo.currentAccount).getClientUserId()) {
                list.remove(mo)
                if (list.list.isEmpty()) {
                    MediaController.getInstance().cleanupPlayer(true, true)
                    dismissImmediately()
                    return@saveToProfile
                }
                NotificationCenter.getInstance(mo.currentAccount).postNotificationName(NotificationCenter.musicListLoaded, list)
            }
            updateLike(true)
            BulletinFactory.of(root, provider).createSimpleBulletin(
                if (save) R.raw.saved_messages else R.raw.ic_delete,
                str(if (save) R.string.AudioSaveToMyProfileSaved else R.string.AudioSaveToMyProfileUnsaved),
            ).show()
        }
    }

    private fun updateModes(animated: Boolean) {
        val mode = SharedConfig.repeatMode
        controls.setModes(SharedConfig.shuffleMusic, mode == 1 || mode == 2, mode == 2, animated)
        controls.repeat.contentDescription = str(if (mode == 2) R.string.AccDescrRepeatOne else if (mode == 1) R.string.AccDescrRepeatList else R.string.AccDescrRepeatOff)
    }

    private fun updateSpeed() {
        val speed = MediaController.getInstance().getPlaybackSpeed(true)
        val locale = LocaleController.getInstance().getCurrentLocale() ?: Locale.getDefault()
        val fmt = speedFormat?.takeIf { speedFormatLocale == locale }
            ?: DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).also {
                speedFormatLocale = locale
                speedFormat = it
            }
        val label = fmt.format(speed.toDouble()) + "×"
        speedButton.setText(label)
        speedButton.contentDescription = str(R.string.InuMd3PlayerSpeed) + " " + label
    }

    private fun cycleSpeed() {
        val speed = MediaController.getInstance().getPlaybackSpeed(true)
        val index = SPEEDS.indexOfFirst { abs(it - speed) < 0.01f }
        val next = if (index < 0) 1f else SPEEDS[(index + 1) % SPEEDS.size]
        MediaController.getInstance().setPlaybackSpeed(true, next)
        updateSpeed()
    }

    private fun updatePlayState(animated: Boolean) {
        val playing = !MediaController.getInstance().isMessagePaused
        controls.setPlaying(playing, animated)
        controls.play.contentDescription = str(if (playing) R.string.AccActionPause else R.string.AccActionPlay)
        seekBar.setPlaying(playing)
        val scale = if (playing) 1f else 0.92f
        if (cover.scaleX != scale) {
            if (animated) {
                cover.animate().scaleX(scale).scaleY(scale).setDuration(450).setInterpolator(SpringMotion.spatial(Md3PlayerMorphController.EMPHASIZED)).start()
            } else {
                cover.scaleX = scale
                cover.scaleY = scale
            }
        }
    }

    private fun displayProgress(): Float = if (seeking) seekProgress else current?.audioProgress ?: 0f

    private fun updateProgress() {
        val mo = current ?: return
        if (!seeking) seekBar.setProgress(mo.audioProgress)
        updateTimes()
        lyrics.updatePosition(positionMs())
    }

    private fun positionMs(): Long {
        val mo = current ?: return 0L
        return (mo.audioProgress * mo.duration * 1000).toLong()
    }

    private fun openQueue() {
        Md3PlayerQueueSheet(context, colors, rp).show()
    }

    private fun updateTimes() {
        val mo = current ?: return
        val duration = mo.duration.roundToInt()
        val now = if (seeking) (duration * seekProgress).toInt() else min(duration, mo.audioProgressSec)
        if (now == lastTimeNow && duration == lastTimeDuration) return
        lastTimeNow = now
        lastTimeDuration = duration
        val a = formatTime(now)
        val b = "−" + formatTime(max(0, duration - now))
        timeNow.text = a
        bubble.text = a
        timeLeft.text = b
    }

    private fun layoutBubble() {
        if (bubble.width == 0) {
            bubble.post { layoutBubble() }
            return
        }
        val left = dp(3f).toFloat()
        val right = (seekBar.width - dp(3f)).toFloat()
        val x = seekBar.left + left + displayProgress() * (right - left)
        val tx = x - bubble.left - bubble.width / 2f
        val minX = -bubble.left + dp(8f).toFloat()
        val maxX = (layout.width - bubble.left - bubble.width - dp(8f)).toFloat()
        bubble.translationX = max(minX, min(maxX, tx))
    }

    private fun openClassic() {
        val a = activity
        dismissImmediately()
        if (a != null) AudioPlayerAlert(a, rp).show()
    }

    private fun showMenu(anchor: View) {
        val mo = current ?: return
        val a = activity ?: return
        menu = Md3PlayerSheetMenu.show(
            container = container,
            anchor = anchor,
            activity = a,
            root = root,
            mo = mo,
            colors = colors,
            rp = rp,
            onToggleProfile = { toggleProfile() },
            onDismissImmediately = { dismissImmediately() },
            onOpenClassic = { openClassic() },
        )
    }

    private fun onCoverTouch(v: View, e: MotionEvent): Boolean {
        if (coverAnimating) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartX = e.rawX
                dragStartY = e.rawY
                dragTracking = true
                dragActive = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragTracking) return false
                var dx = e.rawX - dragStartX
                val dy = e.rawY - dragStartY
                if (!dragActive) {
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f) {
                        dragActive = true
                        dragStartX = e.rawX
                        dx = 0f
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    } else if (abs(dy) > touchSlop) {
                        dragTracking = false
                        return false
                    }
                }
                if (dragActive) setCoverDrag(dx)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = e.rawX - dragStartX
                val wasActive = dragActive
                dragTracking = false
                dragActive = false
                if (wasActive) finishCoverDrag(if (e.actionMasked == MotionEvent.ACTION_UP) dx else 0f)
                return true
            }
        }
        return false
    }

    private fun setCoverDrag(dx: Float) {
        cover.translationX = dx
        cover.rotation = dx / dp(40f)
        cover.alpha = 1f - min(abs(dx) / dp(420f), 0.4f)
    }

    private fun finishCoverDrag(dx: Float) {
        if (abs(dx) < dp(70f)) {
            cover.animate().translationX(0f).rotation(0f).alpha(1f).setDuration(450).setInterpolator(SpringMotion.select(Md3PlayerMorphController.EMPHASIZED)).start()
            return
        }
        val next = dx < 0
        val out = (if (next) -1 else 1) * layout.width.toFloat()
        coverAnimating = true
        cover.animate().translationX(out).rotation(out / dp(40f) / 4f).alpha(0f).setDuration(180).setInterpolator(SpringMotion.select(CubicBezierInterpolator.EASE_IN)).withEndAction {
            if (next) {
                MediaController.getInstance().playNextMessage()
            } else {
                MediaController.getInstance().playingMessageObject?.audioProgressSec = 0
                MediaController.getInstance().playPreviousMessage()
            }
            cover.translationX = -out * 0.35f
            cover.rotation = 0f
            cover.animate().translationX(0f).alpha(1f).setDuration(450).setInterpolator(SpringMotion.select(Md3PlayerMorphController.EMPHASIZED)).withEndAction { coverAnimating = false }.start()
        }.start()
    }

    private fun animateColors(target: Md3PlayerColors, animated: Boolean) {
        colorAnimator?.cancel()
        colorAnimator = null
        if (!animated) {
            applyColors(target)
            return
        }
        val from = colors
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            addUpdateListener { applyColors(Md3PlayerColors.lerp(from, target, it.animatedValue as Float)) }
            duration = 600
            interpolator = SpringMotion.select(Md3PlayerMorphController.EMPHASIZED)
            start()
        }
    }

    private fun applyColors(c: Md3PlayerColors) {
        colors = c
        root.invalidate()
        collapseIcon.setColor(c.onSurface)
        moreIcon.setColor(c.onSurface)
        val ripple = c.ripple()
        Theme.setSelectorDrawableColor(collapseButton.background, ripple, false)
        Theme.setSelectorDrawableColor(moreButton.background, ripple, false)
        headerLabel.setTextColor(c.onSurfaceVariant)
        headerTitle.setTextColor(c.onSurface)
        cover.setColors(c.primaryContainer, c.onPrimaryContainer)
        lyrics.applyColors(c)
        lyricsButton.setColors(c.surfaceHigh, c.onSurface, c.primary, c.onPrimary)
        if (Build.VERSION.SDK_INT >= 28) {
            cover.outlineSpotShadowColor = c.shadow()
            cover.outlineAmbientShadowColor = c.shadow()
        }
        titleView.setTextColor(c.onSurface)
        artistView.setTextColor(c.onSurfaceVariant)
        likeButton.setColors(0, c.onSurfaceVariant, c.primaryContainer, c.onPrimaryContainer)
        seekBar.setColors(c.primary, c.secondaryContainer)
        timeNow.setTextColor(c.onSurfaceVariant)
        timeLeft.setTextColor(c.onSurfaceVariant)
        bubbleBg.setColor(c.onSurface)
        bubble.setTextColor(c.surface)
        controls.shuffle.setColors(0, c.onSurfaceVariant, c.secondaryContainer, c.onSecondaryContainer)
        controls.repeat.setColors(0, c.onSurfaceVariant, c.secondaryContainer, c.onSecondaryContainer)
        controls.repeat.setBadgeColors(c.primary, c.onPrimary)
        controls.prev.setColors(c.primaryContainer, c.onPrimaryContainer, c.primaryContainer, c.onPrimaryContainer)
        controls.next.setColors(c.primaryContainer, c.onPrimaryContainer, c.primaryContainer, c.onPrimaryContainer)
        controls.play.setColors(c.primary, c.onPrimary, c.primary, c.onPrimary)
        speedButton.setColors(c.surfaceHigh, c.onSurface, c.surfaceHigh, c.onSurface)
        queueButton.setColors(c.surfaceHigh, c.onSurface, c.surfaceHigh, c.onSurface)
        applySystemBars(false)
    }

    private fun applySystemBars(force: Boolean) {
        if (morph.isActive) return
        val light = colors.lightStatusBar()
        if (!force && lightBars == light) return
        lightBars = light
        setBars(light, light)
    }

    private fun setBars(lightStatus: Boolean, lightNav: Boolean) {
        window?.let {
            AndroidUtilities.setLightStatusBar(it, lightStatus)
            AndroidUtilities.setLightNavigationBar(this, lightNav)
        }
        if (Build.VERSION.SDK_INT >= 26) {
            AndroidUtilities.setLightStatusBar(container as View, lightStatus)
            AndroidUtilities.setLightNavigationBar(container as View, lightNav)
        }
    }

    private inner class PlayerLayout(context: Context) : ViewGroup(context) {
        private var coverSize = 0
        private var stageHeight = 0

        init {
            clipChildren = false
            clipToPadding = false
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            val top = getStatusBarHeight()
            val bottom = getBottomInset()
            val side = dp(24f)
            val contentW = max(0, width - side * 2)
            val exactW = MeasureSpec.makeMeasureSpec(contentW, MeasureSpec.EXACTLY)
            val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            header.measure(MeasureSpec.makeMeasureSpec(contentW + dp(24f), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(56f), MeasureSpec.EXACTLY))
            seekBar.measure(exactW, MeasureSpec.makeMeasureSpec(dp(40f), MeasureSpec.EXACTLY))
            timeRow.measure(exactW, unspecified)
            controls.measure(exactW, unspecified)
            group.measure(exactW, MeasureSpec.makeMeasureSpec(dp(52f), MeasureSpec.EXACTLY))
            titleRow.measure(exactW, unspecified)
            bubble.measure(unspecified, unspecified)
            val fixed = dp(56f) + dp(6f) + dp(40f) + timeRow.measuredHeight + dp(12f) + controls.measuredHeight + dp(52f) + dp(28f) + dp(16f)
            val available = height - top - bottom - fixed
            coverSize = max(dp(96f), min(contentW, available - dp(16f) - dp(26f) - titleRow.measuredHeight))
            stageHeight = dp(16f) + coverSize + dp(26f) + titleRow.measuredHeight
            val coverSpec = MeasureSpec.makeMeasureSpec(coverSize, MeasureSpec.EXACTLY)
            cover.measure(coverSpec, coverSpec)
            lyrics.panel.measure(exactW, MeasureSpec.makeMeasureSpec(stageHeight, MeasureSpec.EXACTLY))
            setMeasuredDimension(width, height)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val width = r - l
            val height = b - t
            val bottom = getBottomInset()
            val side = dp(24f)
            val contentW = max(0, width - side * 2)
            var y = getStatusBarHeight()
            header.layout(side - dp(12f), y, side - dp(12f) + header.measuredWidth, y + dp(56f))
            y += dp(56f)
            val stageTop = y
            val coverLeft = (width - coverSize) / 2
            cover.layout(coverLeft, y + dp(16f), coverLeft + coverSize, y + dp(16f) + coverSize)
            val titleTop = y + dp(16f) + coverSize + dp(26f)
            titleRow.layout(side, titleTop, side + contentW, titleTop + titleRow.measuredHeight)
            lyrics.panel.layout(side, stageTop, side + contentW, stageTop + stageHeight)
            y = stageTop + stageHeight + dp(6f)
            seekBar.layout(side, y, side + contentW, y + dp(40f))
            val bubbleTop = y - dp(36f)
            bubble.layout(side, bubbleTop, side + bubble.measuredWidth, bubbleTop + bubble.measuredHeight)
            y += dp(40f)
            timeRow.layout(side, y, side + contentW, y + timeRow.measuredHeight)
            y += timeRow.measuredHeight + dp(12f)
            controls.layout(side, y, side + contentW, y + controls.measuredHeight)
            val groupTop = height - bottom - dp(28f) - dp(52f)
            group.layout(side, groupTop, side + contentW, groupTop + dp(52f))
            if (seeking) layoutBubble()
        }
    }
}
