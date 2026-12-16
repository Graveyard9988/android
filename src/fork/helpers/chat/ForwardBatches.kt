package desu.inugram.helpers.chat

import org.telegram.messenger.MessageObject

/** Keep the first occurrence of each server message and the first position of each album. */
object ForwardBatches {
    private const val LIMIT = 100

    @JvmStatic
    fun chronological(input: Collection<MessageObject>) = ordered(
        input.sortedWith(compareBy<MessageObject>({ it.messageOwner.date }, { it.dialogId }, { it.id })),
    )

    @JvmStatic
    fun ordered(input: Collection<MessageObject>): ArrayList<MessageObject> {
        val seen = HashSet<Pair<Long, Int>>()
        val units = ArrayList<MutableList<MessageObject>>()
        val albums = HashMap<Pair<Long, Long>, MutableList<MessageObject>>()
        for (item in input) {
            if (item.id > 0 && !seen.add(item.dialogId to item.id)) continue
            val group = item.groupId
            if (group == 0L) units.add(arrayListOf(item))
            else albums.getOrPut(item.dialogId to group) {
                ArrayList<MessageObject>().also { units.add(it) }
            }.add(item)
        }
        return units.flatMapTo(ArrayList<MessageObject>(input.size)) { it }
    }

    /** Pack consecutive units without reordering dialogs or splitting an album at the request limit. */
    @JvmStatic
    fun split(input: List<MessageObject>): List<ArrayList<MessageObject>> {
        val batches = ArrayList<ArrayList<MessageObject>>()
        var start = 0
        while (start < input.size) {
            val first = input[start]
            var end = start + 1
            while (first.groupId != 0L && end < input.size && input[end].dialogId == first.dialogId &&
                input[end].groupId == first.groupId) end++
            // Fall back to bounded slices for malformed oversized groups.
            while (start < end) {
                val stop = minOf(start + LIMIT, end)
                val last = batches.lastOrNull()
                val batch = if (last == null || last.first().dialogId != first.dialogId ||
                    first.messageOwner.rich_message != null || last.last().messageOwner.rich_message != null ||
                    last.size + (stop - start) > LIMIT) {
                    ArrayList<MessageObject>().also { batches.add(it) }
                } else last
                batch.addAll(input.subList(start, stop))
                start = stop
            }
        }
        return batches
    }
}
