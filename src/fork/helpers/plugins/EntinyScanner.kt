package desu.inugram.helpers.plugins

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import ua.lezneve.pluginguard.PluginGuard

object EntinyScanner {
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

    fun details(result: PluginGuard.Result): String = buildString {
        val report = result.reportJson()?.let(::JSONObject) ?: return@buildString
        val findings = report.getJSONArray("findings")
        val limits = report.getJSONArray("limits")
        for (i in 0 until limits.length()) {
            appendLine(limits.getString(i))
        }
        val ordered = (0 until findings.length()).map { findings.getJSONObject(it) }.sortedBy {
            when (it.optString("severity")) {
                "critical" -> 0
                "danger" -> 1
                "caution" -> 2
                else -> 3
            }
        }
        for (finding in ordered) {
            val line = finding.getJSONObject("location").optInt("line")
            appendLine("${finding.optString("severity")} · ${finding.optString("rule")} · ${finding.optString("artifact")}:$line")
            appendLine(finding.optString("message"))
            appendLine()
        }
    }.trim()
}
