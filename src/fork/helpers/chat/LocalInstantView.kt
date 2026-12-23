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
    private val excluded = Regex("(^|[./_?&=-])(auth|oauth2?|login|signin|checkout|payments?|pay|authorize|token|password|callback|sso)([./_?&=-]|$)", RegexOption.IGNORE_CASE)

    @JvmStatic
    fun offer(layout: ArticleViewer.PageLayout, web: BotWebViewContainer.MyWebView?, url: String?,
              active: BooleanSupplier, open: Utilities.Callback<TLRPC.WebPage>) {
        if (!InuConfig.AUTO_INSTANT_VIEW.value || web == null || url.isNullOrBlank() || attempted.put(web, true) != null) return
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase() ?: return
        if (uri.scheme !in setOf("http", "https") || uri.userInfo != null || excluded.containsMatchIn(Uri.decode(url))) return
        if (listOf("t.me", "telegram.org", "telegram.me", "telegram.dog", "telegra.ph").any { host == it || host.endsWith(".$it") }) return
        fun eligible() = InuConfig.AUTO_INSTANT_VIEW.value && active.asBoolean && !ApplicationLoader.mainInterfacePaused &&
            layout.isShown && layout.hasWindowFocus() && layout.webView === web && web.isPageLoaded &&
            web.url == url && web.progress == 100 && !web.canGoBack()
        web.postDelayed({
            if (eligible()) {
                WebInstantView.generate(web, false) { result ->
                    val page = result?.webpage ?: return@generate
                    val readable = page.cached_page?.blocks?.filterIsInstance<TL_iv.pageBlockParagraph>()
                        ?.sumOf { ArticleViewer.getPlainText(it.text)?.trim()?.length ?: 0 } ?: 0
                    if (readable >= 180 && eligible()) open.run(page) else WebInstantView.recycle(page)
                }
            }
        }, 600L)
    }
}
