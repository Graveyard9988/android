package desu.inugram.helpers.chat

import android.net.Uri
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.ui.ArticleViewer
import org.telegram.ui.web.BotWebViewContainer
import org.telegram.ui.web.WebInstantView
import java.util.WeakHashMap
import java.util.function.BooleanSupplier

object LocalInstantView {
    private val attempted = WeakHashMap<BotWebViewContainer.MyWebView, Boolean>()
    private val excluded = Regex(
        "(?:^|[^a-z0-9])(?:auth|oauth2?|login|log-in|signin|sign-in|signup|account|accounts|checkout|payments?|pay|" +
            "authorize|token|password|callback|sso|session|reset|verify|verification|otp|banking|wallet|invoice|secret|credentials|code)(?:[^a-z0-9]|$)",
        RegexOption.IGNORE_CASE
    )

    @JvmStatic
    fun offer(layout: ArticleViewer.PageLayout, web: BotWebViewContainer.MyWebView?, url: String?,
              active: BooleanSupplier, open: Utilities.Callback<TLRPC.WebPage>) {
        if (!InuConfig.AUTO_INSTANT_VIEW.value || web == null || url.isNullOrBlank() || web in attempted) return
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return
        if (uri.scheme !in setOf("http", "https") || uri.userInfo != null || excluded.containsMatchIn(Uri.decode(url))) return
        if (listOf("t.me", "telegram.org", "telegram.me", "telegram.dog", "telegra.ph").any { host == it || host.endsWith(".$it") }) return
        if (web.url != url || web.canGoBack()) return
        fun samePage() = InuConfig.AUTO_INSTANT_VIEW.value && layout.webView === web && web.url == url && !web.canGoBack()
        fun activePage() = samePage() && active.asBoolean && !ApplicationLoader.mainInterfacePaused &&
            layout.isShown && layout.hasWindowFocus()
        fun extract(wait: Int, retry: Boolean) {
            if (!samePage() || web in attempted) return
            if (!activePage() || !web.isPageLoaded || web.progress != 100) {
                if (wait < 60 && layout.isAttachedToWindow) layout.postDelayed({ extract(wait + 1, retry) }, 500L)
                return
            }
            attempted[web] = true
            WebInstantView.generate(web, false) { result ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    val page = result?.webpage
                    val paragraphs = page?.cached_page?.blocks?.filterIsInstance<TL_iv.pageBlockParagraph>().orEmpty()
                    val length = paragraphs.sumOf { ArticleViewer.getPlainText(it.text)?.trim()?.length ?: 0 }
                    val readable = length >= 180 || length >= 80 && (paragraphs.size >= 2 || !page?.title.isNullOrBlank())
                    if (page != null && readable && activePage() && web.isPageLoaded && web.progress == 100) {
                        open.run(page)
                    } else {
                        if (page != null) WebInstantView.recycle(page)
                        attempted.remove(web)
                        if (retry && samePage()) web.postDelayed({ extract(0, false) }, 1500L)
                    }
                }
            }
        }
        web.postDelayed({ extract(0, true) }, 600L)
    }
}
