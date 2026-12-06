package desu.inugram.helpers.cloud

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import desu.inugram.helpers.WebAppHelper
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_bots
import java.lang.reflect.Type

object CloudStorageHelper {
    private val gson: Gson by lazy { Gson() }
    private val mapType: Type by lazy { object : TypeToken<HashMap<String, String>>() {}.type }

    fun setItem(op: CloudSettingsHelper.CloudOp, key: String, value: String, callback: ((String?, String?) -> Unit)? = null) =
        invoke(op, "saveStorageValue", gson.toJson(mapOf("key" to key, "value" to value)), callback = callback)

    fun getItem(op: CloudSettingsHelper.CloudOp, key: String, callback: (String?, String?) -> Unit) =
        getItems(op, arrayOf(key)) { res, error -> callback(res?.get(key), error) }

    fun getItems(op: CloudSettingsHelper.CloudOp, keys: Array<String>, callback: (HashMap<String, String>?, String?) -> Unit) {
        invoke(op, "getStorageValues", gson.toJson(mapOf("keys" to keys))) { res, error ->
            if (error != null) return@invoke callback(null, error)
            try {
                val parsed: HashMap<String, String>? = gson.fromJson(res, mapType)
                callback(parsed, null)
            } catch (e: Exception) {
                callback(null, e.message)
            }
        }
    }

    fun removeItems(op: CloudSettingsHelper.CloudOp, keys: Array<String>, callback: ((String?, String?) -> Unit)? = null) =
        invoke(op, "deleteStorageValues", gson.toJson(mapOf("keys" to keys)), callback = callback)

    fun getKeys(op: CloudSettingsHelper.CloudOp, callback: (Array<String>?, String?) -> Unit) {
        invoke(op, "getStorageKeys", "{}") { res, error ->
            if (error != null) return@invoke callback(null, error)
            try {
                val parsed: Array<String>? = gson.fromJson(res, Array<String>::class.java)
                callback(parsed, null)
            } catch (e: Exception) {
                callback(null, e.message)
            }
        }
    }

    private fun invoke(
        op: CloudSettingsHelper.CloudOp,
        method: String,
        data: String,
        allowResolve: Boolean = true,
        callback: ((String?, String?) -> Unit)?,
    ) {
        if (!op.alive()) {
            op.cancel()
            return
        }
        val account = op.session.account
        val acc = AccountInstance.getInstance(account)
        val bot = acc.messagesController.getUser(WebAppHelper.HELPER_BOT_ID)
        if (bot == null) {
            if (allowResolve) {
                val cancelResolve = acc.messagesController.userNameResolver.resolve(WebAppHelper.HELPER_BOT_USERNAME) {
                    op.cancelInFlight = null
                    if (!op.alive()) {
                        op.cancel()
                        return@resolve
                    }
                    invoke(op, method, data, allowResolve = false, callback = callback)
                }
                if (cancelResolve != null && op.alive()) {
                    op.cancelInFlight = { cancelResolve.run() }
                }
            } else {
                callback?.invoke(null, "USER_NOT_FOUND")
            }
            return
        }
        val req = TL_bots.invokeWebViewCustomMethod()
        req.bot = acc.messagesController.getInputUser(bot)
        req.custom_method = method
        req.params = TLRPC.TL_dataJSON()
        req.params.data = data
        val reqId = acc.connectionsManager.sendRequest(req) { res, error ->
            AndroidUtilities.runOnUIThread {
                op.cancelInFlight = null
                if (!op.alive()) {
                    op.cancel()
                    return@runOnUIThread
                }
                if (callback == null) return@runOnUIThread
                when {
                    error != null -> callback(null, error.text)
                    res is TLRPC.TL_dataJSON -> callback(res.data, null)
                    else -> callback(null, null)
                }
            }
        }
        if (reqId != 0) {
            op.cancelInFlight = { ConnectionsManager.getInstance(account).cancelRequest(reqId, true) }
        }
    }
}
