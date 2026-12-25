package desu.inugram.helpers.plugins

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import ua.lezneve.pluginguard.PluginGuard

object EntinyScanner {
    private val webAddress = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    fun readSource(file: File): String =
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(read(file))).toString()

    fun read(file: File): ByteArray = file.inputStream().use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(count <= PluginGuard.MAX_INPUT - output.size())
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    data class FindingGroup(val rule: String, val category: String, val severity: Int, val count: Int, val evidence: List<String>)

    fun findings(result: PluginGuard.Result?, source: String): List<FindingGroup> {
        val report = result?.reportJson()?.let(::JSONObject) ?: return emptyList()
        val findings = report.getJSONArray("findings")
        val hits = (0 until findings.length()).map(findings::getJSONObject)
        val wantedLines = hits.filter { it.optString("artifact") == "root" }
            .map { it.getJSONObject("location").optInt("line") }.filter { it > 0 }.toSet()
        val lines = codeLines(source, wantedLines)
        return hits
            .groupBy { it.getString("rule") }
            .map { (rule, group) ->
                val strongest = group.maxBy { severity(it.optString("severity")) }
                val evidence = group.sortedBy { it.optString("artifact") != "root" }.mapNotNull { hit ->
                    val line = hit.getJSONObject("location").optInt("line")
                    val code = if (hit.optString("artifact") == "root") lines[line] else null
                    val symbol = hit.optString("symbol").take(160)
                    when {
                        isDestination(rule) && symbol.isNotBlank() && !code.isNullOrEmpty() ->
                            "${destination(symbol, code)}\n$line  $code"
                        isDestination(rule) && symbol.isNotBlank() -> symbol
                        !code.isNullOrEmpty() -> "$line  $code"
                        line > 0 && hit.optString("artifact") != "root" -> "${hit.optString("artifact").substringAfterLast('/').take(90)}:$line  ${hit.optString("symbol").take(160)}"
                        else -> hit.optString("symbol").take(160).ifBlank { null }
                    }
                }.distinct()
                FindingGroup(rule, strongest.optString("category"), severity(strongest.optString("severity")), group.size, evidence)
            }.sortedByDescending { it.severity }
    }

    fun unresolved(report: JSONObject, source: String): List<String> {
        val spots = report.optJSONObject("coverage")?.optJSONArray("unresolved") ?: return emptyList()
        val wanted = (0 until spots.length()).map { spots.getJSONObject(it).optInt("line") }.filter { it > 0 }.toSortedSet()
        val lines = codeLines(source, wanted)
        return wanted.mapNotNull { line -> lines[line]?.ifBlank { null }?.let { "$line  $it" } }
    }

    private fun codeLines(source: String, wanted: Set<Int>): Map<Int, String> {
        val lines = HashMap<Int, String>()
        source.lineSequence().take(wanted.maxOrNull() ?: 0).forEachIndexed { index, code ->
            if (index + 1 in wanted) lines[index + 1] = code.trim().take(280)
        }
        return lines
    }

    fun isDestination(rule: String): Boolean =
        rule.endsWith("network-host") || rule.endsWith("network-raw-ip")

    private fun destination(host: String, code: String): String {
        for (match in webAddress.findAll(code)) {
            val uri = Uri.parse(match.value.trimEnd(')', ']', '}', ',', ';'))
            if (!host.equals(uri.host, ignoreCase = true)) continue
            val port = if (uri.port == -1) "" else ":${uri.port}"
            return "${uri.scheme}://$host$port${uri.encodedPath.orEmpty()}"
        }
        return host
    }

    private fun severity(value: String): Int = when (value) {
        "critical" -> 3
        "danger" -> 2
        "caution" -> 1
        else -> 0
    }
}
