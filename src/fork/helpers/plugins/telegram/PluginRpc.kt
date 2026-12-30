package desu.inugram.helpers.plugins.telegram

import desu.inugram.core.plugins.BoundedLru
import desu.inugram.core.plugins.DispatchDeadline
import desu.inugram.core.plugins.PluginWire
import desu.inugram.core.plugins.ScopeMatch
import desu.inugram.helpers.plugins.EngineDispatch
import desu.inugram.helpers.plugins.PluginLog
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.helpers.plugins.PluginSession
import desu.inugram.helpers.plugins.RpcListener
import desu.inugram.helpers.plugins.SessionResource
import desu.inugram.helpers.plugins.tl.TlHandles
import desu.inugram.helpers.plugins.tl.TlNames
import java.util.IdentityHashMap
import org.telegram.messenger.KeepAliveJob
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.QuickAckDelegate
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.RequestDelegateTimestamp
import org.telegram.tgnet.TLMethod
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.WriteToSocketDelegate
import org.telegram.tlgen.*

object PluginRpc : SessionResource {
    private class Interceptor(val session: PluginSession, val callbackId: Int, val strict: Boolean)

    private class OriginalParams(
        val flags: Int,
        val datacenterId: Int,
        val connectionType: Int,
        val immediate: Boolean,
        val requestToken: Int,
        val onQuickAck: QuickAckDelegate?,
        val onWriteToSocket: WriteToSocketDelegate?,
    )

    private class PendingDispatch(
        val session: PluginSession,
        val operation: RpcChain,
        val index: Int,
        val request: TLObject,
        val finalize: (TLObject?, TLRPC.TL_error?, Long) -> Unit,
    ) {
        var responseTime = 0L
        var nextStarted = false
        var nextResult: PassthroughResult? = null
        var skipped = false
    }

    private class RpcChain(
        val scopeId: Long,
        val connectionsManager: ConnectionsManager,
        var chain: List<Interceptor>,
        var method: String,
        var request: TLObject,
        val optimisticMessages: PluginRpcMedia.OptimisticMessages?,
        val params: OriginalParams,
        val account: Int,
        val finalize: (TLObject?, TLRPC.TL_error?, Long) -> Unit,
    ) {
        val original = request
        val stages = ArrayList<Long>()
        val deadline = DispatchDeadline(EngineDispatch.scheduler, RPC_CHAIN_BUDGET_MS) { expireChain(scopeId) }
        var completed = false
        var ownedResponse: TLObject? = null
        var dropped = false
        var passthrough: PassthroughResult? = null
        var guid = 0
        var sent: SentRequest? = null
        var restructured: PluginRpcMedia.Restructure? = null
    }

    private class SentRequest(val request: TLObject) {
        var leased = true
        @Volatile var cancelled = false
        var reachedNative = false
    }

    private class PassthroughResult(val response: TLObject?, val error: TLRPC.TL_error?, val time: Long)

    private const val RPC_CHAIN_BUDGET_MS = 10_000L
    private const val GUID_MEMORY = 512
    private const val DROPPED_TEXT = "MESSAGE_DROPPED_BY_PLUGIN"
    private const val TIMEOUT_TEXT = "INTERCEPTOR_TIMEOUT"
    private const val ABANDONED_TEXT = "INTERCEPTOR_ABANDONED"
    private const val CANCELLED_TEXT = "INTERCEPTOR_CANCELLED"

    internal val TIMEOUT_WIRE = PluginWire.encodeRpcError(PluginRpcInvoke.SYNTHETIC_CODE, TIMEOUT_TEXT)
    internal val ABANDONED_WIRE = PluginWire.encodeRpcError(PluginRpcInvoke.SYNTHETIC_CODE, ABANDONED_TEXT)
    private val CANCELLED_WIRE = PluginWire.encodeRpcError(PluginRpcInvoke.SYNTHETIC_CODE, CANCELLED_TEXT)

    @Volatile private var hasInterceptors = false
    @Volatile private var interceptorsByMethod: Map<String, List<Interceptor>> = emptyMap()

    private var nextDispatchId = 1L
    private val pendingDispatches = HashMap<Long, PendingDispatch>()
    private val chains = HashMap<Long, RpcChain>()
    private val chainsByToken = HashMap<Long, Long>()
    private val guidByToken = BoundedLru<Long, Int>(GUID_MEMORY)

    private val bypassed = IdentityHashMap<TLObject, Int>()
    @Volatile private var hasBypass = false

    internal fun accountKey(account: Int, id: Int): Long = (account.toLong() shl 32) or (id.toLong() and 0xffffffffL)

    @JvmStatic
    fun bindOptimisticMessage(request: TLObject, account: Int, message: MessageObject) =
        PluginRpcMedia.bindOptimisticMessages(request, account, arrayListOf(message))

    @JvmStatic
    fun bindOptimisticMessages(request: TLObject, account: Int, messages: ArrayList<MessageObject>) =
        PluginRpcMedia.bindOptimisticMessages(request, account, messages)

    internal fun getDialogId(account: Int, peer: TLGen_InputPeer?): Long =
        PluginRpcMedia.getDialogId(account, peer)

    @JvmStatic
    fun handleDroppedSend(
        helper: SendMessagesHelper,
        account: Int,
        message: TLRPC.Message,
        scheduled: Boolean,
    ): Boolean = PluginRpcMedia.handleDroppedSend(helper, account, message, scheduled)

    @JvmStatic
    fun handleDroppedSends(
        helper: SendMessagesHelper,
        account: Int,
        messages: ArrayList<MessageObject>,
        scheduled: Boolean,
    ): Boolean = PluginRpcMedia.handleDroppedSends(helper, account, messages, scheduled)

    internal fun removeDroppedMessage(helper: SendMessagesHelper, account: Int, message: TLRPC.Message, scheduled: Boolean) =
        PluginRpcMedia.removeDroppedMessage(helper, account, message, scheduled)

    internal fun resolveAlbumMedia(account: Int, request: TLObject, done: (TLRPC.TL_error?) -> Unit) =
        PluginRpcMedia.resolveAlbumMedia(account, request, done)

    fun listenerFor(session: PluginSession): RpcListener {
        val onHost = EngineDispatch.createHostDispatcher { session.isCurrent() }
        return object : RpcListener {
            override fun onRpcRegister(methods: Array<String>, callbackId: Int, strict: Boolean): String? =
                registerIntercept(session, methods, callbackId, strict)

            override fun onRpcUnregister(callbackId: Int) =
                onHost { unregisterIntercept(session, callbackId) }

            override fun onInvokeRpc(invokeId: Long, slot: Int, requestWire: String, processUpdates: Boolean): String? =
                PluginRpcInvoke.invokeRpc(session, slot, UserConfig.selectedAccount, invokeId, requestWire, processUpdates)

            override fun onRpcNext(dispatchId: Long, requestWire: String): String? =
                onNext(dispatchId, requestWire)

            override fun onRpcComplete(dispatchId: Long, resultWire: String) =
                onHost { onComplete(dispatchId, resultWire) }

            override fun onInvokeRaw(invokeId: Long, slot: Int, method: ByteArray): String? =
                PluginRpcInvoke.invokeRaw(session, slot, UserConfig.selectedAccount, invokeId, method)

            override fun onTakeout(invokeId: Long, slot: Int, op: Int, takeoutId: String, arg: String): String? =
                PluginRpcInvoke.takeout(session, slot, UserConfig.selectedAccount, invokeId, op, takeoutId, arg)
        }
    }

    override fun detach(session: PluginSession) {
        publishInterceptors(
            interceptorsByMethod
                .mapValues { (_, list) -> list.filter { it.session !== session } }
                .filterValues { it.isNotEmpty() }
        )
        val stale = pendingDispatches.filterValues { it.session === session }.keys.sorted()
        for (dispatchId in stale) {
            val pending = pendingDispatches.remove(dispatchId) ?: continue
            abandonBelow(dispatchId, pending, ABANDONED_WIRE)
            pending.finalize(null, PluginRpcInvoke.syntheticError("plugin '${session.manifest.name}' was stopped"), completionTime(pending))
        }
    }

    @JvmStatic
    fun maybeIntercept(
        connectionsManager: ConnectionsManager,
        request: TLObject,
        onComplete: RequestDelegate?,
        onCompleteTimestamp: RequestDelegateTimestamp?,
        onQuickAck: QuickAckDelegate?,
        onWriteToSocket: WriteToSocketDelegate?,
        flags: Int,
        datacenterId: Int,
        connectionType: Int,
        immediate: Boolean,
        requestToken: Int,
        currentAccount: Int,
    ): Boolean {
        val intercepted = intercept(
            connectionsManager, request, onComplete, onCompleteTimestamp, onQuickAck, onWriteToSocket,
            flags, datacenterId, connectionType, immediate, requestToken, currentAccount,
        )
        if (!intercepted) PluginCompose.onSent(request)
        return intercepted
    }

    private fun intercept(
        connectionsManager: ConnectionsManager,
        request: TLObject,
        onComplete: RequestDelegate?,
        onCompleteTimestamp: RequestDelegateTimestamp?,
        onQuickAck: QuickAckDelegate?,
        onWriteToSocket: WriteToSocketDelegate?,
        flags: Int,
        datacenterId: Int,
        connectionType: Int,
        immediate: Boolean,
        requestToken: Int,
        currentAccount: Int,
    ): Boolean {
        if (!hasInterceptors && !hasBypass && !PluginRpcMedia.hasOptimistic) return false
        val optimisticMessages = PluginRpcMedia.takeOptimisticMessages(request)
        if (isBypassed(request)) return false
        val tlName = TlNames.classNameToTlName(request.javaClass)
        val chain = interceptorsByMethod[tlName].orEmpty()
        if (chain.isEmpty() && optimisticMessages == null) return false
        val params = OriginalParams(flags, datacenterId, connectionType, immediate, requestToken, onQuickAck, onWriteToSocket)
        val requestKey = accountKey(currentAccount, requestToken)
        EngineDispatch.scheduler.postRunnable {
            val scopeId = TlHandles.newScope()
            lateinit var operation: RpcChain
            val finalize: (TLObject?, TLRPC.TL_error?, Long) -> Unit = finalize@{ chainResponse, chainError, responseTime ->
                if (operation.completed) return@finalize
                operation.completed = true
                Utilities.stageQueue.postRunnable { PluginCompose.onSent(request) }
                val restructure = operation.restructured
                val restructured = (chainResponse as? TLGen_Updates)?.takeIf { restructure != null && chainError == null }
                val dropped = operation.dropped
                if (restructured != null && restructure != null && optimisticMessages != null) {
                    PluginRpcMedia.settleRestructured(optimisticMessages, restructure, operation.request, restructured)
                }
                if (dropped && optimisticMessages != null) {
                    PluginRpcMedia.armDropped(optimisticMessages)
                    optimisticMessages.draft?.let { PluginRpcMedia.clearServerDraft(optimisticMessages.account, it) }
                }
                val response = if (!dropped && restructured == null) chainResponse else null
                val error = if (dropped || restructured != null) PluginRpcInvoke.syntheticError(DROPPED_TEXT) else chainError
                collapseChain(scopeId, ABANDONED_WIRE)
                chainsByToken.remove(requestKey)
                val owned = operation.ownedResponse
                operation.ownedResponse = null
                // entiny: processUpdates() mutates pts/seq without locking and must run on stageQueue
                Utilities.stageQueue.postRunnable {
                    restructured?.let { MessagesController.getInstance(currentAccount).processUpdates(it, false) }
                    when {
                        onComplete != null -> onComplete.run(response, error)
                        onCompleteTimestamp != null -> onCompleteTimestamp.run(response, error, responseTime)
                        response is TLGen_Updates -> {
                            KeepAliveJob.finishJob()
                            MessagesController.getInstance(currentAccount).processUpdates(response, false)
                        }
                    }
                    freeChainResponse(chainResponse, owned)
                }
            }
            chainsByToken[requestKey] = scopeId
            operation = RpcChain(scopeId, connectionsManager, chain, tlName, request, optimisticMessages, params, currentAccount, finalize)
            operation.guid = guidByToken.remove(requestKey) ?: 0
            chains[scopeId] = operation
            val dispatch = {
                operation.deadline.resume()
                dispatchChain(operation, 0, operation.request, finalize)
            }
            if (optimisticMessages == null) {
                dispatch()
            } else {
                PluginRpcMedia.runUploadedStage(
                    request = operation.request,
                    optimisticMessages = optimisticMessages,
                    isAlive = { chains[operation.scopeId] === operation },
                    currentTimeMillis = { operation.connectionsManager.currentTimeMillis },
                    onSwapRequest = { swapped ->
                        val previous = operation.request
                        operation.request = swapped
                        operation.method = TlNames.classNameToTlName(swapped.javaClass)
                        operation.chain = interceptorsByMethod[operation.method].orEmpty()
                        Utilities.stageQueue.postRunnable { releaseUnowned(previous) }
                    },
                    onDropped = { now ->
                        operation.dropped = true
                        operation.finalize(null, null, now)
                    },
                    onFailed = { error, now ->
                        operation.finalize(null, error, now)
                    },
                    onReady = dispatch,
                )
            }
        }
        return true
    }

    private fun mayHaveChains(): Boolean = hasInterceptors || PluginSends.hasInterceptors

    @JvmStatic
    fun onRequestCancelled(account: Int, requestToken: Int, notifyServer: Boolean, onCancelled: Runnable?) {
        if (!mayHaveChains()) return
        EngineDispatch.scheduler.postRunnable {
            cancelChain(accountKey(account, requestToken), notifyServer, onCancelled)
        }
    }

    @JvmStatic
    fun onRequestsCancelledForGuid(account: Int, guid: Int) {
        if (!mayHaveChains() || guid == 0) return
        EngineDispatch.scheduler.postRunnable {
            val account64 = account.toLong()
            val keys = chainsByToken.keys.filter { key ->
                key ushr 32 == account64 && chains[chainsByToken[key]]?.guid == guid
            }
            for (key in keys) cancelChain(key, true, null)
        }
    }

    @JvmStatic
    fun onRequestBoundToGuid(account: Int, requestToken: Int, guid: Int) {
        if (!mayHaveChains() || guid == 0) return
        val key = accountKey(account, requestToken)
        EngineDispatch.scheduler.postRunnable {
            val budget = chainsByToken[key]?.let { chains[it] }
            if (budget == null) {
                guidByToken.put(key, guid)
                return@postRunnable
            }
            budget.guid = guid
            if (budget.sent != null) {
                Utilities.stageQueue.postRunnable {
                    ConnectionsManager.native_bindRequestToGuid(account, requestToken, guid)
                }
            }
        }
    }

    private fun cancelChain(key: Long, notifyServer: Boolean, onCancelled: Runnable?) {
        val scopeId = chainsByToken.remove(key) ?: return
        val budget = collapseChain(scopeId, CANCELLED_WIRE)
        budget?.let {
            it.completed = true
            Utilities.stageQueue.postRunnable { PluginCompose.onSent(it.original) }
            releaseUnowned(it.ownedResponse)
            it.ownedResponse = null
        }
        val sent = budget?.sent
        if (sent == null) {
            onCancelled?.let { Utilities.stageQueue.postRunnable(it) }
            return
        }
        endBypassLease(sent)
        val connectionsManager = budget.connectionsManager
        val requestToken = key.toInt()
        Utilities.stageQueue.postRunnable {
            if (!sent.reachedNative) {
                onCancelled?.run()
                return@postRunnable
            }
            connectionsManager.cancelRequest(requestToken, notifyServer, onCancelled)
        }
    }

    private fun registerIntercept(session: PluginSession, methods: Array<String>, callbackId: Int, strict: Boolean): String? {
        for (method in methods) {
            PluginRpcInvoke.takeoverRefusal(session.permissions, method)?.let { return it }
            if (!session.permissions.allows("interceptRpc", method, ScopeMatch.EXACT)) {
                return PluginWire.encodeNotGranted("interceptRpc", method)
            }
        }
        val updated = interceptorsByMethod.toMutableMap()
        for (method in methods.toSet()) {
            updated[method] = (updated[method].orEmpty()) + Interceptor(session, callbackId, strict)
        }
        publishInterceptors(updated)
        return null
    }

    private fun unregisterIntercept(session: PluginSession, callbackId: Int) {
        publishInterceptors(
            interceptorsByMethod
                .mapValues { (_, list) -> list.filter { it.session !== session || it.callbackId != callbackId } }
                .filterValues { it.isNotEmpty() }
        )
    }

    fun refreshChainOrder() {
        EngineDispatch.scheduler.postRunnable { publishInterceptors(interceptorsByMethod) }
    }

    private fun publishInterceptors(updated: Map<String, List<Interceptor>>) {
        val order = PluginManager.orderIndex()
        interceptorsByMethod = updated.mapValues { (_, list) ->
            list.sortedBy { order[it.session.plugin] ?: Int.MAX_VALUE }
        }
        hasInterceptors = interceptorsByMethod.isNotEmpty()
    }

    internal fun markBypassed(request: TLObject) {
        synchronized(bypassed) {
            bypassed[request] = (bypassed[request] ?: 0) + 1
            hasBypass = true
        }
    }

    internal fun isBypassed(request: TLObject): Boolean =
        synchronized(bypassed) { bypassed.containsKey(request) }

    internal fun releaseBypass(request: TLObject) {
        synchronized(bypassed) {
            val count = bypassed[request] ?: return
            if (count > 1) bypassed[request] = count - 1 else bypassed.remove(request)
            hasBypass = bypassed.isNotEmpty()
        }
    }

    internal fun sendWithoutInterceptors(
        account: Int,
        request: TLObject,
        flags: Int,
        onDone: (TLObject?, TLRPC.TL_error?) -> Unit,
    ) {
        markBypassed(request)
        ConnectionsManager.getInstance(account).sendRequest(request as TLMethod<*>, { response, error ->
            releaseBypass(request)
            onDone(response, error)
        }, flags)
    }

    private fun endBypassLease(sent: SentRequest) {
        if (!sent.leased) return
        sent.leased = false
        releaseBypass(sent.request)
    }

    private fun dispatchChain(
        operation: RpcChain,
        index: Int,
        request: TLObject,
        finalize: (TLObject?, TLRPC.TL_error?, Long) -> Unit,
    ) {
        if (index >= operation.chain.size) {
            val armed = chains[operation.scopeId] ?: return
            val optimisticMessages = armed.optimisticMessages
            val slots = optimisticMessages?.let { PluginRpcMedia.readKeptSlots(request, it) }
            if (optimisticMessages != null && slots != null) {
                PluginRpcMedia.refreshRandomIds(request)
                val restructure = PluginRpcMedia.Restructure(slots)
                armed.restructured = restructure
                PluginRpcMedia.restructureOptimisticMessages(optimisticMessages, slots) {
                    it.toTypedArray().copyInto(restructure.drawn)
                    PluginRpcMedia.syncOptimisticMessages(request, optimisticMessages, it)
                }
            }
            chains[operation.scopeId]?.deadline?.pause()
            val sent = SentRequest(request)
            armed.sent = sent
            sendPassthrough(operation.connectionsManager, operation.account, sent, operation.params, armed.guid, optimisticMessages.takeIf { slots == null }, armed.original) { response, error, responseTime ->
                endBypassLease(sent)
                val budget = chains[operation.scopeId]
                if (budget == null) {
                    releaseUnowned(response)
                    return@sendPassthrough
                }
                if (response != null) budget.ownedResponse = response
                budget.passthrough = PassthroughResult(response, error, responseTime)
                chains[operation.scopeId]?.deadline?.resume()
                finalize(response, error, responseTime)
            }
            return
        }
        val interceptor = operation.chain[index]
        val session = interceptor.session
        if (!session.canDispatch()) {
            dispatchChain(operation, index + 1, request, finalize)
            return
        }
        val engine = session.engine
        val tl = session.tl
        val dispatchId = nextDispatchId++
        pendingDispatches[dispatchId] = PendingDispatch(session, operation, index, request, finalize)
        chains[operation.scopeId]?.stages?.add(dispatchId)
        engine.dispatchRpc(interceptor.callbackId, dispatchId, operation.method, operation.account, tl.mintWireForScope(request, operation.scopeId))
    }

    private fun collapseChain(scopeId: Long, reasonWire: String): RpcChain? {
        val budget = chains.remove(scopeId) ?: return null
        budget.deadline.cancel()
        for (i in budget.stages.lastIndex downTo 0) {
            val dispatchId = budget.stages[i]
            val pending = pendingDispatches.remove(dispatchId) ?: continue
            pending.session.takeIf { it.isCurrent() }?.engine?.abandonDispatch(dispatchId, reasonWire)
        }
        for (interceptor in budget.chain) interceptor.session.tl.releaseScope(scopeId)
        budget.sent?.cancelled = true
        val sent = budget.sent?.request?.takeIf { it !== budget.request }
        Utilities.stageQueue.postRunnable {
            releaseUnowned(budget.request)
            releaseUnowned(sent)
        }
        return budget
    }

    private fun abandonBelow(dispatchId: Long, pending: PendingDispatch, reasonWire: String) {
        val budget = chains[pending.operation.scopeId] ?: return
        val at = budget.stages.indexOf(dispatchId)
        if (at < 0) return
        val below = budget.stages.subList(at + 1, budget.stages.size)
        for (i in below.lastIndex downTo 0) {
            val deeperId = below[i]
            val deeper = pendingDispatches.remove(deeperId) ?: continue
            deeper.session.takeIf { it.isCurrent() }?.engine?.abandonDispatch(deeperId, reasonWire)
        }
        below.clear()
    }

    private fun expireChain(scopeId: Long) {
        var running: PendingDispatch? = null
        val stages = chains[scopeId]?.stages
        if (stages != null) {
            for (i in stages.lastIndex downTo 0) {
                val found = pendingDispatches[stages[i]]
                if (found != null) {
                    running = found
                    break
                }
            }
        }
        val budget = collapseChain(scopeId, TIMEOUT_WIRE) ?: return
        val waitingFor = running?.operation?.chain?.getOrNull(running.index)?.let { " while waiting for interceptRpc callback #${it.callbackId}" }.orEmpty()
        (running?.session?.log ?: PluginLog.HOST).w("rpc", "'${budget.method}' ran past the chain's ${RPC_CHAIN_BUDGET_MS}ms budget$waitingFor")
        val sent = budget.passthrough
        if (sent != null) {
            budget.finalize(sent.response, sent.error, sent.time)
        } else {
            budget.finalize(null, PluginRpcInvoke.syntheticError(TIMEOUT_TEXT), budget.connectionsManager.currentTimeMillis)
        }
    }

    private fun onNext(dispatchId: Long, requestWire: String): String? {
        val pending = pendingDispatches[dispatchId] ?: return PluginWire.encodePluginError("internal", "next(): unknown dispatch")
        val nextRequest = try {
            pending.session.tl.objectFromWire(requestWire)
        } catch (e: Exception) {
            return PluginRpcInvoke.decodeFailureWire("next()", e)
        }
        val nextMethod = TlNames.classNameToTlName(nextRequest.javaClass)
        if (nextMethod != pending.operation.method) {
            return PluginWire.encodePluginError(
                "forbidden",
                "next(): expected a '${pending.operation.method}' request, got '$nextMethod' - rewrite the request's fields rather than replacing it",
            )
        }
        EngineDispatch.scheduler.postRunnable {
            if (pendingDispatches[dispatchId] !== pending) return@postRunnable
            pending.nextStarted = true
            dispatchChain(
                pending.operation,
                pending.index + 1,
                nextRequest,
            ) { response, error, responseTime ->
                pending.responseTime = responseTime
                EngineDispatch.scheduler.postRunnable {
                    if (pendingDispatches[dispatchId] !== pending) return@postRunnable
                    val result = PassthroughResult(response, error, responseTime)
                    pending.nextResult = result
                    if (pending.skipped) {
                        pendingDispatches.remove(dispatchId)
                        pending.finalize(result.response, result.error, result.time)
                        return@postRunnable
                    }
                    val engine = pending.session.takeIf { it.isCurrent() }?.engine ?: return@postRunnable
                    engine.completeNext(dispatchId, PluginRpcInvoke.encodeChainResult(pending.session.tl, response, error, pending.operation.scopeId))
                }
            }
        }
        return null
    }

    private fun onComplete(dispatchId: Long, resultWire: String) {
        val pending = pendingDispatches[dispatchId] ?: return
        val time = completionTime(pending)
        var response: TLObject? = null
        var error: TLRPC.TL_error? = null
        try {
            response = PluginRpcInvoke.decodeTlValueOrError(pending.session.tl, pending.request, resultWire)
        } catch (e: PluginRpcInvoke.TlResultError) {
            error = e.error
        } catch (e: Exception) {
            handleBadMiddlewareResponse(dispatchId, pending, e, time)
            return
        }
        settleStage(dispatchId, pending) { pending.finalize(response, error, time) }
    }

    private fun handleBadMiddlewareResponse(dispatchId: Long, pending: PendingDispatch, cause: Exception, time: Long) {
        EngineDispatch.scheduler.postRunnable {
            if (pendingDispatches[dispatchId] !== pending) return@postRunnable
            val detail = cause.message ?: cause.toString()
            val strict = pending.operation.chain[pending.index].strict
            pending.session.log.w(
                "rpc",
                "'${pending.operation.method}' returned an invalid TL response; " +
                    (if (strict) "failing the RPC" else "skipping the middleware") + ": $detail",
            )
            if (strict) {
                pendingDispatches.remove(dispatchId)
                abandonBelow(dispatchId, pending, ABANDONED_WIRE)
                pending.finalize(null, PluginRpcInvoke.syntheticError("bad middleware response: $detail"), time)
                return@postRunnable
            }
            val nextResult = pending.nextResult
            if (nextResult != null) {
                pendingDispatches.remove(dispatchId)
                abandonBelow(dispatchId, pending, ABANDONED_WIRE)
                pending.finalize(nextResult.response, nextResult.error, nextResult.time)
            } else if (pending.nextStarted) {
                pending.skipped = true
            } else {
                pendingDispatches.remove(dispatchId)
                dispatchChain(
                    pending.operation,
                    pending.index + 1,
                    pending.request,
                    pending.finalize,
                )
            }
        }
    }

    private fun settleStage(dispatchId: Long, pending: PendingDispatch, settle: () -> Unit) {
        EngineDispatch.scheduler.postRunnable {
            if (pendingDispatches.remove(dispatchId) !== pending) return@postRunnable
            abandonBelow(dispatchId, pending, ABANDONED_WIRE)
            settle()
        }
    }

    private fun completionTime(pending: PendingDispatch): Long =
        if (pending.responseTime != 0L) pending.responseTime else pending.operation.connectionsManager.currentTimeMillis

    private fun sendPassthrough(
        connectionsManager: ConnectionsManager,
        account: Int,
        sent: SentRequest,
        params: OriginalParams,
        guid: Int,
        optimisticMessages: PluginRpcMedia.OptimisticMessages?,
        original: TLObject,
        finalize: (TLObject?, TLRPC.TL_error?, Long) -> Unit,
    ) {
        optimisticMessages?.let { PluginRpcMedia.syncOptimisticMessages(sent.request, it, it.messages) }
        markBypassed(sent.request)
        // entiny: stock frees request buffers after serialization, gutting views held across await next()
        sent.request.disableFree = true
        Utilities.stageQueue.postRunnable {
            if (sent.cancelled) {
                EngineDispatch.scheduler.postRunnable { endBypassLease(sent) }
                return@postRunnable
            }
            sent.reachedNative = true
            connectionsManager.sendRequestInternal(
                sent.request as TLMethod<*>,
                null,
                RequestDelegateTimestamp { response, error, responseTime ->
                    response?.disableFree = true
                    EngineDispatch.scheduler.postRunnable { finalize(response, error, responseTime) }
                },
                params.onQuickAck,
                params.onWriteToSocket,
                params.flags,
                params.datacenterId,
                params.connectionType,
                params.immediate,
                params.requestToken,
            )
            if (guid != 0) ConnectionsManager.native_bindRequestToGuid(account, params.requestToken, guid)
            PluginCompose.onSent(original)
        }
    }

    internal fun releaseUnowned(response: TLObject?) {
        if (response == null) return
        response.disableFree = false
        response.freeResources()
    }

    private fun freeChainResponse(response: TLObject?, owned: TLObject?) {
        releaseUnowned(owned)
        if (response === owned || response == null) return
        if (!response.disableFree) response.freeResources()
    }
}
