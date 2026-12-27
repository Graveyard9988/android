package desu.inugram.helpers.feed

import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC
import java.util.concurrent.ConcurrentHashMap

internal class FeedMessageIdentityMap {

    private val generatedIds = HashMap<MessageCompositeID, Int>()
    private val realIdsByGeneratedId = ConcurrentHashMap<Int, MessageCompositeID>()
    private val messagesByRealId = HashMap<MessageCompositeID, MessageObject>()
    private val primaryByGroup = HashMap<GroupKey, MessageObject>()
    private val groupMembers = HashMap<GroupKey, ArrayList<MessageObject>>()
    private val localGroupIds = HashMap<GroupKey, Long>()

    private var lastGeneratedId = FIRST_GENERATED_ID
    private var nextLocalGroupId = FIRST_LOCAL_GROUP_ID

    data class GroupKey(val dialogId: Long, val groupedId: Long)

    data class MessageCompositeID(val dialogId: Long, val id: Int) {
        constructor(message: TLRPC.Message) : this(MessageObject.getDialogId(message), message.id)
    }

    private fun assignLocalGroupId(messageObject: MessageObject, dialogId: Long) {
        val groupedId = messageObject.messageOwner.grouped_id
        if (groupedId == 0L) return
        val groupKey = GroupKey(dialogId, groupedId)
        val localId = localGroupIds.getOrPut(groupKey) { nextLocalGroupId-- }
        // entiny: ChatActivity looks up albums by getGroupIdForUse() before storing them by getGroupId().
        messageObject.localSentGroupId = localId
        messageObject.localGroupId = localId
    }

    private fun updatePrimaryGroupFlag(messageObject: MessageObject, dialogId: Long, realId: Int) {
        if (!messageObject.hasValidGroupId()) {
            messageObject.isPrimaryGroupMessage = false
            return
        }
        val groupKey = GroupKey(dialogId, messageObject.messageOwner.grouped_id)
        val previousPrimary = primaryByGroup[groupKey]
        if (previousPrimary != null && realId <= previousPrimary.realId) {
            messageObject.isPrimaryGroupMessage = false
            return
        }
        messageObject.isPrimaryGroupMessage = true
        if (previousPrimary != null) {
            previousPrimary.isPrimaryGroupMessage = false
        }
        primaryByGroup[groupKey] = messageObject
    }

    private fun promoteReplacementPrimary(groupKey: GroupKey, removed: MessageObject) {
        val members = groupMembers[groupKey]
        if (members != null) {
            members.remove(removed)
            if (members.isEmpty()) groupMembers.remove(groupKey)
        }
        if (primaryByGroup[groupKey] !== removed) return
        primaryByGroup.remove(groupKey)
        var best: MessageObject? = null
        if (members != null) {
            for (candidate in members) {
                if (candidate.hasValidGroupId() && (best == null || candidate.realId > best.realId)) {
                    best = candidate
                }
            }
        }
        if (best != null) {
            best.isPrimaryGroupMessage = true
            primaryByGroup[groupKey] = best
        } else {
            localGroupIds.remove(groupKey)
        }
    }

    fun clear() {
        generatedIds.clear()
        realIdsByGeneratedId.clear()
        messagesByRealId.clear()
        primaryByGroup.clear()
        groupMembers.clear()
        localGroupIds.clear()
        lastGeneratedId = FIRST_GENERATED_ID
        nextLocalGroupId = FIRST_LOCAL_GROUP_ID
    }

    fun getByAnyId(dialogId: Long, id: Int): MessageObject? {
        val byRealId = messagesByRealId[MessageCompositeID(dialogId, id)]
        if (byRealId != null) {
            return byRealId
        }
        val resolvedId = resolveRealMessageId(dialogId, id)
        if (resolvedId != id) {
            return messagesByRealId[MessageCompositeID(dialogId, resolvedId)]
        }
        return null
    }

    fun getByRealId(dialogId: Long, id: Int): MessageObject? =
        messagesByRealId[MessageCompositeID(dialogId, id)]

    fun isEmpty(): Boolean = realIdsByGeneratedId.isEmpty()

    fun purge(messageObject: MessageObject) {
        val compositeId = MessageCompositeID(messageObject.dialogId, messageObject.realId)
        generatedIds.remove(compositeId)
        messagesByRealId.remove(compositeId)
        realIdsByGeneratedId.remove(messageObject.id)
        if (messageObject.messageOwner.grouped_id != 0L) {
            promoteReplacementPrimary(GroupKey(compositeId.dialogId, messageObject.messageOwner.grouped_id), messageObject)
        }
    }

    fun register(messageObject: MessageObject): Boolean {
        messageObject.reactionsLastCheckTime = Long.MAX_VALUE
        val compositeId = MessageCompositeID(messageObject.messageOwner)
        val realId = messageObject.messageOwner.id
        var generatedId = generatedIds[compositeId]
        if (generatedId == null) {
            generatedId = lastGeneratedId--
            generatedIds[compositeId] = generatedId
        }
        realIdsByGeneratedId[generatedId] = compositeId
        assignLocalGroupId(messageObject, compositeId.dialogId)

        val added: Boolean
        if (messagesByRealId.containsKey(compositeId)) {
            added = false
        } else {
            updatePrimaryGroupFlag(messageObject, compositeId.dialogId, realId)
            messagesByRealId[compositeId] = messageObject
            if (messageObject.messageOwner.grouped_id != 0L) {
                val groupKey = GroupKey(compositeId.dialogId, messageObject.messageOwner.grouped_id)
                groupMembers.getOrPut(groupKey) { ArrayList(2) }.add(messageObject)
            }
            added = true
        }

        val message = messageObject.messageOwner
        message.realId = realId
        message.id = generatedId
        return added
    }

    fun releaseRow(messageObject: MessageObject) {
        val compositeId = MessageCompositeID(messageObject.dialogId, messageObject.realId)
        messagesByRealId.remove(compositeId)
        generatedIds.remove(compositeId)
        realIdsByGeneratedId.remove(messageObject.id)
        if (messageObject.messageOwner.grouped_id != 0L) {
            promoteReplacementPrimary(GroupKey(compositeId.dialogId, messageObject.messageOwner.grouped_id), messageObject)
        }
    }

    fun replace(messageObject: MessageObject) {
        messageObject.reactionsLastCheckTime = Long.MAX_VALUE
        val compositeId = MessageCompositeID(messageObject.dialogId, messageObject.realId)
        generatedIds[compositeId] = messageObject.id
        realIdsByGeneratedId[messageObject.id] = compositeId
        assignLocalGroupId(messageObject, compositeId.dialogId)
        val previous = messagesByRealId.put(compositeId, messageObject)
        if (messageObject.messageOwner.grouped_id != 0L) {
            val groupKey = GroupKey(compositeId.dialogId, messageObject.messageOwner.grouped_id)
            val members = groupMembers.getOrPut(groupKey) { ArrayList(2) }
            if (previous != null) members.remove(previous)
            members.add(messageObject)
            if (messageObject.hasValidGroupId() && previous != null && primaryByGroup[groupKey] === previous) {
                messageObject.isPrimaryGroupMessage = true
                primaryByGroup[groupKey] = messageObject
            }
        }
    }

    fun resolveRealDialogId(generatedId: Int): Long {
        val compositeId = realIdsByGeneratedId[generatedId]
        return compositeId?.dialogId ?: 0L
    }

    fun resolveRealMessageId(dialogId: Long, generatedId: Int): Int {
        val compositeId = realIdsByGeneratedId[generatedId]
        if (compositeId == null || compositeId.dialogId != dialogId) {
            return generatedId
        }
        return compositeId.id
    }

    companion object {
        private const val FIRST_GENERATED_ID = Int.MAX_VALUE - 10
        private const val FIRST_LOCAL_GROUP_ID = -1_000_000L
    }
}
