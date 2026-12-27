package desu.inugram.helpers.plugins.telegram

import desu.inugram.core.plugins.GrantCatalog
import desu.inugram.core.plugins.PluginPermissions
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire
import desu.inugram.core.plugins.ScopeMatch
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.plugins.EngineDispatch
import desu.inugram.helpers.plugins.PluginSession
import desu.inugram.helpers.plugins.QuickJs
import desu.inugram.helpers.plugins.RpcListener
import desu.inugram.helpers.plugins.tl.TlHandles
import desu.inugram.helpers.plugins.tl.TlNames
import org.json.JSONObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_update

internal object PluginRpcInvoke {
    private const val RAW_GRANT = "unsafe.invokeRaw"
    private const val TAKEOUT_GRANT = "takeout"
    internal const val SYNTHETIC_CODE = -1000

    class TlResultError(val error: TLRPC.TL_error) : Exception("${error.code}: ${error.text}")

    fun takeoverRefusal(permissions: PluginPermissions, method: String): String? {
        if (!GrantCatalog.isTakeoverMethod(method)) return null
        if (permissions.has("unsafe.disableApiFiltering")) return null
        return PluginWire.encodePluginError("forbidden", "'$method' is an account-takeover method and is never available to plugins")
    }

    fun invokeRefusal(session: PluginSession, tlName: String): String? {
        takeoverRefusal(session.permissions, tlName)?.let { return it }
        if (!session.permissions.allows("invokeRpc", tlName, ScopeMatch.EXACT)) {
            return PluginWire.encodeNotGranted("invokeRpc", tlName)
        }
        return null
    }

    fun invokeRpc(
        session: PluginSession,
        slot: Int,
        startedOn: Int,
        invokeId: Long,
        requestWire: String,
        processUpdates: Boolean,
    ): String? {
        val request = try {
            session.tl.objectFromWire(requestWire)
        } catch (e: Exception) {
            return decodeFailureWire("invokeRpc", e)
        }
        val tlName = TlNames.classNameToTlName(request.javaClass)
        invokeRefusal(session, tlName)?.let { return it }
        val account = try {
            invokeAccountOrRefusal("invokeRpc", slot, startedOn)
        } catch (e: Exception) {
            return decodeFailureWire("invokeRpc", e)
        }
        sendInvoke(session, account, request, processUpdates) { response, error ->
            settleInvoke(session, invokeId, "invokeRpc") { encodeInvokeResult(session.tl, response, error) }
        }
        return null
    }

    fun invokeRaw(
        session: PluginSession,
        slot: Int,
        startedOn: Int,
        invokeId: Long,
        method: ByteArray,
    ): String? {
        if (!session.permissions.has(RAW_GRANT)) return PluginWire.encodeNotGranted(RAW_GRANT)
        if (method.size < Int.SIZE_BYTES) {
            return PluginWire.encodePluginError("invalid-argument", "invokeRaw: a method is at least its 4-byte constructor id")
        }
        val request = RawTlRequest(method)
        val account = try {
            invokeAccountOrRefusal("invokeRaw", slot, startedOn)
        } catch (e: Exception) {
            return decodeFailureWire("invokeRaw", e)
        }
        sendInvoke(session, account, request) { response, error ->
            PluginRpc.releaseUnowned(response)
            when {
                error != null -> settleInvoke(session, invokeId, "invokeRaw") { encodeRpcError(error) }
                response is RawTlResponse -> session.engine.settleBytes(QuickJs.SETTLE_INVOKE, invokeId, response.bytes)
                else -> settleInvoke(session, invokeId, "invokeRaw") { PluginWire.encodeNull() }
            }
        }
        return null
    }

    fun takeout(
        session: PluginSession,
        slot: Int,
        startedOn: Int,
        invokeId: Long,
        op: Int,
        takeoutId: String,
        arg: String,
    ): String? {
        if (!session.permissions.has(TAKEOUT_GRANT)) return PluginWire.encodeNotGranted(TAKEOUT_GRANT)
        val request: TLObject
        val account: Int
        val encode: (TLObject?, TLRPC.TL_error?) -> String
        try {
            when (op) {
                RpcListener.OP_TAKEOUT_INIT -> {
                    request = buildTakeoutInit(JSONObject(arg))
                    encode = ::encodeTakeoutId
                }
                RpcListener.OP_TAKEOUT_FINISH -> {
                    request = TakeoutWrapper(parseTakeoutId(takeoutId), TakeoutFinishRequest(arg == "1"))
                    encode = ::encodeTakeoutFinished
                }
                RpcListener.OP_TAKEOUT_INVOKE -> {
                    val query = session.tl.objectFromWire(arg)
                    val queryName = TlNames.classNameToTlName(query.javaClass)
                    invokeRefusal(session, queryName)?.let { return it }
                    request = TakeoutWrapper(parseTakeoutId(takeoutId), query)
                    encode = { response, error -> encodeInvokeResult(session.tl, response, error) }
                }
                else -> PluginWire.refuse("invalid-argument", "unknown takeout op $op")
            }
            account = invokeAccountOrRefusal("takeout", slot, startedOn)
        } catch (e: Exception) {
            return decodeFailureWire("takeout", e)
        }
        sendInvoke(session, account, request) { response, error ->
            settleInvoke(session, invokeId, "takeout") { encode(response, error) }
        }
        return null
    }

    private fun sendInvoke(
        session: PluginSession,
        account: Int,
        request: TLObject,
        processUpdates: Boolean = false,
        settle: (TLObject?, TLRPC.TL_error?) -> Unit,
    ) {
        PluginRpc.sendWithoutInterceptors(account, request, 0) { response, error ->
            // entiny: freeResources() runs when this delegate returns, before the engine runnable mints a handle
            response?.disableFree = true
            if (processUpdates && response != null) applyInvokeResult(session, account, request, response)
            EngineDispatch.onEngine(session, onDropped = { PluginRpc.releaseUnowned(response) }) {
                settle(response, error)
            }
        }
    }

    private fun applyInvokeResult(session: PluginSession, account: Int, request: TLObject, response: TLObject) {
        try {
            val updates = if (response is TLRPC.Updates) copyUpdates(response) else createAffectedUpdates(request, response) ?: return
            MessagesController.getInstance(account).processUpdates(updates, false)
        } catch (e: Throwable) {
            session.log.e("rpc", "applying the updates an invoke returned failed", e)
        }
    }

    private fun copyUpdates(response: TLRPC.Updates): TLRPC.Updates {
        val data = InuUtils.CleanSerializedData(response.objectSize)
        val bytes = try {
            response.serializeToStream(data)
            data.toByteArray()
        } finally {
            data.cleanup()
        }
        val stream = SerializedData(bytes)
        return try {
            TLRPC.Updates.TLdeserialize(stream, stream.readInt32(false), false)
        } finally {
            stream.cleanup()
        }
    }

    private fun createAffectedUpdates(request: TLObject, response: TLObject): TLRPC.Updates? {
        val update: TLRPC.Update = when {
            request is TLRPC.TL_messages_deleteMessages && response is TLRPC.TL_messages_affectedMessages ->
                TL_update.TL_updateDeleteMessages().apply {
                    messages = ArrayList(request.id)
                    pts = response.pts
                    pts_count = response.pts_count
                }
            request is TLRPC.TL_channels_deleteMessages && response is TLRPC.TL_messages_affectedMessages ->
                TL_update.TL_updateDeleteChannelMessages().apply {
                    channel_id = request.channel.channel_id
                    messages = ArrayList(request.id)
                    pts = response.pts
                    pts_count = response.pts_count
                }
            request is TLRPC.TL_messages_readMessageContents && response is TLRPC.TL_messages_affectedMessages ->
                TL_update.TL_updateReadMessagesContents().apply {
                    messages = ArrayList(request.id)
                    pts = response.pts
                    pts_count = response.pts_count
                }
            request is TLRPC.TL_messages_deletePhoneCallHistory && response is TLRPC.TL_messages_affectedFoundMessages ->
                TL_update.TL_updateDeleteMessages().apply {
                    messages = ArrayList(response.messages)
                    pts = response.pts
                    pts_count = response.pts_count
                }
            else -> return null
        }
        return TLRPC.TL_updates().apply { updates.add(update) }
    }

    private fun invokeAccountOrRefusal(prefix: String, slot: Int, startedOn: Int): Int {
        val account = if (slot == QuickJs.ANY_ACCOUNT) startedOn else slot
        if (!UserConfig.isValidAccount(account)) {
            PluginWire.refuse("invalid-argument", "$prefix: no account in slot $account")
        }
        return account
    }

    private fun settleInvoke(session: PluginSession, invokeId: Long, what: String, produce: () -> String) {
        session.engine.settle(QuickJs.SETTLE_INVOKE, invokeId, EngineDispatch.produceWire(what, produce))
    }

    private fun buildTakeoutInit(options: JSONObject): TakeoutInitRequest = TakeoutInitRequest().apply {
        contacts = options.optBoolean("contacts")
        messageUsers = options.optBoolean("messageUsers")
        messageChats = options.optBoolean("messageChats")
        messageMegagroups = options.optBoolean("messageMegagroups")
        messageChannels = options.optBoolean("messageChannels")
        fileMaxSize = options.optLong("fileMaxSize")
        files = fileMaxSize > 0L
    }

    private fun parseTakeoutId(id: String): Long =
        id.toLongOrNull() ?: PluginWire.refuse("invalid-argument", "'$id' is not a takeout session id")

    private fun encodeRpcError(error: TLRPC.TL_error): String =
        PluginWire.encodeRpcError(error.code, error.text ?: "")

    private fun encodeTakeoutId(response: TLObject?, error: TLRPC.TL_error?): String {
        PluginRpc.releaseUnowned(response)
        if (error != null) return encodeRpcError(error)
        if (response !is TakeoutSession) return PluginWire.encodeNull()
        return PluginWire.encodeLongAsString(response.id)
    }

    private fun encodeTakeoutFinished(response: TLObject?, error: TLRPC.TL_error?): String {
        PluginRpc.releaseUnowned(response)
        if (error != null) return encodeRpcError(error)
        return PluginWire.encodeBool(response is TLRPC.TL_boolTrue)
    }

    fun decodeFailureWire(prefix: String, e: Exception): String {
        val refused = (e as? PluginRefusal)?.let { PluginWire.decode(it.wire) as? PluginWire.Value.PluginErr }
            ?: return PluginWire.encodePluginError("invalid-argument", "$prefix: ${e.message}")
        return PluginWire.encodePluginError(refused.code, "$prefix: ${refused.message}", refused.grant)
    }

    fun decodeTlValueOrError(tl: TlHandles, request: TLObject, wire: String): TLObject? = when (val decoded = PluginWire.decode(wire)) {
        is PluginWire.Value.Null -> null
        is PluginWire.Value.Error -> throw TlResultError(syntheticError(decoded.message))
        is PluginWire.Value.RpcError -> throw TlResultError(TLRPC.TL_error().apply { code = decoded.code; text = decoded.text })
        is PluginWire.Value.Handle -> {
            if (tl.isReadOnly(decoded.id)) throw TlResultError(syntheticError(TlHandles.READ_ONLY_MESSAGE))
            tl.resolveTlObject(decoded.id)
                ?: tl.constructVectorResponse(request, decoded)
                ?: throw TlResultError(syntheticError(PluginWire.HANDLE_EXPIRED_MESSAGE))
        }
        is PluginWire.Value.Json -> tl.constructVectorResponse(request, decoded) ?: tl.constructTlObject(JSONObject(decoded.json))
        else -> throw IllegalArgumentException("unsupported result payload")
    }

    fun encodeChainResult(tl: TlHandles, response: TLObject?, error: TLRPC.TL_error?, scopeId: Long): String {
        if (error != null) return encodeRpcError(error)
        if (response == null) return PluginWire.encodeNull()
        return tl.mintWireForScope(response, scopeId)
    }

    fun encodeInvokeResult(tl: TlHandles, response: TLObject?, error: TLRPC.TL_error?): String {
        if (error != null) {
            PluginRpc.releaseUnowned(response)
            return encodeRpcError(error)
        }
        if (response == null) return PluginWire.encodeNull()
        return tl.mintWireForPlugin(response, readOnly = false, owned = true)
    }

    fun syntheticError(message: String): TLRPC.TL_error =
        TLRPC.TL_error().apply { code = SYNTHETIC_CODE; text = message }
}
