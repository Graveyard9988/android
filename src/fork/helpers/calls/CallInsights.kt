package desu.inugram.helpers.calls

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.telegram.tlgen.*

// entiny: what the server and the call engine know about the running call that the call screen never shows; the other side's own address, which the engine report can carry, is masked, and relay credentials are never printed
object CallInsights {
    private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val IPV6 = Regex("\\b(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{1,4}\\b")

    private fun date(sec: Int): String = if (sec <= 0) "—" else SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US).format(Date(sec * 1000L))
    private fun yes(b: Boolean) = LocaleController.getString(if (b) R.string.InuYes else R.string.InuNo)
    private fun label(res: Int) = LocaleController.getString(res)

    @JvmStatic
    fun mask(text: String): String = IPV6.replace(IPV4.replace(text, "•.•.•.•"), "•:•")

    private fun peerName(account: Int, peer: TLGen_Peer?): String {
        val id = MessageObject.getPeerId(peer)
        val controller = MessagesController.getInstance(account)
        return if (id > 0) controller.getUser(id)?.let { UserObject.getUserName(it) } ?: id.toString()
        else controller.getChat(-id)?.title ?: id.toString()
    }

    @JvmStatic
    fun showLive(context: Context?) {
        context ?: return
        val service = VoIPService.getSharedInstance()
        if (service == null) {
            Toast.makeText(context, label(R.string.InuCallInfoNone), Toast.LENGTH_SHORT).show()
            return
        }
        val text = try {
            if (service.groupCall != null) group(service) else oneToOne(service)
        } catch (e: Throwable) {
            FileLog.e(e)
            return
        }
        present(context, text)
    }

    private fun oneToOne(service: VoIPService): String {
        val sb = StringBuilder()
        val call = service.privateCall
        service.user?.let { sb.append(UserObject.getUserName(it)).append("  ").append(it.id).append("\n") }
        sb.append(label(R.string.InuCallInfoState)).append(": ").append(service.callState).append("\n")
        sb.append(label(R.string.InuCallInfoDuration)).append(": ").append(service.callDuration / 1000).append("s\n")
        if (call != null) {
            sb.append("\nid ").append(call.id).append("\n")
            sb.append(label(R.string.InuCallInfoCreated)).append(": ").append(date(call.date)).append("\n")
            val started = (call as? TLGen_PhoneCall_phoneCall)?.start_date ?: 0
            if (started > 0) sb.append(label(R.string.InuCallInfoStarted)).append(": ").append(date(started)).append("\n")
            if (call.receive_date > 0) sb.append(label(R.string.VoipRinging)).append(": ").append(date(call.receive_date)).append("\n")
            sb.append(label(R.string.InuCallInfoCaller)).append(": ").append(call.admin_id).append("\n")
            sb.append(label(R.string.InuCallInfoVideo)).append(": ").append(yes(call.video)).append("\n")
            sb.append("P2P: ").append(yes(call.p2p_allowed)).append("\n")
            if (call.key_fingerprint != 0L) sb.append("Key: ").append(String.format(Locale.US, "%016x", call.key_fingerprint)).append("\n")
            call.protocol?.let { p ->
                sb.append("Protocol: layer ").append(p.min_layer).append("–").append(p.max_layer)
                sb.append(", udp p2p ").append(yes(p.udp_p2p)).append(", reflector ").append(yes(p.udp_reflector)).append("\n")
                if (p.library_versions.isNotEmpty()) sb.append("Libraries: ").append(p.library_versions.joinToString(", ")).append("\n")
            }
            if (call.connections.isNotEmpty()) {
                sb.append("\nRelays\n")
                for (c in call.connections) {
                    val kind = when {
                        c.turn && c.stun -> "turn+stun"
                        c.turn -> "turn"
                        c.stun -> "stun"
                        c.tcp -> "tcp"
                        else -> "reflector"
                    }
                    sb.append("#").append(c.id).append("  ").append(kind).append("  ").append(c.ip ?: "").append(":").append(c.port)
                    if (!c.ipv6.isNullOrEmpty()) sb.append("  [").append(c.ipv6).append("]")
                    sb.append("\n")
                }
            }
        }
        service.debugString?.takeIf { it.isNotEmpty() }?.let { sb.append("\nEngine\n").append(mask(it)).append("\n") }
        return sb.toString()
    }

    private fun group(service: VoIPService): String {
        val sb = StringBuilder()
        val account = service.account
        val chatCall = service.groupCall
        val g = chatCall.call
        service.chat?.let { sb.append(it.title).append("  ").append(-it.id).append("\n") }
        if (g != null) {
            sb.append("id ").append(g.id).append("  v").append(g.version).append("\n")
            g.title?.takeIf { it.isNotEmpty() }?.let { sb.append(it).append("\n") }
            sb.append(label(R.string.InuCallInfoParticipants)).append(": ").append(g.participants_count).append("\n")
            if (g.stream_dc_id != 0) sb.append("DC").append(g.stream_dc_id).append("\n")
            sb.append(label(R.string.InuCallInfoLiveStream)).append(": ").append(yes(g.rtmp_stream)).append("\n")
            sb.append(label(R.string.InuCallInfoVideo)).append(": ").append(yes(g.can_start_video)).append("  ").append(g.unmuted_video_count).append("/").append(g.unmuted_video_limit).append("\n")
            if (g.record_start_date > 0) sb.append(label(R.string.InuCallInfoRecording)).append(": ").append(date(g.record_start_date)).append(if (g.record_video_active) " (video)" else "").append("\n")
            if (g.schedule_date > 0) sb.append(label(R.string.InuCallInfoScheduled)).append(": ").append(date(g.schedule_date)).append("\n")
            if (g.send_paid_messages_stars > 0) sb.append("⭐ ").append(g.send_paid_messages_stars).append("\n")
        }
        val list = ArrayList(chatCall.sortedParticipants)
        if (list.isNotEmpty()) {
            sb.append("\n").append(label(R.string.InuCallInfoParticipants)).append(" (").append(list.size).append(")\n")
            for (p in list) {
                sb.append("• ").append(peerName(account, p.peer)).append("  ").append(MessageObject.getPeerId(p.peer)).append(if (p.self) "  ★" else "").append("\n")
                sb.append("   ").append(label(R.string.InuCallInfoJoined)).append(" ").append(date(p.date))
                if (p.active_date > 0) sb.append("  ·  ").append(label(R.string.InuCallInfoActive)).append(" ").append(date(p.active_date))
                sb.append("\n   ssrc ").append(p.source.toLong() and 0xffffffffL)
                if (p.volume > 0) sb.append("  ·  ").append(label(R.string.InuCallInfoVolume)).append(" ").append(p.volume / 100).append("%")
                sb.append("\n   ")
                val flags = ArrayList<String>()
                if (p.muted) flags.add(label(if (p.can_self_unmute) R.string.InuCallInfoMuted else R.string.InuCallInfoMutedByAdmin))
                if (p.muted_by_you) flags.add(label(R.string.InuCallInfoMutedByYou))
                if (p.raise_hand_rating != 0L) flags.add(label(R.string.InuCallInfoHand))
                if (p.video != null) flags.add(label(R.string.InuCallInfoCamera))
                if (p.presentation != null) flags.add(label(R.string.InuCallInfoScreen))
                if (p.paid_stars_total > 0) flags.add("⭐ " + p.paid_stars_total)
                sb.append(flags.joinToString("  ·  ").ifEmpty { "—" }).append("\n")
                p.about?.takeIf { it.isNotEmpty() }?.let { sb.append("   ").append(it).append("\n") }
            }
        }
        service.debugString?.takeIf { it.isNotEmpty() }?.let { sb.append("\nEngine\n").append(mask(it)).append("\n") }
        return sb.toString()
    }

    private fun present(context: Context, text: String) {
        val view = TextView(context).apply {
            setText(text)
            setTextIsSelectable(true)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            typeface = Typeface.MONOSPACE
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(6f), AndroidUtilities.dp(20f), AndroidUtilities.dp(6f))
        }
        val scroll = ScrollView(context).apply { addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(context)
            .setTitle(label(R.string.InuCallInfo))
            .setView(scroll)
            .setPositiveButton(label(R.string.OK), null)
            .setNeutralButton(label(R.string.Copy)) { _, _ -> AndroidUtilities.addToClipboard(text) }
            .show()
    }
}
