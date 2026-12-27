package desu.inugram.helpers.dialogs

import androidx.core.content.edit
import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig

object FolderGroups {
    private const val KEY = "entiny_folder_groups"
    private const val NEXT_ID = "entiny_next_folder_group"

    data class Group(val id: Int, val name: String, val children: List<Int>)

    private val cache = arrayOfNulls<List<Group>>(UserConfig.MAX_ACCOUNT_COUNT)

    fun resetSlot(account: Int) {
        if (account in cache.indices) cache[account] = null
    }

    fun read(account: Int): List<Group> {
        if (account in cache.indices) cache[account]?.let { return it }
        val raw = UserConfig.getInstance(account).preferences.getString(KEY, null)
            ?: return emptyList<Group>().also { if (account in cache.indices) cache[account] = it }
        val data = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            return emptyList<Group>().also { if (account in cache.indices) cache[account] = it }
        }
        val result = ArrayList<Group>()
        val assigned = HashSet<Int>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optInt("id")
            val name = item.optString("name").trim()
            val ids = item.optJSONArray("children") ?: continue
            if (id >= -1 || name.isEmpty() || result.any { it.id == id }) continue
            val children = (0 until ids.length()).mapNotNull { index ->
                ids.optInt(index).takeIf { it > 0 && assigned.add(it) }
            }
            if (children.size < 2) {
                assigned.removeAll(children)
                continue
            }
            result.add(Group(id, name, children))
        }
        if (account in cache.indices) cache[account] = result
        return result
    }

    private fun write(account: Int, groups: List<Group>, nextId: Int? = null) {
        if (account in cache.indices) cache[account] = groups.toList()
        val data = JSONArray()
        for (group in groups) {
            data.put(JSONObject().put("id", group.id).put("name", group.name).put("children", JSONArray(group.children)))
        }
        UserConfig.getInstance(account).preferences.edit {
            if (groups.isEmpty()) remove(KEY) else putString(KEY, data.toString())
            if (nextId != null) putInt(NEXT_ID, nextId)
        }
    }

    fun available(account: Int, editing: Group?): List<MessagesController.DialogFilter> {
        val taken = HashSet<Int>()
        for (group in read(account)) if (group.id != editing?.id) taken.addAll(group.children)
        return MessagesController.getInstance(account).dialogFilters.filter { !it.isDefault && !it.locked && it.id !in taken }
    }

    fun save(account: Int, owner: Long, original: Group?, name: String, children: List<Int>): Boolean {
        val config = UserConfig.getInstance(account)
        if (!InuConfig.FOLDER_GROUPS.value || owner == 0L || owner != config.clientUserId || name.isBlank()) return false
        val groups = read(account).toMutableList()
        if (original != null && original !in groups) return false
        val availableIds = available(account, original).mapTo(HashSet()) { it.id }
        val ids = children.distinct().toMutableList()
        if (ids.size < 2 || !availableIds.containsAll(ids)) return false
        if (original == null) {
            var id = config.preferences.getInt(NEXT_ID, -2).coerceAtMost(-2)
            while (groups.any { it.id == id }) id--
            if (id == Int.MIN_VALUE) return false
            groups.add(Group(id, name.trim(), ids))
            write(account, groups, id - 1)
        } else {
            original.children.forEachIndexed { index, id ->
                if (id !in availableIds) ids.add(index.coerceAtMost(ids.size), id)
            }
            groups[groups.indexOf(original)] = original.copy(name = name.trim(), children = ids)
            write(account, groups)
        }
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogFiltersUpdated)
        return true
    }

    fun delete(account: Int, owner: Long, group: Group) {
        if (owner == 0L || owner != UserConfig.getInstance(account).clientUserId) return
        val groups = read(account).toMutableList()
        if (!groups.remove(group)) return
        write(account, groups)
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogFiltersUpdated)
    }

    @JvmStatic
    fun prune(account: Int, filters: List<MessagesController.DialogFilter>) {
        val groups = read(account)
        if (groups.isEmpty()) return
        val live = filters.mapTo(HashSet()) { it.id }
        val updated = groups.mapNotNull { group ->
            val children = group.children.filter { it in live }
            if (children.size < 2) null else group.copy(children = children)
        }
        if (groups != updated) write(account, updated)
    }
}
