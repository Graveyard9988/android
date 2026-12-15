package desu.inugram.helpers.chat

import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.chat.MessageDetailsHelper.DetailItem
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_keyboard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// entiny: fields telegram sends with a message but never draws, as extra rows of the details menu: link targets behind text, bot button payloads, other video qualities, sender data center, restriction and fact-check notes, view-once state, file metadata, location records
object MessageInsights {
    private fun s(res: Int) = LocaleController.getString(res)
    private fun stamp(sec: Int): String = SimpleDateFormat("yyyy-MM-dd  HH:mm", Locale.US).format(Date(sec * 1000L))

    private class Builder(val out: MutableList<DetailItem>) {
        fun add(title: CharSequence, value: Any?, icon: Int = R.drawable.msg_info, full: String? = null) {
            val text = value?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return
            out.add(DetailItem(title, text.lineSequence().first(), icon, realValue = full ?: text))
        }
    }

    @JvmStatic
    fun items(account: Int, message: MessageObject): List<DetailItem> {
        val owner = message.messageOwner ?: return emptyList()
        val out = ArrayList<DetailItem>()
        val b = Builder(out)
        try {
            hidden(account, message, owner, b)
            viewOnce(message, owner, b)
            location(owner, b)
            fileMeta(account, message, owner, b)
        } catch (e: Throwable) {
            org.telegram.messenger.FileLog.e(e)
        }
        return out
    }

    private fun peerLabel(account: Int, id: Long): String? {
        if (id == 0L) return null
        val controller = MessagesController.getInstance(account)
        return if (id > 0) controller.getUser(id)?.let { UserObject.getUserName(it) } ?: id.toString()
        else controller.getChat(-id)?.title ?: id.toString()
    }

    private fun hidden(account: Int, message: MessageObject, owner: TLRPC.Message, b: Builder) {
        val text = owner.message.orEmpty()
        var customEmoji = 0
        owner.entities?.forEach { e ->
            val label = runCatching { text.substring(e.offset.coerceAtLeast(0), (e.offset + e.length).coerceAtMost(text.length)) }.getOrDefault("")
            when (e) {
                is TLRPC.TL_messageEntityTextUrl -> b.add(label.ifEmpty { "URL" }, e.url, R.drawable.msg_link)
                is TLRPC.TL_messageEntityMentionName -> b.add(label.ifEmpty { "@" }, peerLabel(account, e.user_id), R.drawable.msg_info, e.user_id.toString())
                is TLRPC.TL_messageEntityCustomEmoji -> customEmoji++
                else -> {}
            }
        }
        if (customEmoji > 0) b.add(s(R.string.InuMsgDetailCustomEmoji), customEmoji)

        val markup = owner.reply_markup
        if (markup is TLRPC.TL_replyInlineMarkup) {
            for (row in markup.rows) for (button in row.buttons) {
                val value = when (val type = button.type) {
                    is TL_keyboard.TL_inlineButtonTypeCallback -> "callback: " + payload(type.data)
                    is TL_keyboard.TL_inlineButtonTypeSwitchInline -> "@ " + (type.query ?: "")
                    is TL_keyboard.TL_inlineButtonTypeCopy -> "copy: " + (type.copy_text ?: "")
                    else -> button.url
                }
                b.add(button.text.orEmpty().ifEmpty { "•" }, value, R.drawable.msg_bots)
            }
        }

        owner.media?.alt_documents?.takeIf { it.isNotEmpty() }?.let { alts ->
            b.add(s(R.string.InuInsQualities), alts.joinToString("\n") { d ->
                val v = d.attributes?.firstOrNull { it is TLRPC.TL_documentAttributeVideo } as? TLRPC.TL_documentAttributeVideo
                (v?.let { "${it.w}×${it.h}" } ?: "?") + "  " + AndroidUtilities.formatFileSize(d.size)
            }, R.drawable.msg_view_file)
        }

        val sender = message.fromChatId
        if (sender > 0) {
            MessagesController.getInstance(account).getUser(sender)?.photo?.dc_id?.takeIf { it > 0 }?.let { b.add(s(R.string.InuInsSenderDc), "DC$it", R.drawable.msg_satellite) }
        }
        owner.restriction_reason?.forEach { r -> b.add(s(R.string.InuInsRestriction), "${r.platform}: ${r.reason}", R.drawable.msg_secret, "${r.platform}: ${r.reason}\n${r.text}") }
        owner.factcheck?.let { f ->
            val body = f.text?.text.orEmpty()
            b.add(s(R.string.InuInsFactCheck), listOfNotNull(f.country, body.ifEmpty { null }).joinToString("  "), R.drawable.msg_info, body)
        }
        if (owner.via_business_bot_id != 0L) b.add(s(R.string.InuInsBusinessBot), peerLabel(account, owner.via_business_bot_id), R.drawable.msg_bots)
        owner.saved_peer_id?.let { b.add(s(R.string.InuInsSavedPeer), peerLabel(account, MessageObject.getPeerId(it)), R.drawable.msg_forward) }
        if (owner.from_boosts_applied > 0) b.add(s(R.string.InuInsBoosts), owner.from_boosts_applied)
        if (owner.invert_media) b.add(s(R.string.InuInsInvertMedia), s(R.string.InuYes))
        if (owner.video_processing_pending) b.add(s(R.string.InuInsProcessing), s(R.string.InuYes))
    }

    private fun payload(data: ByteArray?): String {
        if (data == null || data.isEmpty()) return "—"
        val text = String(data, Charsets.UTF_8)
        val printable = text.all { it == '\n' || it == '\t' || !Character.isISOControl(it) } && !text.contains('�')
        return if (printable) text else data.joinToString("") { String.format(Locale.US, "%02x", it) } + " (hex)"
    }

    private fun duration(sec: Int): String = when {
        sec >= 86400 -> (sec / 86400).toString() + "d"
        sec >= 3600 -> (sec / 3600).toString() + "h"
        sec >= 60 -> (sec / 60).toString() + "m"
        else -> sec.toString() + "s"
    }

    private fun viewOnce(message: MessageObject, owner: TLRPC.Message, b: Builder) {
        val ttl = owner.media?.ttl_seconds ?: 0
        val once = ttl == 0x7FFFFFFF || message.isVoiceOnce || message.isRoundOnce
        val timed = ttl in 1 until 0x7FFFFFFF
        if (!once && !timed) return
        b.add(s(R.string.InuInsViewMode), if (once) s(R.string.InuInsViewOnce) else s(R.string.InuInsTimedView) + " " + duration(ttl), R.drawable.msg_autodelete)
        if (owner.destroyTime > 0) b.add(s(R.string.InuMsgDetailDeleteDate), stamp(owner.destroyTime), R.drawable.msg_delete)
        b.add(s(R.string.InuInsOpened), s(if (!message.isContentUnread) R.string.InuYes else R.string.InuNo), R.drawable.msg_seen)
        b.add(s(R.string.InuInsKept), s(if (DeletedMessagesHelper.isKept(message)) R.string.InuYes else R.string.InuNo), R.drawable.msg_delete)
    }

    private fun location(owner: TLRPC.Message, b: Builder) {
        val m = owner.media ?: return
        val isVenue = m is TLRPC.TL_messageMediaVenue
        val isLive = m is TLRPC.TL_messageMediaGeoLive
        if (m !is TLRPC.TL_messageMediaGeo && !isVenue && !isLive) return
        (m.geo as? TLRPC.TL_geoPoint)?.let { g ->
            val coords = String.format(Locale.US, "%.6f, %.6f", g.lat, g._long)
            b.add(s(R.string.AttachLocation), coords, R.drawable.msg_location, String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", g.lat, g._long))
            if (g.accuracy_radius > 0) b.add(s(R.string.InuInsAccuracy), "±${g.accuracy_radius} m", R.drawable.msg_location)
        }
        if (isVenue) {
            b.add(m.title.orEmpty().ifEmpty { "—" }, m.address, R.drawable.msg_location)
            b.add("Venue id", listOf(m.provider, m.venue_id, m.venue_type).filter { !it.isNullOrEmpty() }.joinToString("  "), R.drawable.msg_location)
        }
        if (isLive) {
            if (m.heading > 0) b.add(s(R.string.InuInsHeading), "${m.heading}°", R.drawable.msg_location)
            if (m.period > 0) b.add(s(R.string.InuInsLivePeriod), duration(m.period), R.drawable.msg_location)
            if (m.proximity_notification_radius > 0) b.add(s(R.string.InuInsProximity), "${m.proximity_notification_radius} m", R.drawable.msg_location)
            val last = if (owner.edit_date > 0) owner.edit_date else owner.date
            val now = (System.currentTimeMillis() / 1000L).toInt()
            val active = now < owner.date + m.period
            b.add(s(R.string.InuInsLiveStatus), s(if (active) R.string.InuInsLiveActive else R.string.InuInsLiveExpired) + "  " + stamp(last), R.drawable.msg_location)
        }
    }

    private fun fileMeta(account: Int, message: MessageObject, owner: TLRPC.Message, b: Builder) {
        val media = owner.media ?: return
        val doc = media.document
        if (doc == null && media.photo == null) return
        val file = runCatching { FileLoader.getInstance(account).getPathToMessage(owner) }.getOrNull()?.takeIf { it.exists() }
            ?: owner.attachPath?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.exists() }
        if (file == null) {
            b.add(s(R.string.InuInsFileMeta), s(R.string.InuInsDownloadForMeta), R.drawable.msg_info)
            return
        }
        val rows = MediaInsights.rows(file, doc?.mime_type)
        for ((label, value) in rows) b.add(label, value, R.drawable.msg_info)
        if (rows.isEmpty() && doc == null) b.add(s(R.string.InuInsFileMeta), s(R.string.InuInsCompressedNoMeta), R.drawable.msg_info)
    }
}
