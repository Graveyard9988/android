package desu.inugram.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.content.FileProvider
import desu.inugram.helpers.chat.MessageDetailsHelper
import desu.inugram.helpers.chat.MessageDetailsHelper.DetailItem
// #if PLUGINS
import desu.inugram.helpers.plugins.tl.TlFilter
import desu.inugram.helpers.plugins.tl.TlJson
import org.json.JSONArray
// #else
import desu.inugram.helpers.WebAppHelper
// #endif
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLObject
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextDetailSettingsCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.StickersAlert
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.ProfileActivity
import java.io.File

private const val JSON_CHUNK_LINES = 60

class MessageDetailsActivity(
    private val source: MessageDetailsHelper.Source? = null,
    private val jsonObjects: List<TLObject> = emptyList(),
) : SettingsPageActivity() {

    private var sections: List<List<DetailItem>> = emptyList()
    private var json = ""
    private var rows = ArrayList<UItem>()
    private var destroyed = false

    override fun getTitle(): CharSequence = LocaleController.getString(
        if (source != null) R.string.InuMessageDetails else R.string.InuShowJson
    )

    override fun onFragmentDestroy() {
        destroyed = true
        super.onFragmentDestroy()
    }

    override fun createView(context: Context): View {
        json = buildJson()
        val view = super.createView(context)
        rebuild(context)
        source?.load {
            if (destroyed) return@load
            sections = it
            rebuild(context)
        }
        return view
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.addAll(rows)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) = Unit

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean = false

    private fun rebuild(context: Context) {
        val next = ArrayList<UItem>()
        for (section in sections) {
            section.forEachIndexed { index, item ->
                next.add(UItem.asCustom(next.size + 1, cell(context, item, index < section.lastIndex)))
            }
            next.add(UItem.asShadow(null))
        }
        if (json.isNotEmpty()) {
            val chunks = json.lines().chunked(JSON_CHUNK_LINES)
            chunks.forEach { next.add(UItem.asCustom(next.size + 1, jsonView(context, it.joinToString("\n")))) }
            next.add(UItem.asShadow(null))
        }
        // #if PLUGINS
        // #else
        source?.json?.let { obj ->
            val cell = TextDetailSettingsCell(context)
            cell.setTextAndValueAndIcon(LocaleController.getString(R.string.InuShowJson), obj.javaClass.simpleName, R.drawable.msg_log, false)
            cell.background = Theme.getSelectorDrawable(false)
            cell.setOnClickListener { WebAppHelper.openTlViewer(this, obj) }
            next.add(UItem.asCustom(next.size + 1, cell))
        }
        // #endif
        rows = next
        listView?.adapter?.update(false)
    }

    private fun cell(context: Context, item: DetailItem, divider: Boolean): View {
        val cell = TextDetailSettingsCell(context)
        cell.setMultilineDetail(true)
        cell.setTextAndValueAndIcon(item.title.toString(), item.subtitle ?: "", item.iconRes, divider)
        cell.background = Theme.getSelectorDrawable(false)
        cell.setOnClickListener { onItemClick(item) }
        cell.setOnLongClickListener {
            copy(item.realValue ?: item.subtitle?.toString() ?: item.title.toString())
            true
        }
        if (item.itemId == MessageDetailsHelper.ITEM_CREATOR && item.ownerId > 0) resolveCreator(item, cell)
        return cell
    }

    private fun jsonView(context: Context, text: String): View = TextView(context).apply {
        this.text = text
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(2f), AndroidUtilities.dp(16f), AndroidUtilities.dp(2f))
        background = Theme.getSelectorDrawable(false)
        setOnClickListener { copy(json) }
    }

    private fun buildJson(): String {
        // #if PLUGINS
        val objects = source?.let { listOfNotNull(it.json) } ?: jsonObjects
        if (objects.isEmpty()) return ""
        return try {
            val policy = TlFilter.Policy(takeover = false, drafts = true)
            val single = if (source != null) objects.first() else jsonObjects.singleOrNull()
            val text = if (single != null) TlJson.toJson(single, policy).toString(2)
            else JSONArray().also { array -> objects.forEach { array.put(TlJson.toJson(it, policy)) } }.toString(2)
            text.replace("\\/", "/")
        } catch (e: Exception) {
            FileLog.e(e)
            ""
        }
        // #else
        return ""
        // #endif
    }

    private fun onItemClick(item: DetailItem) {
        val value = item.realValue ?: item.subtitle?.toString() ?: item.title.toString()
        val set = item.inputStickerSet
        when {
            item.itemId == MessageDetailsHelper.ITEM_FILE -> openFile(value, item.mimeType)
            item.ownerId > 0 && openProfile(item.ownerId) -> Unit
            set != null -> parentActivity?.let { showDialog(StickersAlert(it, this, set, null, null, resourceProvider, false)) }
            else -> copy(value)
        }
    }

    private fun openProfile(userId: Long): Boolean {
        val user = MessagesController.getInstance(currentAccount).getUser(userId) ?: return false
        if (user.access_hash == 0L && UserObject.getPublicUsername(user) == null && !user.contact && !user.self) return false
        presentFragment(ProfileActivity(Bundle().apply {
            putLong("user_id", userId)
            if (user.self) putBoolean("my_profile", true)
        }))
        return true
    }

    private fun resolveCreator(item: DetailItem, cell: TextDetailSettingsCell) {
        val user = MessagesController.getInstance(currentAccount).getUser(item.ownerId) ?: return
        val username = UserObject.getPublicUsername(user)
        item.subtitle = "${username?.let { "@$it" } ?: UserObject.getUserName(user)} (${item.ownerId})"
        cell.setValue(item.subtitle)
    }

    private fun openFile(path: String, mimeType: String?) {
        val file = File(path)
        val activity = parentActivity ?: return
        if (!file.exists()) return
        try {
            val uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file)
            val mime = mimeType?.takeIf { it.isNotEmpty() } ?: "*/*"
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (activity.packageManager.queryIntentActivities(view, 0).isNotEmpty()) {
                activity.startActivity(view)
            } else {
                val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                activity.startActivity(Intent.createChooser(send, LocaleController.getString(R.string.InuMsgDetailOpenFile)))
            }
        } catch (e: Exception) {
            FileLog.e(e)
        }
    }

    private fun copy(text: String) {
        AndroidUtilities.addToClipboard(text)
        BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show()
    }
}
