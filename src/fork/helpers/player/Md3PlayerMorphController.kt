package desu.inugram.helpers.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.LaunchActivity
import kotlin.math.max
import kotlin.math.min

internal class Md3PlayerMorphController(
    private val root: FrameLayout,
    private val layout: ViewGroup,
    private val activity: LaunchActivity?,
    private val cover: Md3CoverImage,
    private val smallCover: Md3CoverImage,
    private val host: Host,
) {
    interface Host {
        fun getColors(): Md3PlayerColors
        fun isLyricsHalfOrMore(): Boolean
        fun isLyricsFull(): Boolean
        fun endLyricsAnimator()
        fun isDismissed(): Boolean
        fun isMenuShown(): Boolean
        fun getDimAlpha(): Int
        fun setBackAlpha(alpha: Int)
        fun setBars(lightStatus: Boolean, lightNav: Boolean)
        fun applySystemBars(force: Boolean)
        fun cancelSheetAnimation()
        fun onDismissRequest()
        fun onBackPressedRequest()
        fun finishMorphClose()
        fun onOpenMorphEnd()
    }

    companion object {
        internal val EMPHASIZED = CubicBezierInterpolator(0.2, 0.0, 0.0, 1.0)
        private val BACK_GESTURE = PathInterpolator(0.1f, 0.1f, 0f, 1f)

        private fun lerpRect(a: RectF, b: RectF, t: Float, out: RectF) {
            out.set(a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t, a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t)
        }
    }

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val morphFrom = RectF()
    private val morphTo = RectF()
    private val morphCoverFrom = RectF()
    private val morphCoverTo = RectF()
    private val morphRect = RectF()
    private val morphCover = RectF()
    private val morphSrc = Rect()
    private val morphPath = Path()
    private val morphPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val morphCoverBase = RectF()

    private var miniSource: Md3MiniPlayerView? = null
    private var morphAnimator: ValueAnimator? = null
    private var morphProgress = -1f
    private var morphFromRadius = 0f
    private var morphToRadius = 0f
    private var morphCoverFromRadius = 0f
    private var morphCoverToRadius = 0f
    private var morphFromColor = 0
    private var morphSnapshot: Bitmap? = null
    private var morphCoverBitmap: Bitmap? = null
    private var morphBarsState = -1
    private var underLightStatus = false
    private var underLightNav = false
    private var morphCoverView: View? = null
    private var morphCoverBaseRadius = 0f
    private var backPreview = false
    private var backProgress = 0f
    private var backDirection = 0
    private var backAnimator: ValueAnimator? = null
    private var backGesture = false
    private var backCallback: Any? = null

    var skipMorph = false
    var closing = false
        private set

    val isMorphing: Boolean get() = morphProgress >= 0f
    val isActive: Boolean get() = morphProgress >= 0f || closing

    fun setTransitionSource(source: Md3MiniPlayerView?) {
        miniSource = source
    }

    fun restoreMiniSource() {
        miniSource?.setTransitionHidden(false)
    }

    fun tryStartOpenMorph(): Boolean {
        root.translationY = 0f
        if (!prepareMorph(true)) return false
        morphTo.set(0f, 0f, root.width.toFloat(), root.height.toFloat())
        morphToRadius = 0f
        startMorph(0f, 1f, 420L) {
            clearMorph()
            restoreMorphCover()
            cover.translationZ = -cover.elevation
            cover.animate().translationZ(0f).setDuration(250).start()
            morphBarsState = -1
            host.applySystemBars(true)
            host.onOpenMorphEnd()
        }
        return true
    }

    fun tryStartCloseMorph(detach: () -> Unit): Boolean {
        val mini = miniSource
        if (skipMorph || mini == null || host.isDismissed()) return false
        if (morphProgress >= 0f) {
            val preview = backPreview
            closing = true
            detach()
            cancelBackAnimator()
            if (preview) {
                backPreview = false
                morphCoverView?.visibility = View.INVISIBLE
            }
            startMorph(morphProgress, 0f, if (preview) 380L else 300L) {
                miniSource?.setTransitionHidden(false)
                host.finishMorphClose()
            }
            return true
        }
        val ty = root.translationY
        root.translationY = 0f
        if (prepareMorph(true)) {
            closing = true
            detach()
            host.cancelSheetAnimation()
            morphTo.set(0f, ty, root.width.toFloat(), root.height + ty)
            morphToRadius = dp(28f) * clamp01(ty / dp(56f))
            morphCoverTo.offset(0f, ty)
            startMorph(1f, 0f, 380L) {
                miniSource?.setTransitionHidden(false)
                host.finishMorphClose()
            }
            return true
        }
        root.translationY = ty
        return false
    }

    fun cancelOnImmediateDismiss() {
        morphAnimator?.let {
            it.removeAllListeners()
            it.cancel()
        }
        morphAnimator = null
        if (morphProgress >= 0f) {
            cancelBackAnimator()
            backPreview = false
            restoreMorphCover()
            clearMorph()
        }
        miniSource?.setTransitionHidden(false)
    }

    fun registerBack(dialog: Dialog) {
        if (Build.VERSION.SDK_INT < 34 || backCallback != null) return
        registerBackApi34(dialog)
    }

    fun unregisterBack(dialog: Dialog) {
        val callback = backCallback ?: return
        backCallback = null
        if (Build.VERSION.SDK_INT >= 34) unregisterBackApi34(dialog, callback)
    }

    @RequiresApi(34)
    private fun registerBackApi34(dialog: Dialog) {
        val callback = createBackCallback()
        dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        backCallback = callback
    }

    @RequiresApi(34)
    private fun unregisterBackApi34(dialog: Dialog, callback: Any) {
        dialog.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback as OnBackAnimationCallback)
    }

    @RequiresApi(34)
    private fun createBackCallback(): OnBackAnimationCallback = object : OnBackAnimationCallback {
        override fun onBackStarted(backEvent: BackEvent) {
            val edge = backEvent.swipeEdge
            backGesture = !host.isDismissed() && onBackPreviewStarted(if (edge == BackEvent.EDGE_LEFT) 1 else if (edge == BackEvent.EDGE_RIGHT) -1 else 0)
        }

        override fun onBackProgressed(backEvent: BackEvent) {
            if (backGesture) onBackPreviewProgressed(backEvent.progress)
        }

        override fun onBackCancelled() {
            if (backGesture) {
                backGesture = false
                onBackPreviewCancelled()
            }
        }

        override fun onBackInvoked() {
            val preview = backGesture
            backGesture = false
            if (preview) host.onDismissRequest() else host.onBackPressedRequest()
        }
    }

    private fun rectInRoot(view: View, out: RectF) {
        var x = 0f
        var y = 0f
        var v: View? = view
        while (v != null && v !== root) {
            x += v.left + v.translationX
            y += v.top + v.translationY
            v = v.parent as? View
        }
        val px = view.pivotX
        val py = view.pivotY
        val sx = view.scaleX
        val sy = view.scaleY
        out.set(x + px * (1f - sx), y + py * (1f - sy), x + px + (view.width - px) * sx, y + py + (view.height - py) * sy)
    }

    private fun prepareMorph(hideCover: Boolean): Boolean {
        val mini = miniSource
        if (skipMorph || mini == null || !mini.canTransition() || root.width == 0 || !root.isAttachedToWindow) return false
        host.endLyricsAnimator()
        val coverView: Md3CoverImage = if (host.isLyricsHalfOrMore()) smallCover else cover
        morphCoverView = coverView
        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        mini.getCardRect(morphFrom)
        morphFrom.offset(-loc[0].toFloat(), -loc[1].toFloat())
        mini.getCoverRect(morphCoverFrom)
        morphCoverFrom.offset(-loc[0].toFloat(), -loc[1].toFloat())
        morphFromRadius = mini.cardRadius
        morphCoverFromRadius = mini.coverRadius
        morphFromColor = mini.cardColor
        recycleSnapshot()
        morphSnapshot = mini.captureCard()
        morphCoverBitmap = coverView.imageReceiver.bitmap ?: mini.coverBitmap
        rectInRoot(coverView, morphCoverTo)
        morphCoverToRadius = if (coverView === cover) dp(28f) * cover.scaleX else dp(16f).toFloat()
        val decor = activity?.window?.decorView
        if (decor != null) {
            @Suppress("DEPRECATION")
            val flags = decor.systemUiVisibility
            underLightStatus = flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR != 0
            underLightNav = Build.VERSION.SDK_INT >= 26 && flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR != 0
        }
        morphBarsState = -1
        mini.setTransitionHidden(true)
        if (hideCover) coverView.visibility = View.INVISIBLE
        layout.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        return true
    }

    private fun restoreMorphCover() {
        val view = morphCoverView
        if (view === cover || view == null) {
            cover.visibility = if (host.isLyricsFull()) View.INVISIBLE else View.VISIBLE
        } else {
            view.visibility = View.VISIBLE
        }
    }

    private fun onBackPreviewStarted(direction: Int): Boolean {
        if (miniSource == null || skipMorph) return false
        if (closing || (morphProgress >= 0f && !backPreview)) return true
        if (host.isMenuShown()) return false
        if (backPreview) {
            cancelBackAnimator()
        } else if (root.translationY != 0f || !prepareMorph(false)) {
            return false
        } else {
            morphCoverBase.set(morphCoverTo)
            morphCoverBaseRadius = morphCoverToRadius
            morphProgress = 1f
            backProgress = 0f
            backPreview = true
        }
        backDirection = direction
        applyBackPreview()
        return true
    }

    private fun onBackPreviewProgressed(progress: Float) {
        if (!backPreview || closing) return
        cancelBackAnimator()
        backProgress = progress
        applyBackPreview()
    }

    private fun onBackPreviewCancelled() {
        if (!backPreview || closing) return
        cancelBackAnimator()
        backAnimator = ValueAnimator.ofFloat(backProgress, 0f).apply {
            addUpdateListener {
                backProgress = it.animatedValue as Float
                applyBackPreview()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    backAnimator = null
                    backPreview = false
                    clearMorph()
                    miniSource?.setTransitionHidden(false)
                    morphBarsState = -1
                    host.applySystemBars(true)
                }
            })
            duration = (250 * clamp01(backProgress)).toLong()
            interpolator = SpringMotion.select(CubicBezierInterpolator.DEFAULT)
            start()
        }
    }

    private fun applyBackPreview() {
        val t = BACK_GESTURE.getInterpolation(clamp01(backProgress))
        val w = root.width.toFloat()
        val h = root.height.toFloat()
        val s = 1f - 0.1f * t
        val inset = (w - w * s) / 2f
        val left = inset + max(0f, inset - dp(8f)) * backDirection
        val top = max(h / 2f, min(h, morphFrom.centerY())) * (1f - s)
        morphTo.set(left, top, left + w * s, top + h * s)
        morphToRadius = dp(28f) * t
        morphCoverTo.set(left + morphCoverBase.left * s, top + morphCoverBase.top * s, left + morphCoverBase.right * s, top + morphCoverBase.bottom * s)
        morphCoverToRadius = morphCoverBaseRadius * s
        applyMorph()
    }

    private fun cancelBackAnimator() {
        backAnimator?.let {
            it.removeAllListeners()
            it.cancel()
        }
        backAnimator = null
    }

    private fun startMorph(from: Float, to: Float, duration: Long, onEnd: () -> Unit) {
        morphAnimator?.let {
            it.removeAllListeners()
            it.cancel()
        }
        morphProgress = from
        applyMorph()
        morphAnimator = ValueAnimator.ofFloat(from, to).apply {
            addUpdateListener {
                morphProgress = it.animatedValue as Float
                applyMorph()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    morphAnimator = null
                    onEnd()
                }
            })
            this.duration = duration
            interpolator = SpringMotion.select(EMPHASIZED)
            start()
        }
    }

    private fun applyMorph() {
        val p = morphProgress
        lerpRect(morphFrom, morphTo, p, morphRect)
        val s = morphRect.width() / max(1, root.width)
        layout.pivotX = 0f
        layout.pivotY = 0f
        layout.scaleX = s
        layout.scaleY = s
        layout.translationX = morphRect.left
        layout.translationY = morphRect.top
        layout.alpha = clamp01((p - 0.35f) / 0.65f)
        host.setBackAlpha((host.getDimAlpha() * clamp01(p)).toInt())
        updateMorphBars()
        root.invalidate()
    }

    private fun clearMorph() {
        morphProgress = -1f
        layout.scaleX = 1f
        layout.scaleY = 1f
        layout.translationX = 0f
        layout.translationY = 0f
        layout.alpha = 1f
        layout.setLayerType(View.LAYER_TYPE_NONE, null)
        recycleSnapshot()
        morphCoverBitmap = null
        root.invalidate()
    }

    private fun recycleSnapshot() {
        morphSnapshot?.recycle()
        morphSnapshot = null
    }

    private fun updateMorphBars() {
        val state = if (morphProgress > 0.5f) 1 else 0
        if (state == morphBarsState) return
        morphBarsState = state
        if (state == 1) {
            val light = host.getColors().lightStatusBar()
            host.setBars(light, light)
        } else {
            host.setBars(underLightStatus, underLightNav)
        }
    }

    fun drawMorphBackground(canvas: Canvas) {
        val p = morphProgress
        lerpRect(morphFrom, morphTo, p, morphRect)
        val r = morphFromRadius + (morphToRadius - morphFromRadius) * p
        morphPath.rewind()
        morphPath.addRoundRect(morphRect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(morphPath)
        backgroundPaint.color = ColorUtils.blendARGB(morphFromColor, host.getColors().surface, clamp01(p / 0.5f))
        canvas.drawRect(morphRect, backgroundPaint)
    }

    fun drawMorphForeground(canvas: Canvas) {
        val p = morphProgress
        val snapshot = morphSnapshot
        if (snapshot != null && !snapshot.isRecycled) {
            val a = 1f - clamp01(p / 0.3f)
            if (a > 0f) {
                canvas.save()
                val s = morphRect.width() / snapshot.width
                canvas.translate(morphRect.left, morphRect.top)
                canvas.scale(s, s)
                morphPaint.alpha = (255 * a).toInt()
                canvas.drawBitmap(snapshot, 0f, 0f, morphPaint)
                canvas.restore()
            }
        }
        canvas.restore()
        if (backPreview) return
        lerpRect(morphCoverFrom, morphCoverTo, p, morphCover)
        val r = morphCoverFromRadius + (morphCoverToRadius - morphCoverFromRadius) * p
        morphPath.rewind()
        morphPath.addRoundRect(morphCover, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(morphPath)
        val bitmap = morphCoverBitmap
        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            val bw = bitmap.width
            val bh = bitmap.height
            val ratio = morphCover.width() / max(1f, morphCover.height())
            if (bw / bh.toFloat() > ratio) {
                val w = (bh * ratio).toInt()
                val x = (bw - w) / 2
                morphSrc.set(x, 0, x + w, bh)
            } else {
                val h = (bw / ratio).toInt()
                val y = (bh - h) / 2
                morphSrc.set(0, y, bw, y + h)
            }
            morphPaint.alpha = 255
            canvas.drawBitmap(bitmap, morphSrc, morphCover, morphPaint)
        } else {
            backgroundPaint.color = host.getColors().primaryContainer
            canvas.drawRect(morphCover, backgroundPaint)
        }
        canvas.restore()
    }
}
