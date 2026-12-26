package desu.inugram.helpers.translate.engine
import org.telegram.tgnet.TLRPC
import java.util.concurrent.*
import java.net.*
import java.util.concurrent.atomic.AtomicInteger
fun main(args:Array<String>){
 val title="Новини міста"
 val text="""💩 $title

🚗 Відкриття 25 грудня повідомив Мінтранс рф. Наступна подія.

🔍 Дата 17 листопада 2026 року.

Мапа  •  Блог  •  Написати нам  •  ЗСУHelp  •  Підтримати нас"""
 val entities=mutableListOf<TLRPC.MessageEntity>()
 fun add(s:String,e:TLRPC.MessageEntity){e.offset=text.indexOf(s);check(e.offset>=0);e.length=s.length;entities.add(e)}
 listOf("💩","🚗","🔍").forEach {add(it,TLRPC.TL_messageEntityCustomEmoji().apply{document=it})}
 listOf(title,"25 грудня","Мінтранс рф","17 листопада 2026 року").forEach{add(it,TLRPC.Bold())}
 listOf("Мапа","Блог","Написати нам","ЗСУHelp","Підтримати нас").forEachIndexed{i,t->add(t,TLRPC.Link("https://example.org/$i"))}
 val scope=TranslationQueue.Scope(0,999)
 val count=AtomicInteger()
 val p=object:TranslationProvider(){
 override fun translate(t:String,l:String,c:List<String>):String{
 count.incrementAndGet()
 if(args.isNotEmpty() && t.contains("<inue"))return "破損"
 if(args.firstOrNull()=="partial" && t=="Блог")throw java.io.IOException("503")
 return "テスト"+t
 }}
 val done=CountDownLatch(1)
 TranslationQueue.submit(TranslationQueue.Slot(scope,1,0),TranslationQueue.Route(scope,p,"ja"),text,entities,emptyList(),1){v,e->
 println("calls=$count error=$e")
 checkNotNull(v)
 run {
 println(v.text)
 val spans=v.entities
 println("spans="+spans.map{v.text.substring(it.offset,it.offset+it.length)})
 check(spans.filterIsInstance<TLRPC.Link>().map{it.url}==(0..4).map{"https://example.org/$it"})
 check(spans.filterIsInstance<TLRPC.Bold>().size==4)
 check(spans.filterIsInstance<TLRPC.TL_messageEntityCustomEmoji>().map{it.document}==listOf("💩","🚗","🔍"))
 check(spans.filterIsInstance<TLRPC.TL_messageEntityCustomEmoji>().all{it.document==v.text.substring(it.offset,it.offset+it.length)})
 check(v.text.any{it in 'ぁ'..'ヿ'} && !v.text.contains("<inu"))
 if(args.firstOrNull()=="partial")check(v.text.contains("Блог"))
 println("PASS")
 }
 done.countDown()
 }
 check(done.await(30,TimeUnit.SECONDS));kotlin.system.exitProcess(0)
}
