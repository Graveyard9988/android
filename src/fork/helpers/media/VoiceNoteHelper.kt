package desu.inugram.helpers.media

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.DialogsActivity
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

// entiny: any audio or video track becomes a real voice note: decoded to pcm, downmixed, resampled to 48 khz and written through telegram's own opus encoder
object VoiceNoteHelper {
    private const val RATE = 48_000
    private const val FRAME_BYTES = 1920

    class Result(val file: File, val durationSec: Int, val waveform: ByteArray?)

    @JvmStatic
    fun sourcePath(message: MessageObject): String? {
        message.messageOwner?.attachPath?.takeIf { it.isNotEmpty() && File(it).exists() }?.let { return it }
        val f = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner)
        return f?.takeIf { it.exists() }?.absolutePath
    }

    // ---- encoding

    fun encode(source: String, startMs: Long, endMs: Long, speed: Float, effect: Int = VoiceEffects.NONE): Result? {
        val fx = VoiceEffects.create(effect)
        val controller = MediaController.getInstance()
        if (controller.isRecordingAudio) return null
        val out = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_voice_" + System.nanoTime() + ".ogg")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var started = false
        var written = 0L
        try {
            extractor.setDataSource(source)
            var track = -1
            for (i in 0 until extractor.trackCount) {
                if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i
                    break
                }
            }
            if (track < 0) return null
            extractor.selectTrack(track)
            if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = extractor.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            if (controller.inu_startRecord(out.absolutePath, RATE) == 0) return null
            started = true

            var inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val frame = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            var position = 0.0
            var previous = 0f
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val endUs = if (endMs > startMs) endMs * 1000 else Long.MAX_VALUE
            val startUs = startMs * 1000
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0 || extractor.sampleTime > endUs) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    inRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (outIndex >= 0) {
                    if (info.size > 0 && info.presentationTimeUs >= startUs && info.presentationTimeUs <= endUs) {
                        val pcm = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.LITTLE_ENDIAN)
                        pcm.position(info.offset)
                        pcm.limit(info.offset + info.size)
                        val shorts = pcm.asShortBuffer()
                        val frames = shorts.remaining() / channels.coerceAtLeast(1)
                        val step = inRate.toDouble() * speed / RATE
                        // entiny: linear resampling over the downmixed signal; position carries the fraction across decoder buffers
                        while (position < frames) {
                            val i = position.toInt()
                            val frac = (position - i).toFloat()
                            var sum = 0f
                            for (c in 0 until channels) sum += shorts.get(i * channels + c)
                            val current = sum / channels
                            val sample = if (i == 0) previous + (current - previous) * frac else {
                                var prevSum = 0f
                                for (c in 0 until channels) prevSum += shorts.get((i - 1) * channels + c)
                                val p = prevSum / channels
                                p + (current - p) * frac
                            }
                            val shaped = fx?.process(sample) ?: sample
                            frame.putShort(shaped.toInt().coerceIn(-32768, 32767).toShort())
                            if (!frame.hasRemaining()) {
                                frame.flip()
                                if (controller.inu_writeFrame(frame, FRAME_BYTES) != 0) written += FRAME_BYTES / 2
                                frame.clear()
                            }
                            position += step
                        }
                        position -= frames
                        if (frames > 0) {
                            var lastSum = 0f
                            for (c in 0 until channels) lastSum += shorts.get((frames - 1) * channels + c)
                            previous = lastSum / channels
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            if (frame.position() > 0) {
                val len = frame.position()
                frame.flip()
                if (controller.inu_writeFrame(frame, len) != 0) written += len / 2
            }
        } catch (e: Throwable) {
            FileLog.e(e)
            return null
        } finally {
            if (started) runCatching { controller.inu_stopRecord() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
        if (!out.exists() || out.length() == 0L || written == 0L) return null
        val duration = (written / RATE).toInt().coerceAtLeast(1)
        return Result(out, duration, runCatching { MediaController.getWaveform(out.absolutePath) }.getOrNull())
    }

    // ---- sending and sharing

    fun send(account: Int, dialogId: Long, result: Result, replyTo: MessageObject?, once: Boolean = false) {
        val document = TLRPC.TL_document()
        document.file_reference = ByteArray(0)
        document.dc_id = Int.MIN_VALUE
        document.id = SharedConfig.getLastLocalId().toLong()
        document.user_id = UserConfig.getInstance(account).getClientUserId()
        document.mime_type = "audio/ogg"
        document.date = ConnectionsManager.getInstance(account).currentTime
        document.size = result.file.length()
        SharedConfig.saveConfig()
        val attribute = TLRPC.TL_documentAttributeAudio()
        attribute.voice = true
        attribute.duration = result.durationSec.toDouble()
        attribute.waveform = result.waveform
        if (attribute.waveform != null) attribute.flags = attribute.flags or 4
        document.attributes.add(attribute)
        val params = SendMessagesHelper.SendMessageParams.of(
            document, null, result.file.absolutePath, dialogId, replyTo, null, null, null, null, null,
            true, 0, 0, if (once) 0x7FFFFFFF else 0, null, null, false,
        )
        SendMessagesHelper.getInstance(account).sendMessage(params)
    }

    fun share(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/ogg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.InuVoiceShare)))
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    fun pickChats(fragment: BaseFragment, result: Result, once: Boolean = false) {
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
            putBoolean("canSelectTopics", false)
        }
        val picker = DialogsActivity(args)
        picker.setDelegate { activity, dids, _, _, _, _, _, _ ->
            for (key in dids) send(fragment.currentAccount, key.dialogId, result, null, once = once && canSendOnce(fragment.currentAccount, key.dialogId))
            activity.finishFragment()
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuVoiceSent)).show()
            true
        }
        fragment.presentFragment(picker)
    }

    // ---- ui

    // entiny: view once exists only for private chats with people: not saved messages, bots or secret chats (whose ids are positive too)
    @JvmStatic
    fun canSendOnce(account: Int, dialogId: Long): Boolean {
        if (dialogId <= 0 || org.telegram.messenger.DialogObject.isEncryptedDialog(dialogId)) return false
        if (dialogId == UserConfig.getInstance(account).clientUserId) return false
        return org.telegram.messenger.MessagesController.getInstance(account).getUser(dialogId)?.bot != true
    }

    // entiny: start, end and speed first, then where the voice note goes
    @JvmStatic
    fun prompt(fragment: BaseFragment, source: String, dialogId: Long, replyTo: MessageObject?) {
        val context = fragment.parentActivity ?: return
        val pad = AndroidUtilities.dp(22f)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, AndroidUtilities.dp(8f), pad, 0)
        }
        fun field(hint: Int): EditText = EditText(context).apply {
            this.hint = LocaleController.getString(hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            isSingleLine = true
        }
        val start = field(R.string.InuVoiceStart)
        val end = field(R.string.InuVoiceEnd)
        column.addView(start)
        column.addView(end)
        column.addView(TextView(context).apply {
            text = LocaleController.getString(R.string.InuVoiceSpeed)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray2))
            setPadding(0, AndroidUtilities.dp(10f), 0, 0)
        })
        val speeds = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        val group = RadioGroup(context).apply { orientation = RadioGroup.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        speeds.forEachIndexed { i, sp ->
            group.addView(RadioButton(context).apply {
                id = 7100 + i
                text = (if (sp == 1f) "1" else sp.toString()) + "×"
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                isChecked = sp == 1f
            })
        }
        column.addView(group)
        var effect = VoiceEffects.NONE
        val effectRow = TextView(context).apply {
            text = LocaleController.formatString(R.string.InuVoiceFx, VoiceEffects.name(effect))
            setTextColor(Theme.getColor(Theme.key_dialogTextBlue2))
            textSize = 15f
            setPadding(0, AndroidUtilities.dp(12f), 0, AndroidUtilities.dp(6f))
        }
        effectRow.setOnClickListener {
            AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.InuVoiceFxTitle))
                .setItems(VoiceEffects.NAMES.map { LocaleController.getString(it) as CharSequence }.toTypedArray()) { _, which ->
                    effect = which
                    effectRow.text = LocaleController.formatString(R.string.InuVoiceFx, VoiceEffects.name(effect))
                }
                .show()
        }
        column.addView(effectRow)
        // entiny: normal or view once is picked once for every destination; chats that cannot take view once (groups, bots, secret chats, saved messages) get a normal voice note
        column.addView(TextView(context).apply {
            text = LocaleController.getString(R.string.InuVoiceKind)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray2))
            setPadding(0, AndroidUtilities.dp(6f), 0, 0)
        })
        val kind = RadioGroup(context).apply { orientation = RadioGroup.HORIZONTAL }
        kind.addView(RadioButton(context).apply {
            id = 7200
            text = LocaleController.getString(R.string.InuVoiceKindNormal)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            isChecked = true
        })
        kind.addView(RadioButton(context).apply {
            id = 7201
            text = LocaleController.getString(R.string.InuVoiceKindOnce)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        })
        column.addView(kind)
        val actions = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuVoiceSendHere),
            LocaleController.getString(R.string.InuVoiceSendTo),
            LocaleController.getString(R.string.InuVoiceShare),
        )
        val codes = listOf(0, 1, 2)
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuVoiceConvert))
            .setView(column)
            .setItems(actions) { _, which ->
                val startMs = ((start.text.toString().toFloatOrNull() ?: 0f) * 1000).toLong()
                val endMs = ((end.text.toString().toFloatOrNull() ?: 0f) * 1000).toLong()
                val speed = speeds.getOrElse(group.checkedRadioButtonId - 7100) { 1f }
                val once = kind.checkedRadioButtonId == 7201
                run(fragment, source, startMs, endMs, speed, effect) { result ->
                    when (codes[which]) {
                        0 -> {
                            val asOnce = once && canSendOnce(fragment.currentAccount, dialogId)
                            send(fragment.currentAccount, dialogId, result, replyTo, once = asOnce)
                            if (once && !asOnce) BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuVoiceOnceNotHere)).show()
                        }
                        1 -> pickChats(fragment, result, once)
                        else -> share(context, result.file)
                    }
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    fun run(fragment: BaseFragment, source: String, startMs: Long, endMs: Long, speed: Float, effect: Int = VoiceEffects.NONE, done: (Result) -> Unit) {
        val context = fragment.parentActivity ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(false)
        progress.show()
        Thread {
            val result = encode(source, startMs, endMs, speed, effect)
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (result == null) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuVoiceFailed)).show()
                } else {
                    done(result)
                }
            }
        }.start()
    }
}
