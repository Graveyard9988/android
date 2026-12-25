package desu.inugram.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.plugins.EntinyScanner
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RadialProgressView
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import ua.lezneve.pluginguard.PluginGuard

internal object PluginScanSheet {
    private val riskLabels = intArrayOf(
        R.string.InuPluginRiskNone, R.string.InuPluginRiskLow, R.string.InuPluginRiskMedium,
        R.string.InuPluginRiskHigh, R.string.InuPluginRiskCritical,
    )

    private fun riskLevel(risk: String?): Int? = when (risk) {
        "none" -> 0
        "low" -> 1
        "medium" -> 2
        "high" -> 3
        "critical" -> 4
        else -> null
    }

    fun riskLabel(risk: String?): Int? = riskLevel(risk)?.let { riskLabels[it] }

    fun statusCard(
        context: Context,
        resources: Theme.ResourcesProvider?,
        title: String,
        finished: Boolean,
        decision: PluginGuard.Decision?,
        open: () -> Unit,
    ): View {
        val accent = Theme.getColor(when {
            !finished -> Theme.key_windowBackgroundWhiteBlueText
            decision == PluginGuard.Decision.NO_FINDINGS -> Theme.key_windowBackgroundWhiteGreenText
            decision == null || decision == PluginGuard.Decision.BLOCK -> Theme.key_text_RedRegular
            else -> Theme.key_windowBackgroundWhiteBlueText
        }, resources)
        val muted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resources)
        val surface = Theme.getColor(Theme.key_windowBackgroundWhite, resources)
        val icon = when {
            !finished -> R.drawable.entiny_code
            decision == PluginGuard.Decision.NO_FINDINGS -> R.drawable.msg_permissions
            else -> R.drawable.entiny_warning
        }
        val tile = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = Theme.createSimpleSelectorRoundRectDrawable(
                dp(18f), surface, Theme.multAlpha(accent, 0.16f),
            )
            addView(FrameLayout(context).apply {
                background = Theme.createRoundRectDrawable(dp(12f), Theme.multAlpha(accent, 0.14f))
                val indicator = if (finished) {
                    ImageView(context).apply {
                        setImageResource(icon)
                        setColorFilter(accent)
                    }
                } else {
                    RadialProgressView(context, resources).apply {
                        setSize(dp(18f))
                        setProgressColor(accent)
                    }
                }
                addView(indicator, LayoutHelper.createFrame(22, 22, Gravity.CENTER))
            }, LayoutHelper.createLinear(40, 40))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = title
                    textSize = 16f
                    typeface = AndroidUtilities.bold()
                    setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resources))
                })
                if (finished) {
                    addView(TextView(context).apply {
                        text = getString(if (decision == PluginGuard.Decision.INCOMPLETE) {
                            R.string.InuPluginScanCoverage
                        } else {
                            R.string.MoreInfo
                        })
                        textSize = 13f
                        setTextColor(muted)
                    })
                }
            }, LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f).apply { marginStart = dp(12f) })
            if (finished) {
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.msg_arrowright)
                    setColorFilter(muted)
                    scaleX = if (LocaleController.isRTL) -1f else 1f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginStart = dp(8f) })
                isFocusable = true
                setOnClickListener { open() }
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(4f), dp(12f), dp(10f))
            addView(tile, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
    }

    fun show(
        context: Context,
        resources: Theme.ResourcesProvider?,
        result: PluginGuard.Result?,
        source: String,
    ) {
        val ink = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resources)
        val muted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resources)
        val surface = Theme.getColor(Theme.key_windowBackgroundWhite, resources)
        val inset = Theme.getColor(Theme.key_windowBackgroundGray, resources)
        val accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, resources)
        val danger = Theme.getColor(Theme.key_text_RedRegular, resources)
        val panel = ColorUtils.blendARGB(surface, ink, 0.045f)
        fun outline(color: Int, radius: Float) = GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(color)
            setStroke(dp(1f), Theme.multAlpha(ink, 0.10f))
        }
        fun label(value: CharSequence, size: Float, color: Int) = TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
        }
        fun codeBlock(evidence: List<String>): View {
            val snippets = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                evidence.forEach { code ->
                    addView(label(code, 13f, ink).apply {
                        typeface = Typeface.MONOSPACE
                        setTextIsSelectable(true)
                        setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                    }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
                }
            }
            return (if (evidence.size > 5) EvidenceScroll(context, snippets) else snippets).apply {
                background = outline(inset, 12f)
            }
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(24f))
        }
        val sheet = BottomSheet.Builder(context, false, resources).create()
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(getString(R.string.InuPluginScanReport), 22f, ink).apply {
                typeface = AndroidUtilities.bold()
            }, LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.msg_close)
                setColorFilter(muted)
                setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
                background = Theme.createSimpleSelectorRoundRectDrawable(dp(22f), panel, Theme.multAlpha(ink, 0.12f))
                contentDescription = getString(R.string.Close)
                setOnClickListener { sheet.dismiss() }
            }, LayoutHelper.createLinear(44, 44))
        }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4f, 0f, 0f, 12f))
        val report = result?.reportJson()?.let(::JSONObject)
        val risk = riskLevel(result?.takeIf { report != null }?.riskLevel())
        val coverage = if (result?.decision() == PluginGuard.Decision.INCOMPLETE && report != null) {
            val limits = report.getJSONArray("limits")
            val hasUnresolvedFlow = (0 until limits.length()).any {
                val reason = limits.getString(it)
                reason.endsWith("_not_resolved") || reason.endsWith("_not_modeled") || reason == "unresolved_call_target"
            }
            getString(if (hasUnresolvedFlow) R.string.InuPluginScanCoverageFlow else R.string.InuPluginScanCoverage)
        } else if (report == null) {
            getString(R.string.InuPluginScanFailed)
        } else if (report.getJSONArray("limits").length() == 0 &&
            (report.optJSONObject("coverage")?.optJSONArray("unsupported_constructs")?.length() ?: 0) > 0) {
            getString(R.string.InuPluginScanContained)
        } else null
        val unresolved = report?.let { EntinyScanner.unresolved(it, source) }.orEmpty()
        if (risk != null || coverage != null) {
            val summary = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                background = outline(panel, 18f)
                if (risk != null) {
                    val riskLabel = getString(riskLabels[risk])
                    addView(label(riskLabel, 17f, ink).apply { typeface = AndroidUtilities.bold() })
                    addView(RiskScale(context, risk, ink),
                        LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30))
                }
                if (coverage != null) addView(label(coverage, 14f, muted))
                if (unresolved.isNotEmpty()) addView(codeBlock(unresolved),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 10f, 0f, 0f))
            }
            body.addView(summary, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 14f))
        }
        val groups = EntinyScanner.findings(result, source).groupBy { findingCopy(it) }
        for ((copy, findings) in groups) {
            val severity = findings.maxOf { it.severity }
            val evidence = findings.flatMap { it.evidence }.distinct()
            val tint = if (severity >= 2) danger else if (severity == 1) accent else muted
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = outline(panel, 18f)
            }
            val title = getString(copy.first)
            val heading = SpannableStringBuilder(title).append("\u00a0\u00a0")
                .append(SettingsBadge.inlineCount(findings.sumOf { it.count }, tint))
            val header = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56f)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            }
            header.addView(ImageView(context).apply {
                setImageResource(if (severity >= 2) R.drawable.entiny_warning else R.drawable.entiny_code)
                setColorFilter(tint)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                background = Theme.createRoundRectDrawable(dp(11f), Theme.multAlpha(tint, 0.14f))
            }, LayoutHelper.createLinear(38, 38))
            header.addView(label(heading, 16f, ink).apply {
                typeface = AndroidUtilities.bold()
            }, LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f).apply { marginStart = dp(12f) })
            card.addView(header)
            val details = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(12f), 0, dp(12f), dp(12f))
                val message = getString(copy.second)
                if (message.isNotBlank()) addView(label(message, 14f, muted))
                if (evidence.isNotEmpty()) {
                    addView(codeBlock(evidence), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 8f, 0f, 0f))
                }
            }
            if (details.childCount > 0) {
                val chevron = ImageView(context).apply {
                    setImageResource(R.drawable.msg_arrowright)
                    setColorFilter(muted)
                    rotation = 90f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                header.addView(chevron, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(10f) })
                header.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resources), Theme.RIPPLE_MASK_ALL)
                header.isFocusable = true
                header.setOnClickListener {
                    val open = details.visibility != View.VISIBLE
                    details.visibility = if (open) View.VISIBLE else View.GONE
                    chevron.rotation = if (open) -90f else 90f
                }
            }
            card.addView(details)
            body.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 8f))
        }
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val preferred = (getResources().displayMetrics.heightPixels * 0.72f).toInt()
                val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    preferred
                } else {
                    MeasureSpec.getSize(heightMeasureSpec)
                }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(preferred, available), MeasureSpec.AT_MOST))
            }
        }.apply {
            isNestedScrollingEnabled = false
            addView(body)
        }
        sheet.setCustomView(scroll)
        sheet.setBackgroundColor(inset)
        sheet.setCanDismissWithSwipe(false)
        sheet.setCanDismissWithTouchOutside(false)
        sheet.show()
    }

    private fun findingCopy(finding: EntinyScanner.FindingGroup): Pair<Int, Int> {
        val rule = finding.rule
        val category = finding.category
        return when {
            rule == "unsafe-grant" -> R.string.InuPluginFindingGrant to R.string.InuPluginFindingGrantInfo
            rule == "reflection" || rule == "dex-reflection-call" -> R.string.InuPluginFindingReflection to R.string.InuPluginFindingReflectionInfo
            rule == "method-hook" || rule == "extera-hook-entry" || rule == "native-hook-symbol" ->
                R.string.InuPluginFindingHook to R.string.InuPluginFindingHookInfo
            EntinyScanner.isDestination(rule) -> R.string.InuPluginFindingDestination to R.string.InuPluginFindingDestinationInfo
            "sensitive-to-network" in rule -> R.string.InuPluginFindingDataTransfer to R.string.InuPluginFindingDataTransferInfo
            "remote-code" in rule || rule == "remote-archive-drop" ->
                R.string.InuPluginFindingRemoteCode to R.string.InuPluginFindingRemoteCodeInfo
            category == "account" -> R.string.InuPluginFindingAccount to R.string.InuPluginFindingAccountInfo
            category == "network" -> R.string.InuPluginFindingNetwork to R.string.InuPluginFindingNetworkInfo
            category == "files" -> R.string.InuPluginFindingFiles to R.string.InuPluginFindingFilesInfo
            category == "messages" -> R.string.InuPluginFindingMessages to R.string.InuPluginFindingMessagesInfo
            category == "privacy" && finding.severity == 0 -> R.string.InuPluginFindingPrivacy to R.string.InuPluginFindingReadInfo
            category == "privacy" -> R.string.InuPluginFindingPrivacy to R.string.InuPluginFindingPrivacyInfo
            category == "permissions" -> R.string.InuPluginFindingScope to R.string.InuPluginFindingScopeInfo
            category == "device" -> R.string.InuPluginFindingDevice to R.string.InuPluginFindingDeviceInfo
            category == "packages" -> R.string.InuPluginFindingDependency to R.string.InuPluginFindingDependencyInfo
            category == "security" -> R.string.InuPluginFindingSecurity to R.string.InuPluginFindingSecurityInfo
            category == "app" -> R.string.InuPluginFindingApp to R.string.InuPluginFindingAppInfo
            else -> R.string.InuPluginFindingCode to R.string.InuPluginFindingCodeInfo
        }
    }

    private class EvidenceScroll(context: Context, private val snippets: LinearLayout) : ScrollView(context) {
        private var touchY = 0f

        init {
            addView(snippets)
            isNestedScrollingEnabled = false
            isVerticalScrollBarEnabled = true
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val height = (0 until 5).sumOf { snippets.getChildAt(it).measuredHeight }.coerceAtMost(dp(260f))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchY = event.y
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = event.y - touchY
                    if (kotlin.math.abs(delta) > dp(8f) && !canScrollVertically(if (delta > 0) -1 else 1)) {
                        parent.requestDisallowInterceptTouchEvent(false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent.requestDisallowInterceptTouchEvent(false)
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private class RiskScale(
        context: Context, private val level: Int, private val marker: Int,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val colors = intArrayOf(
            0xff32ad8c.toInt(), 0xff82b64f.toInt(), 0xffdda92b.toInt(),
            0xffe67c39.toInt(), 0xffd94e60.toInt(),
        )

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val gap = dp(4f).toFloat()
            val widthPerStep = (width - gap * 4) / 5
            if (widthPerStep <= 0f) return
            val y = height * 0.48f
            val radius = dp(3f).toFloat()
            repeat(5) { step ->
                val left = step * (widthPerStep + gap)
                paint.color = if (step == level) colors[step] else Theme.multAlpha(colors[step], 0.62f)
                canvas.drawRoundRect(left, y - radius, left + widthPerStep, y + radius, radius, radius, paint)
            }
            paint.color = marker
            canvas.drawCircle(level * (widthPerStep + gap) + widthPerStep * 0.5f, y + dp(9f), dp(2f).toFloat(), paint)
        }
    }
}
