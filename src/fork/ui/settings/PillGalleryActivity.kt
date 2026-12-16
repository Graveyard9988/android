package desu.inugram.ui.settings

import desu.inugram.helpers.pillstack.custom.PillAction
import desu.inugram.helpers.pillstack.custom.PillIcon
import desu.inugram.helpers.pillstack.custom.PillRule
import desu.inugram.helpers.pillstack.custom.PillSpec
import desu.inugram.helpers.pillstack.custom.PillStyle
import desu.inugram.helpers.pillstack.custom.TelegramPills
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import java.net.URI
import java.util.Calendar

internal class PillGalleryActivity : PillForm() {
    override fun getTitle() = getString(R.string.InuPillGallery)

    override fun form() {
        button(getString(R.string.InuPillCreate), icon = R.drawable.msg_add) {
            presentFragment(PillEditorActivity(PillSpec()))
        }.accent = true
        button(getString(R.string.InuPillAction), icon = R.drawable.msg_pin) {
            presentFragment(PillEditorActivity(PillSpec(name = getString(R.string.SavedMessages), text = getString(R.string.SavedMessages),
                icon = PillIcon("res", "msg_folder"), tap = PillAction("saved"), color = "BLUE")))
        }
        info()
        header(R.string.InuPillTelegram)
        for ((kind, res) in TelegramPills.sources) {
            if (kind == "http" || kind == "local") continue
            val spec = preset(kind)
            button(getString(res), icon = PillStyle.resource(spec.icon)) { presentFragment(PillEditorActivity(spec)) }
        }
        info()
        header(R.string.InuPillTemplates)
        val year = Calendar.getInstance().get(Calendar.YEAR) + 1
        val date = PillSpec(name = getString(R.string.InuPillCountdown), icon = PillIcon("res", "filled_poll_deadline_24"),
            text = "{\$now|until:$year-01-01}", color = "PURPLE", tap = PillAction("none"))
        button(date.name, icon = PillStyle.resource(date.icon)) { presentFragment(PillEditorActivity(date)) }
        for (spec in network()) {
            button(spec.name, URI(spec.url.replace("{lat}", "0").replace("{lon}", "0")
                .replace("{secret.address}", "0")).host, PillStyle.resource(spec.icon)) {
                presentFragment(PillEditorActivity(spec))
            }
        }
        info(getString(R.string.InuPillTemplateInfo))
    }

    companion object {
        fun preset(kind: String): PillSpec {
            val icon = when (kind) {
                "folder" -> "msg_folder"
                "chat" -> "msg_channel"
                "contact" -> "entiny_eye"
                "downloads" -> "msg_download"
                "archive" -> "msg_archive"
                "proxy" -> "proxy_on_solar"
                "ghost" -> "inu_ghost"
                "timer" -> "filled_poll_deadline_24"
                else -> "msg_filled_datausage"
            }
            val tap = when (kind) {
                "contact" -> "chat"
                "proxy" -> "proxies"
                "ghost" -> "timedGhost"
                "http", "local" -> "details"
                else -> kind
            }
            return PillSpec(
                source = kind, name = getString(TelegramPills.sources.getValue(kind)).take(32),
                icon = if (kind == "mentions") PillIcon("emoji", "📨") else PillIcon("res", icon),
                tap = PillAction(tap), text = if (kind == "http") "{\$status}" else if (kind == "local") "" else "{value}",
                color = if (kind == "ghost") "PURPLE" else "BLUE",
            )
        }

        private fun network(): List<PillSpec> {
            val base = PillSpec(source = "http", color = "BLUE")
            return listOf(
                base.copy(name = "Bitcoin", icon = PillIcon("res", "pillstack_btc"), color = "GREEN_DEEP",
                    url = "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin&vs_currencies=usd&include_24hr_change=true",
                    text = "{bitcoin.usd|compact} $ {bitcoin.usd_24h_change|fixed:1|sign}%",
                    rules = listOf(PillRule("bitcoin.usd_24h_change", "<", "0", color = "RED"))),
                base.copy(name = "USD → EUR", icon = PillIcon("res", "pillstack_usd"), color = "GREEN_DEEP",
                    url = "https://open.er-api.com/v6/latest/USD", text = "{rates.EUR|fixed:3} €", refresh = 3600),
                base.copy(name = "GitHub", icon = PillIcon("res", "pillstack_github"), color = "GRAPHITE",
                    url = "https://api.github.com/repos/entinyGram/android", text = "★ {stargazers_count|compact}",
                    tap = PillAction("link", "https://github.com/entinyGram/android")),
                base.copy(name = getString(R.string.InuPillSite), icon = PillIcon("res", "pillstack_status"), color = "GREEN",
                    url = "https://example.com", text = "{\$status} · {\$ms} ms", refresh = 60,
                    rules = listOf(PillRule("\$status", ">", "399", color = "RED"))),
                base.copy(name = getString(R.string.InuPillStackWeather), icon = PillIcon("res", "weather_cloudy"),
                    url = "https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}&current=temperature_2m,wind_speed_10m",
                    text = "{current.temperature_2m|round}° · {current.wind_speed_10m|round} km/h", refresh = 1800),
                base.copy(name = "TON", icon = PillIcon("res", "pillstack_wallet"), secrets = listOf("address"),
                    url = "https://toncenter.com/api/v2/getAddressBalance?address={secret.address}",
                    text = "{result|div:1e9|fixed:2} TON", refresh = 900),
            )
        }
    }
}
