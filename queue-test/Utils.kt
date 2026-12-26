package desu.inugram.helpers
import org.telegram.tgnet.TLRPC
object InuUtils {fun cloneTLObject(o:Any,f:()->Any):Any=when(o){
 is TLRPC.Bold->TLRPC.Bold()
 is TLRPC.Link->TLRPC.Link(o.url)
 is TLRPC.TL_messageEntityCustomEmoji->TLRPC.TL_messageEntityCustomEmoji()
 else->f()
}}
