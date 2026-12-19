package desu.inugram.helpers.pillstack.custom

import desu.inugram.core.pillstack.PillTemplate
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

internal data class PillIcon(val type: String, val value: String) {
    fun json() = JSONObject().put("type", type).put("value", value)

    companion object {
        val default = PillIcon("res", "msg_filled_datausage")

        fun parse(obj: JSONObject?): PillIcon? {
            obj ?: return null
            val value = obj.optString("value")
            val type = obj.optString("type")
            val valid = when (type) {
                "emoji" -> value.isNotBlank() && value.length <= 32
                "custom_emoji" -> (value.toLongOrNull() ?: 0L) != 0L
                "res" -> value.matches(Regex("[a-z0-9_]{1,128}"))
                else -> false
            }
            return if (valid) PillIcon(type, value) else null
        }
    }
}

internal data class PillRule(
    val path: String,
    val op: String,
    val value: String,
    val color: String = "",
    val icon: PillIcon? = null,
    val text: String = "",
) {
    fun json(): JSONObject {
        val changes = JSONObject()
        if (color.isNotBlank()) changes.put("color", color)
        if (text.isNotBlank()) changes.put("text", text)
        if (icon != null) changes.put("icon", icon.json())
        return JSONObject().put("if", JSONArray(listOf(path, op, value))).put("then", changes)
    }

    companion object {
        val operators = listOf("<", ">", "=", "!=", "empty")

        fun parse(obj: JSONObject): PillRule {
            val condition = obj.getJSONArray("if")
            val path = condition.getString(0)
            val op = condition.getString(1)
            val changes = obj.getJSONObject("then")
            require(path.isNotBlank() && path.length <= 256 && op in operators)
            return PillRule(path, op, condition.optString(2).take(128), changes.optString("color").take(32),
                PillIcon.parse(changes.optJSONObject("icon")), changes.optString("text").take(256))
        }
    }
}

internal data class PillAction(val kind: String, val target: String = "", val owner: Long = 0L) {
    fun json() = JSONObject().put("kind", kind).put("target", target).put("owner", owner)

    companion object {
        fun parse(obj: JSONObject) = PillAction(obj.getString("kind"), obj.optString("target"), obj.optLong("owner"))
    }
}

internal data class PillFace(val text: String, val icon: PillIcon, val color: String)

internal data class PillSpec(
    val id: Int = 0,
    val name: String = "",
    val icon: PillIcon = PillIcon.default,
    val color: String = "NEUTRAL",
    val source: String = "local",
    val owner: Long = 0L,
    val target: Long = 0L,
    val url: String = "",
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val refresh: Int = 300,
    val secrets: List<String> = emptyList(),
    val text: String = "",
    val rules: List<PillRule> = emptyList(),
    val tap: PillAction = PillAction("details"),
    val hold: PillAction = PillAction("menu"),
) {
    val http get() = source == "http"
    val portable get() = (http || source == "local") && tap.kind in publicActions && hold.kind == "menu"

    fun face(template: PillTemplate): PillFace {
        val rule = rules.firstOrNull { template.matches(it.path, it.op, it.value) }
        val rendered = template.render(rule?.text?.ifBlank { null } ?: text).replace('\n', ' ').trim()
        return PillFace(rendered.ifBlank { "—" }.take(256), rule?.icon ?: icon, rule?.color?.ifBlank { null } ?: color)
    }

    private fun requestText() = listOf(url, headers.values.joinToString("\n"), if (method == "POST") body else "").joinToString("\n")

    fun variables(): Set<String> = variable.findAll(requestText()).map { it.groupValues[1] }.toSet()

    fun needsLocation() = variables().any { it == "lat" || it == "lon" }

    fun secretNames(): List<String> =
        (secrets + variables().filter { it.startsWith("secret.") }.map { it.removePrefix("secret.") }).distinct()

    fun validRequest(): Boolean {
        if (!http) return true
        if (url.length > 2048 || method !in listOf("GET", "POST") || body.length > 4096 || headers.size > 20) return false
        if (secretNames().size > 10 || secretNames().any { !secretName.matches(it) }) return false
        if (headers.any { (key, value) -> !validHeaderName(key) || value.length > 1024 || value.any { it == '\r' || it == '\n' } }) return false
        val normalized = variable.replace(url, "x")
        return validUrl(normalized) && !url.substringAfter("://").substringBefore('/').substringBefore('?').contains('{')
    }

    fun valid() = name.isNotBlank() && name.length <= 32 && text.isNotBlank() && text.length <= 256 &&
        tap.target.length <= 2048 && hold.target.length <= 2048 &&
        rules.size <= 10 && validRequest() && (tap.kind != "link" || validLink(linkTokens.replace(tap.target, "x"))) &&
        (hold.kind != "link" || validLink(linkTokens.replace(hold.target, "x")))

    fun json(privateData: Boolean): JSONObject {
        val obj = JSONObject().put("v", 1).put("name", name).put("icon", icon.json()).put("color", color).put("text", text)
        if (http) {
            val request = JSONObject().put("method", method).put("url", url)
            if (headers.isNotEmpty()) request.put("headers", JSONObject(headers))
            if (method == "POST") request.put("body", body)
            obj.put("request", request).put("refresh", refresh)
            if (secretNames().isNotEmpty()) obj.put("secrets", JSONArray(secretNames()))
        }
        if (rules.isNotEmpty()) obj.put("rules", JSONArray(rules.map { it.json() }))
        if (tap.kind == "link") obj.put("tap", JSONObject().put("open", tap.target)) else obj.put("tap", tap.kind)
        if (privateData) {
            obj.put("id", id).put("source", source).put("owner", owner).put("target", target)
                .put("primary", tap.json()).put("hold", hold.json())
        } else require(portable)
        return obj
    }

    companion object {
        const val MAX_BYTES = 64 * 1024
        val intervals = listOf(0, 60, 300, 900, 1800, 3600, 21600, 86400)
        val variable = Regex("""\{(lang|currency|lat|lon|secret\.[A-Za-z_][A-Za-z0-9_]*)\}""")
        private val linkTokens = Regex("""\{[^{}]+\}""")
        private val secretName = Regex("[A-Za-z_][A-Za-z0-9_]{0,31}")
        private val headerName = Regex("[a-zA-Z0-9!#\$%&'*+.^_`|~-]{1,64}")
        private val blockedHeaders = setOf("host", "content-length", "transfer-encoding", "connection", "upgrade")
        private val publicActions = setOf("copy", "refresh", "link", "details", "none")

        fun validHeaderName(name: String) = headerName.matches(name) && name.lowercase(Locale.ROOT) !in blockedHeaders

        fun validUrl(url: String) = validLink(url, allowTelegram = false)

        fun validLink(url: String, allowTelegram: Boolean = true): Boolean = runCatching {
            val uri = URI(url)
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true) || allowTelegram && uri.scheme.equals("tg", true)) &&
                !uri.host.isNullOrEmpty() && uri.rawUserInfo == null && url.length <= 2048
        }.getOrDefault(false)

        fun parse(obj: JSONObject, privateData: Boolean = false): PillSpec {
            require(obj.optInt("v", 1) == 1)
            val request = if (obj.has("request")) obj.getJSONObject("request") else null
            val headers = request?.optJSONObject("headers")
            val names = obj.optJSONArray("secrets") ?: JSONArray()
            val rules = obj.optJSONArray("rules") ?: JSONArray()
            require(names.length() <= 10 && rules.length() <= 10 && (headers?.length() ?: 0) <= 20)
            val tap = when {
                privateData -> PillAction.parse(obj.getJSONObject("primary"))
                obj.optJSONObject("tap") != null -> PillAction("link", obj.getJSONObject("tap").getString("open"))
                else -> PillAction(obj.optString("tap", "refresh").takeIf { it in publicActions } ?: "none")
            }
            return PillSpec(
                id = if (privateData) obj.getInt("id") else 0,
                name = obj.getString("name").trim().take(32),
                icon = PillIcon.parse(obj.optJSONObject("icon")) ?: PillIcon.default,
                color = obj.optString("color", "NEUTRAL").take(32),
                source = if (privateData) obj.getString("source") else if (request != null) "http" else "local",
                owner = if (privateData) obj.optLong("owner") else 0L,
                target = if (privateData) obj.optLong("target") else 0L,
                url = request?.getString("url")?.trim().orEmpty(),
                method = request?.optString("method", "GET")?.uppercase(Locale.ROOT) ?: "GET",
                headers = headers?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } }.orEmpty(),
                body = request?.optString("body").orEmpty(),
                refresh = obj.optInt("refresh", 300).takeIf { it in intervals } ?: 300,
                secrets = List(names.length()) { names.getString(it) },
                text = obj.getString("text"),
                rules = List(rules.length()) { PillRule.parse(rules.getJSONObject(it)) },
                tap = tap,
                hold = if (privateData) PillAction.parse(obj.getJSONObject("hold")) else PillAction("menu"),
            ).also { require(it.valid()) }
        }
    }
}
