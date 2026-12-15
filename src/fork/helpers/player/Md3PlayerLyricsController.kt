package desu.inugram.helpers.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString as str
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import kotlin.math.max
import kotlin.math.roundToInt

internal class Md3PlayerLyricsController(
    context: Context,
    private val cover: View,
    private val titleRow: View,
    private val lyricsButton: Md3MorphButton,
    private val getCurrent: () -> MessageObject?,
    private val getCurrentKey: () -> String?,
    private val getPositionMs: () -> Long,
) {
    val panel = LinearLayout(context)
    val smallCover = Md3CoverImage(context, 28f)
    val lyricsView = Md3LyricsView(context)
    private val smallTitle = TextView(context)
    private val smallArtist = TextView(context)
    private val sourceView = TextView(context)

    var lyricsMode = false
        private set
    var lyricsFraction = 0f
        private set
    private var lyricsAnimator: ValueAnimator? = null
    private var lyricsKey: String? = null

    init {
        panel.orientation = LinearLayout.VERTICAL
        panel.visibility = View.GONE
        val smallRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        smallCover.setRadius(dp(16f))
        smallRow.addView(smallCover, LinearLayout.LayoutParams(dp(56f), dp(56f)))
        val smallTitles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        smallTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
        smallTitle.typeface = AndroidUtilities.bold()
        smallTitle.setSingleLine(true)
        smallTitle.ellipsize = TextUtils.TruncateAt.END
        smallTitles.addView(smallTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        smallArtist.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        smallArtist.setSingleLine(true)
        smallArtist.ellipsize = TextUtils.TruncateAt.END
        smallTitles.addView(smallArtist, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })
        smallRow.addView(smallTitles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.CENTER_VERTICAL
            leftMargin = dp(14f)
        })
        panel.addView(smallRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
        lyricsView.delegate = object : Md3LyricsView.Delegate {
            override fun onAction(state: Int) {
                if (state == Md3LyricsView.STATE_OFFER) InuConfig.MD3_PLAYER_ONLINE_LYRICS.value = true
                fetchLyrics()
            }

            override fun onSeek(ms: Long) {
                getCurrent()?.let { MediaController.getInstance().seekToProgressMs(it, ms) }
            }
        }
        panel.addView(lyricsView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(16f) })
        sourceView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        sourceView.setSingleLine(true)
        sourceView.ellipsize = TextUtils.TruncateAt.END
        panel.addView(sourceView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16f)).apply { topMargin = dp(8f) })
    }

    fun bindTrack(mo: MessageObject, changed: Boolean) {
        smallTitle.text = mo.musicTitle
        smallArtist.text = mo.musicAuthor
        smallCover.bind(mo)
        if (changed) {
            lyricsKey = null
            if (lyricsMode) loadLyrics()
        }
    }

    fun onFileLoaded(mo: MessageObject) {
        smallCover.bind(mo)
        if (lyricsMode && lyricsView.state != Md3LyricsView.STATE_LYRICS) {
            lyricsKey = null
            loadLyrics()
        }
    }

    fun updatePosition(ms: Long) {
        if (lyricsMode) lyricsView.setPosition(ms)
    }

    fun applyColors(c: Md3PlayerColors) {
        smallCover.setColors(c.primaryContainer, c.onPrimaryContainer)
        smallTitle.setTextColor(c.onSurface)
        smallArtist.setTextColor(c.onSurfaceVariant)
        lyricsView.setColors(c)
        sourceView.setTextColor(c.onSurfaceVariant)
    }

    fun endAnimatorIfRunning() {
        lyricsAnimator?.let { if (it.isRunning) it.end() }
    }

    fun cancelAnimator() {
        lyricsAnimator?.removeAllListeners()
        lyricsAnimator?.cancel()
        lyricsAnimator = null
    }

    fun setMode(value: Boolean, animated: Boolean) {
        if (lyricsMode == value) return
        lyricsMode = value
        lyricsButton.setActive(value, animated)
        lyricsButton.setRadius(dp(if (value) 26f else 8f).toFloat(), animated)
        if (value) {
            loadLyrics()
            lyricsView.setPosition(getPositionMs())
        }
        cancelAnimator()
        val target = if (value) 1f else 0f
        if (!animated) {
            setLyricsFraction(target)
            return
        }
        panel.visibility = View.VISIBLE
        cover.visibility = View.VISIBLE
        titleRow.visibility = View.VISIBLE
        lyricsAnimator = ValueAnimator.ofFloat(lyricsFraction, target).apply {
            addUpdateListener { setLyricsFraction(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    lyricsAnimator = null
                    setLyricsFraction(target)
                }
            })
            duration = 360
            interpolator = SpringMotion.select(Md3PlayerMorphController.EMPHASIZED)
            start()
        }
    }

    private fun setLyricsFraction(f: Float) {
        lyricsFraction = f
        val playerAlpha = max(0f, 1f - f * 1.6f)
        val lyricsAlpha = max(0f, (f - 0.35f) / 0.65f)
        cover.alpha = playerAlpha
        titleRow.alpha = playerAlpha
        cover.translationY = -dp(24f) * f
        titleRow.translationY = -dp(24f) * f
        panel.alpha = lyricsAlpha
        panel.translationY = dp(24f) * (1f - f)
        cover.visibility = if (f >= 1f) View.INVISIBLE else View.VISIBLE
        titleRow.visibility = if (f >= 1f) View.INVISIBLE else View.VISIBLE
        panel.visibility = if (f <= 0f) View.GONE else View.VISIBLE
    }

    private fun lyricsQuery(mo: MessageObject): Md3OnlineLyrics.Query {
        val album = if (Md3PlayerArt.isPlaying(mo)) MediaController.getInstance().getAudioInfo()?.getAlbum() else null
        return Md3OnlineLyrics.Query(mo.getMusicAuthor(false), mo.getMusicTitle(false), album, mo.duration.roundToInt())
    }

    private fun loadLyrics() {
        val mo = getCurrent() ?: return
        val key = getCurrentKey()
        if (TextUtils.equals(lyricsKey, key)) return
        lyricsKey = key
        if (Md3PlayerArt.isPlaying(mo)) {
            val embedded = Md3Lyrics.parse(MediaController.getInstance().getAudioInfo()?.getLyrics(), false)
            if (embedded != null) {
                showLyrics(embedded)
                return
            }
        }
        val q = lyricsQuery(mo)
        if (!q.valid()) {
            lyricsView.showState(Md3LyricsView.STATE_NOT_FOUND)
            sourceView.text = null
            return
        }
        Md3OnlineLyrics.cached(q)?.let {
            showLyrics(it)
            return
        }
        lyricsView.showState(Md3LyricsView.STATE_LOADING)
        sourceView.text = null
        Md3OnlineLyrics.loadCached(q) { lyrics, _ ->
            if (!TextUtils.equals(key, getCurrentKey())) return@loadCached
            when {
                lyrics != null -> showLyrics(lyrics)
                InuConfig.MD3_PLAYER_ONLINE_LYRICS.value -> fetchLyrics()
                else -> lyricsView.showState(Md3LyricsView.STATE_OFFER)
            }
        }
    }

    private fun fetchLyrics() {
        val mo = getCurrent() ?: return
        val key = getCurrentKey()
        val q = lyricsQuery(mo)
        if (!q.valid() || Md3OnlineLyrics.knownMissing(q)) {
            lyricsView.showState(Md3LyricsView.STATE_NOT_FOUND)
            return
        }
        lyricsView.showState(Md3LyricsView.STATE_LOADING)
        sourceView.text = null
        Md3OnlineLyrics.fetch(q) { lyrics, status ->
            if (!TextUtils.equals(key, getCurrentKey())) return@fetch
            if (lyrics != null) {
                showLyrics(lyrics)
            } else {
                lyricsView.showState(if (status == Md3OnlineLyrics.ERROR) Md3LyricsView.STATE_ERROR else Md3LyricsView.STATE_NOT_FOUND)
            }
        }
    }

    private fun showLyrics(lyrics: Md3Lyrics) {
        if (lyrics.instrumental) {
            lyricsView.showState(Md3LyricsView.STATE_INSTRUMENTAL)
            sourceView.text = Md3OnlineLyrics.PROVIDER
            return
        }
        lyricsView.setLyrics(lyrics, getPositionMs())
        sourceView.text = if (lyrics.online) {
            LocaleController.formatString(if (lyrics.synced) R.string.InuMd3PlayerSourceSynced else R.string.InuMd3PlayerSourcePlain, Md3OnlineLyrics.PROVIDER)
        } else {
            str(if (lyrics.synced) R.string.InuMd3PlayerSourceSyncedFile else R.string.InuMd3PlayerSourcePlainFile)
        }
    }
}
