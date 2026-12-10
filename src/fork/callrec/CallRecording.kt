package desu.inugram.callrec

import android.app.Activity
import android.os.SystemClock
import android.widget.Toast
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.messenger.voip.Instance
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.ActionBar.DarkAlertDialog

object CallRecording {
    fun interface Listener {
        fun onCallRecordingChanged()
    }

    private val listeners = ArrayList<Listener>()

    @JvmStatic
    @Volatile
    var startedAt = 0L
        private set

    private var recorder: CallAudioRecorder? = null
    private var videoRecorder: CallVideoRecorder? = null
    private var videoPartial: java.io.File? = null

    // entiny: the small picture is dragged without any event, so its corner is polled while video records
    private val layoutPoll = object : Runnable {
        override fun run() {
            val video = videoRecorder ?: return
            video.setLayout(currentLayout())
            AndroidUtilities.runOnUIThread(this, 250)
        }
    }

    private class Target(val peerId: Long, val name: String, val notify: Boolean)

    private var callId = 0L
    private var account = 0
    private var peerId = 0L
    private var peerName = ""
    private var noticeAllowed = true
    private var didStartOnce = false
    private var noticeSentForCall = 0L
    private var asking = false
    private var stopping = false
    private var pausedSince = 0L
    private var pausedTotalMs = 0L

    @JvmStatic
    fun isRecording(): Boolean = startedAt != 0L

    @JvmStatic
    fun isPaused(): Boolean = pausedSince != 0L

    @JvmStatic
    fun elapsedMs(): Long {
        if (startedAt == 0L) return 0L
        val now = SystemClock.elapsedRealtime()
        return now - startedAt - pausedTotalMs - if (pausedSince != 0L) now - pausedSince else 0L
    }

    @JvmStatic
    fun togglePause() {
        val rec = recorder ?: return
        if (stopping) return
        val now = SystemClock.elapsedRealtime()
        if (pausedSince == 0L) {
            pausedSince = now
            rec.pause()
            videoRecorder?.paused = true
        } else {
            pausedTotalMs += now - pausedSince
            pausedSince = 0L
            rec.resume()
            videoRecorder?.paused = false
        }
        notifyChanged()
    }

    @JvmStatic
    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    @JvmStatic
    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun notifyChanged() {
        for (l in ArrayList(listeners)) l.onCallRecordingChanged()
    }

    private fun targetOf(service: VoIPService): Target? {
        val chat = service.chat
        if (chat != null) {
            if (service.groupCall == null) return null
            return Target(-chat.id, chat.title.orEmpty(), !ChatObject.isChannelAndNotMegaGroup(chat))
        }
        val user = service.user ?: return null
        return Target(user.id, UserObject.getUserName(user), true)
    }

    private fun callKeyOf(service: VoIPService): Long = if (service.chat != null) service.groupCallID else service.callID

    @JvmStatic
    fun isAvailable(service: VoIPService?): Boolean {
        if (isRecording()) return true
        if (service == null || !InuConfig.CALL_REC_ENABLED.value) return false
        if (targetOf(service) == null) return false
        return isStateAllowed(service.callState, service.isOutgoing)
    }

    private fun isStateAllowed(state: Int, outgoing: Boolean): Boolean = when (state) {
        VoIPService.STATE_WAITING, VoIPService.STATE_REQUESTING, VoIPService.STATE_RINGING -> outgoing
        VoIPService.STATE_EXCHANGING_KEYS, VoIPService.STATE_WAIT_INIT, VoIPService.STATE_WAIT_INIT_ACK,
        VoIPService.STATE_ESTABLISHED, VoIPService.STATE_RECONNECTING -> true
        else -> false
    }

    private fun isTerminal(state: Int): Boolean = when (state) {
        VoIPService.STATE_ENDED, VoIPService.STATE_FAILED, VoIPService.STATE_HANGING_UP, VoIPService.STATE_BUSY -> true
        else -> false
    }

    @JvmStatic
    fun onCallState(service: VoIPService, state: Int) {
        if (!isRecording() && !InuConfig.CALL_REC_ENABLED.value) return
        AndroidUtilities.runOnUIThread {
            val live = VoIPService.getSharedInstance()
            if (live !== service) return@runOnUIThread
            val id = callKeyOf(service)
            if (id != callId) {
                callId = id
                didStartOnce = false
                asking = false
            }
            if (isTerminal(state)) {
                if (isRecording()) stop()
            } else {
                autoStartIfNeeded(service, state)
            }
            notifyChanged()
        }
    }

    @JvmStatic
    fun onServiceDestroyed() {
        if (!isRecording()) return
        AndroidUtilities.runOnUIThread {
            if (isRecording()) stop()
            notifyChanged()
        }
    }

    private fun autoScopeAllows(service: VoIPService, target: Target): Boolean = when (InuConfig.CALL_REC_AUTO_SCOPE.value) {
        "group" -> service.chat != null
        "all" -> true
        "chats" -> CallRecordingChats.contains(service.account, target.peerId)
        else -> service.chat == null
    }

    private fun autoStartIfNeeded(service: VoIPService, state: Int) {
        if (!InuConfig.CALL_REC_ENABLED.value || !InuConfig.CALL_REC_AUTO.value) return
        if (didStartOnce || isRecording()) return
        val target = targetOf(service) ?: return
        if (!autoScopeAllows(service, target)) return

        if (!InuConfig.CALL_REC_WARNED.value) return
        val shouldStart = if (service.isOutgoing) {
            state == VoIPService.STATE_RINGING || (state != VoIPService.STATE_WAITING && state != VoIPService.STATE_REQUESTING && isStateAllowed(state, true))
        } else {
            isStateAllowed(state, false)
        }
        if (shouldStart) {
            didStartOnce = true
            start(service)
        }
    }

    @JvmStatic
    fun toggle(activity: Activity?) {
        if (isRecording()) {
            stop()
            return
        }
        val service = VoIPService.getSharedInstance() ?: return
        if (asking || stopping || !isAvailable(service)) return
        if (InuConfig.CALL_REC_WARNED.value) {
            didStartOnce = true
            start(service)
            return
        }
        if (activity == null || activity.isFinishing) return
        asking = true
        val dialog = DarkAlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuCallRecConsentTitle))
            .setMessage(LocaleController.getString(R.string.InuCallRecConsentMessage))
            .setNegativeButton(LocaleController.getString(R.string.Cancel)) { _, _ -> }
            .setPositiveButton(LocaleController.getString(R.string.InuCallRecContinue)) { _, _ ->
                InuConfig.CALL_REC_WARNED.value = true
                val live = VoIPService.getSharedInstance()
                if (live != null && isAvailable(live)) {
                    didStartOnce = true
                    start(live)
                }
            }
            .create()
        dialog.setOnDismissListener { asking = false }
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
    }

    private fun start(service: VoIPService) {
        if (isRecording()) return
        val target = targetOf(service) ?: return

        recoverLeftovers()
        account = service.account
        peerId = target.peerId
        peerName = target.name
        noticeAllowed = target.notify
        val name = peerName
        val startDate = System.currentTimeMillis()
        val quality = CallRecordingQuality.current()
        val opus = InuConfig.CALL_REC_OPUS.value && !quality.recordsVideo && CallAudioRecorder.opusAvailable()
        val rec = CallAudioRecorder(
            partial = CallRecordingStorage.newPartialFile(if (opus) CallRecordingStorage.OPUS_EXTENSION else "aac"),
            finalFileFor = { ext -> CallRecordingStorage.finalFile(name, startDate, ext).also { CallRecordingStorage.rememberPeer(it, account, peerId) } },
            isMicMuted = { VoIPService.getSharedInstance()?.isMicMute ?: false },
            opus = opus,
        )

        pausedSince = 0L
        pausedTotalMs = 0L
        var video: CallVideoRecorder? = null
        if (quality.recordsVideo) {
            val partial = CallRecordingStorage.newPartialFile(CallRecordingStorage.VIDEO_EXTENSION)
            video = CallVideoRecorder(partial, quality.width, quality.height, quality.framesPerSecond, quality.bitRate) {
                val start = rec.timelineStartNs
                if (start > 0) start + rec.pausedNs() else start
            }
            try {
                video.start()
                videoPartial = partial
                rec.aacSink = video
            } catch (e: Throwable) {
                FileLog.e(e)
                partial.delete()
                video = null
            }
        }
        try {
            rec.start()
        } catch (e: Throwable) {
            FileLog.e(e)
            video?.stop {}
            videoPartial?.delete()
            videoPartial = null
            toast(LocaleController.getString(R.string.InuCallRecFailed))
            return
        }
        recorder = rec
        videoRecorder = video
        if (video != null) {
            video.setLayout(currentLayout())
            AndroidUtilities.runOnUIThread(layoutPoll, 250)
        }
        startedAt = SystemClock.elapsedRealtime()
        FileLog.d("CallRecording: started for call $callId, quality=${quality.key}")
        notifyChanged()
        sendNoticeIfNeeded()
    }

    private fun currentLayout(): CallVideoRecorder.Layout {
        val service = VoIPService.getSharedInstance()
        val screen = org.telegram.ui.VoIPFragment.getInstance()?.inu_videoLayout()
        val localIsScreen = service?.isScreencast ?: false

        val localVideo = service != null && (service.getVideoState(false) == Instance.VIDEO_STATE_ACTIVE || service.getVideoState(true) == Instance.VIDEO_STATE_ACTIVE)
        val remoteVideo = service != null && (service.remoteVideoState == Instance.VIDEO_STATE_ACTIVE || service.chat != null && CallVideoTap.hasGroupVideo())
        return CallVideoRecorder.Layout(
            localIsBig = localIsScreen || (screen != null && screen[2] == 1),
            pipTop = screen != null && screen[0] == 1,
            pipLeft = screen != null && screen[1] == 1,
            localIsScreen = localIsScreen,
            mirrorLocal = service?.isFrontFaceCamera ?: true,
            localVideo = localVideo,
            remoteVideo = remoteVideo,
        )
    }

    @JvmStatic
    fun stop() {
        val rec = recorder ?: return
        if (stopping) return
        stopping = true
        didStartOnce = true
        AndroidUtilities.cancelRunOnUIThread(layoutPoll)
        val video = videoRecorder
        videoRecorder = null
        val partial = videoPartial
        videoPartial = null

        val finishAudio = { videoFile: java.io.File? -> rec.stop(videoFile) { result -> onStopped(result) } }
        if (video != null) {
            video.stop { finishAudio(if (video.hadVideo) partial else partial?.also { it.delete() }.let { null }) }
        } else {
            finishAudio(null)
        }
    }

    private fun onStopped(result: CallAudioRecorder.Result) {
        run {
            recorder = null
            startedAt = 0L
            stopping = false
            pausedSince = 0L
            pausedTotalMs = 0L
            when (result) {
                is CallAudioRecorder.Result.Saved -> {
                    FileLog.d("CallRecording: saved ${result.file.name}, ${result.durationMs} ms")
                    toast(LocaleController.getString(R.string.InuCallRecSaved) + " · " + AndroidUtilities.formatShortDuration((result.durationMs / 1000).toInt()))
                    if (InuConfig.CALL_REC_NOTIFY.value) CallSavedNotice.post(result.file, peerName, result.durationMs, account)
                    if (CallRecordingMirror.isSet()) copyToFolder(result.file)
                }
                is CallAudioRecorder.Result.Nothing -> toast(LocaleController.getString(R.string.InuCallRecNothing))
                is CallAudioRecorder.Result.Failed -> {
                    FileLog.d("CallRecording: failed: ${result.reason}")
                    toast(LocaleController.getString(R.string.InuCallRecFailed))
                }
            }
            notifyChanged()
        }
    }

    private fun copyToFolder(file: java.io.File) {
        Utilities.globalQueue.postRunnable {
            if (!CallRecordingMirror.copy(file)) {
                AndroidUtilities.runOnUIThread { toast(LocaleController.getString(R.string.InuCallRecFolderFailed)) }
            }
        }
    }

    private fun sendNoticeIfNeeded() {
        if (!noticeAllowed || noticeSentForCall == callId || peerId == 0L) return
        noticeSentForCall = callId
        try {
            val params = SendMessagesHelper.SendMessageParams.of(
                LocaleController.getString(R.string.InuCallRecNotice), peerId, null, null, null, false, null, null, null, true, 0, 0, null, false
            )
            SendMessagesHelper.getInstance(account).sendMessage(params)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun toast(text: String) {
        try {
            Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_LONG).show()
        } catch (ignored: Throwable) {
        }
    }

    @JvmStatic
    fun recoverLeftovers() {
        Utilities.globalQueue.postRunnable {
            CallRecordingStorage.recover()
            CallRecordingStorage.prune()
        }
    }
}
