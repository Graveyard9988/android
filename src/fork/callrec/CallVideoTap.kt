package desu.inugram.callrec

import org.webrtc.VideoFrame

object CallVideoTap {
    const val SIDE_LOCAL = 1
    const val SIDE_REMOTE = 2

    interface Sink {
        fun onVideoFrame(frame: VideoFrame, side: Int)
    }

    @Volatile
    private var sink: Sink? = null

    fun attach(sink: Sink) {
        this.sink = sink
    }

    fun detach(sink: Sink) {
        if (this.sink === sink) this.sink = null
    }

    @JvmStatic
    fun onFrame(frame: VideoFrame, side: Int) {
        val s = sink ?: return
        try {
            s.onVideoFrame(frame, side)
        } catch (ignored: Throwable) {
        }
    }
}
