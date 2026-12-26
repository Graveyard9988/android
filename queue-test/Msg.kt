package org.telegram.messenger
object AndroidUtilities {val q=java.util.concurrent.Executors.newSingleThreadExecutor();fun runOnUIThread(r:Runnable){q.execute(r)}}
object Utilities {fun interface Callback4<A,B,C,D>{fun run(a:A,b:B,c:C?,d:D)}}
object LocaleController {fun getString(i:Int)="error"; fun formatString(i:Int,s:String)=s}
object R {object string {const val TranslationFailedAlert1=1;const val InuTranslateProviderFailed=2}}
object NotificationCenter {const val showBulletin=1;fun getGlobalInstance()=this;fun postNotificationName(vararg x:Any){}}

object TranslateController {class PollText{var question:org.telegram.tgnet.TLRPC.TL_textWithEntities?=null; var solution:org.telegram.tgnet.TLRPC.TL_textWithEntities?=null;val answers=ArrayList<org.telegram.tgnet.TLRPC.TL_pollAnswer>()}}
