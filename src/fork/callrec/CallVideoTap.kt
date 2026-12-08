package desu.inugram.callrec

import org.webrtc.VideoFrame

object CallVideoTap {
    const val SIDE_LOCAL = 1
    const val SIDE_REMOTE = 2
    const val SIDE_GROUP = 3

    private const val GROUP_SOURCE_STALE_NS = 1_500_000_000L

    interface Sink {
        fun onVideoFrame(frame: VideoFrame, side: Int)
    }

    @Volatile
    private var sink: Sink? = null

    @Volatile
    private var groupSource: Any? = null

    @Volatile
    private var groupSeenNs = 0L

    fun attach(sink: Sink) {
        this.sink = sink
        groupSource = null
    }

    fun detach(sink: Sink) {
        if (this.sink === sink) this.sink = null
        groupSource = null
    }

    fun hasGroupVideo(): Boolean = groupSource != null && System.nanoTime() - groupSeenNs < GROUP_SOURCE_STALE_NS

    // entiny: a group call has many pictures, so one source is followed until it goes quiet, then the next one that sends
    @JvmStatic
    fun onFrame(frame: VideoFrame, side: Int, source: Any) {
        val s = sink ?: return
        var mapped = side
        if (side == SIDE_GROUP) {
            val now = System.nanoTime()
            val current = groupSource
            if (current !== source) {
                if (current != null && now - groupSeenNs < GROUP_SOURCE_STALE_NS) return
                groupSource = source
            }
            groupSeenNs = now
            mapped = SIDE_REMOTE
        }
        try {
            s.onVideoFrame(frame, mapped)
        } catch (ignored: Throwable) {
        }
    }
}
