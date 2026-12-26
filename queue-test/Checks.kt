package desu.inugram.helpers.translate.engine
import org.telegram.messenger.TranslateController
import org.telegram.tgnet.TLRPC
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import desu.inugram.helpers.translate.engine.TranslationQueue.Scope
import desu.inugram.helpers.translate.engine.TranslationQueue.Slot
import desu.inugram.helpers.translate.engine.TranslationQueue.Route
fun main(){
 val done=CountDownLatch(8)
 val p=object:TranslationProvider(){
 override fun translate(t:String,l:String,c:List<String>)=if("<inue" in t)"bad" else "$l-$t"
 }
 val a=Scope(1,1)
 val r=Route(a,p,"ja")
 fun field(t:String)=TLRPC.TL_textWithEntities().apply{text=t}
 val poll=TranslateController.PollText().apply{question=field("question");solution=field("solution");for(i in 1..3)answers.add(TLRPC.TL_pollAnswer().apply{text=field("answer$i"); option=i})}
 TranslateEngine.poll(r,1,poll){
 check(it!!.question!!.text=="ja-question" && it.solution!!.text=="ja-solution")
 check(it.answers.all{v->v.text.text=="ja-answer"+v.option});println("poll PASS");done.countDown()
 }
 TranslateEngine.page(r,1,TLRPC.TL_webPage(),listOf('t' to "a",'d' to "b",'a' to "c",'s' to "d")){
 check(it!!.title=="ja-a"&&it.description=="ja-b"&&it.author=="ja-c"&&it.site_name=="ja-d");println("page PASS");done.countDown()
 }
 for(i in 1..2)for(k in 0..2){
 val scope=Scope(i,1);val route=Route(scope,p,if(i==1)"ja" else "fa")
 val link=TLRPC.Link("https://example.org/$i/$k").apply{length=3}
 TranslationQueue.submit(Slot(scope,1,k),route,"abc",listOf(link),emptyList(),k){v,e->
 check(v!!.text==route.language+"-abc" && e==null && (v.entities.single() as TLRPC.Link).url==link.url)
 println("account=$i kind=$k PASS");done.countDown()}
 }
 check(done.await(120,TimeUnit.SECONDS))
 check(EntityKeeper.validMarkers("<inue1>A</inue1> <inue2>B</inue2>","<inue2>語</inue2> <inue1>日</inue1>"))
 println("reordering PASS")
 check(!EntityKeeper.validMarkers("<inue0><inux0></inue0> abc","<inue0>語</inue0> <inux0>"))
 check(!EntityKeeper.validMarkers("<inue0><inue1>B</inue1></inue0>","<inue0></inue0><inue1>語</inue1>"))
 println("moved vault and nested formatting PASS")
 kotlin.system.exitProcess(0)
}
