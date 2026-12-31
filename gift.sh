set -eu
mkdir -p device
cat >device/Check.java <<'JAVA'
package test.sender;
import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.reflect.*;
public class Check extends Instrumentation {
 public void onCreate(Bundle b){super.onCreate(b);start();}
 Class<?> cls(String s)throws Exception{return getTargetContext().getClassLoader().loadClass("org.telegram."+s);}
 Object get(Object o,String k)throws Exception{Field f=o.getClass().getDeclaredField(k);f.setAccessible(true);return f.get(o);}
 void log(String s){android.util.Log.i("GiftTest",s);Bundle b=new Bundle();b.putString("stream","PROBE "+s+"\n");sendStatus(0,b);}
 String number="661"+(1000+new java.security.SecureRandom().nextInt(9000));boolean debug=false,submitted=false,verified=false,registered=false,opened=false;int age=0,after=0;
 String last="";
 void tick(){
 try{
 Object f=cls("ui.LaunchActivity").getMethod("getLastFragment").invoke(null);
 if(f==null)return;
 String name=f.getClass().getSimpleName();
 Object conn=f.getClass().getMethod("getConnectionsManager").invoke(f);
 boolean test=(boolean)conn.getClass().getMethod("isTestBackend").invoke(conn);
 String msg=name+" test="+test;
 if(name.equals("LoginActivity")){
 int view=(int)get(f,"currentViewNum");
 msg+=" page="+view;
 Object step=((Object[])get(f,"views"))[view];
 if(test && view==0 && !debug){
 cls("messenger.BuildVars").getField("DEBUG_VERSION").setBoolean(null,true);
 debug=true;log("Telegram test backend selected, enabling debug test country support");
 }
 if(test && view==0 && !submitted && ++age>7){
 submitted=true;
 ((android.widget.EditText)get(step,"codeField")).setText("999");
 ((android.widget.EditText)get(step,"phoneField")).setText(number);
 Field confirm=step.getClass().getDeclaredField("confirmedNumber");confirm.setAccessible(true);confirm.setBoolean(step,true);
 step.getClass().getMethod("onNextPressed",String.class).invoke(step,(Object)null);
 log("submitted test number");
 }
 if(test && (view==2 || view==1) && !verified && ++after>2){
 if(!("999"+number).equals(get(step,"requestPhone"))){throw new IllegalArgumentException("number mismatch");} int len=java.lang.reflect.Array.getLength(get(get(step,"codeFieldContainer"),"codeField"));log("test code length "+len);if(len!=5 && len!=6)return;verified=true;step.getClass().getMethod("onNextPressed",String.class).invoke(step,len==6?"111111":"11111");log("test code entered");
 }
 if(test && view==5 && !registered){
 registered=true;((android.widget.EditText)get(step,"firstNameField")).setText("VisualTest");
 step.getClass().getMethod("onNextPressed",String.class).invoke(step,(Object)null);log("test registration requested");
 }
 }else if(test && verified){
 if(!opened && ++after>12){
 opened=true;f.getClass().getMethod("presentFragment",cls("ui.ActionBar.BaseFragment")).invoke(f,cls("ui.SettingsActivity").newInstance());
 }
 Object mc=f.getClass().getMethod("getMessagesController").invoke(f);
 Object cfg=mc.getClass().getField("config").get(mc);
 Object flag=cfg.getClass().getField("stargiftsMergedResaleEnabled").get(cfg);
 msg+=" market="+cls("utils.server.config.ConfigBoolean").getMethod("get").invoke(flag);
 }
 if(!msg.equals(last)){last=msg;log(msg);}
 }catch(Throwable e){if(!last.equals(e.getClass().getName())){last=e.getClass().getName();log(last);}}
 }
 public void onStart(){
 Intent i=getTargetContext().getPackageManager().getLaunchIntentForPackage(getTargetContext().getPackageName());
 i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);getTargetContext().startActivity(i);log("launched");
 for(int j=0;j<320;j++){runOnMainSync(this::tick);SystemClock.sleep(900);}
 finish(0,new Bundle());
 }
}
JAVA
set -eu
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
JAR=$(ls "$ANDROID_HOME"/platforms/*/android.jar|sort -V|tail -1)
mkdir -p tmp/classes tmp/dex
(cd tmp
cat >AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.sender">
<uses-sdk android:minSdkVersion="29" android:targetSdkVersion="31"/>
<application android:hasCode="true"/>
<instrumentation android:name="test.sender.Check" android:targetPackage="ua.entaytion.entinygram"/>
</manifest>
XML
javac -source 8 -target 8 -cp "$JAR" -d classes ../device/Check.java
d8 --lib "$JAR" --min-api 29 --output dex classes/test/sender/*.class
aapt2 link -I "$JAR" --manifest AndroidManifest.xml -o check.apk
zip -j check.apk dex/classes.dex
keytool -genkeypair -keystore debug.jks -storepass android -keypass android -alias debug -dname CN=Emulator -keyalg RSA
for file in check.apk ../app.apk; do
  if test -f "$file"; then
    apksigner sign --ks debug.jks --ks-pass pass:android "$file"
    apksigner verify "$file"
  fi
done
)
adb install -g --no-incremental app.apk
adb install tmp/check.apk
adb shell am instrument -w test.sender/.Check >device.log 2>&1 &
trap 'adb logcat -d -s GiftTest:I | tail -25; grep -Eo "PROBE [A-Za-z0-9 =,.]+|INSTRUMENTATION_FAILED|Process crashed" device.log || true' EXIT
sleep 5
python3 -u <<'PY'
import subprocess as sp,re,time,xml.etree.ElementTree as ET,secrets
def shell(*a):
 return sp.check_output(['adb','shell',*map(str,a)],timeout=25)
def screen(wait=2):
 time.sleep(wait)
 for _ in range(4):
  try:
   shell('uiautomator','dump','/sdcard/page.xml')
   root=ET.fromstring(shell('cat','/sdcard/page.xml'))
   break
  except Exception:time.sleep(1)
 else:raise RuntimeError('dump')
 global nodes
 nodes=[]
 for n in root.iter('node'):
  d=n.attrib
  x,y,r,b=map(int,re.findall(r'\d+',d['bounds']))
  label=(d['text'] or d['content-desc']).strip()
  nodes.append((label,(x+r)//2,(y+b)//2,d['class'],d['checked']))
 print('PROBE',[(re.sub(r'\d','*',s)[:36],x,y,c.split('.')[-1],v) for s,x,y,c,v in nodes if s or 'EditText' in c][-20:] if not private else [s for s,*_ in nodes if re.fullmatch('(?i)gift market|send a gift|settings|.*test server.*|.*phone number.*|.*your name.*|invalid country code|enter code|.*code via.*|.*sent.*code.*|.*phone.*invalid.*|.*too many.*|.*network.*|.*banned.*|.*error.*|.*password.*|.*terms of service.*|.*Telegram.*|.*Next.*|.*continue.*|.*confirm.*|.*profile.*|.*contacts.*|.*chats.*|.*allow.*|.*messages.*|.*start messaging.*|.*log in.*|.*wrong.*|.*connecting.*|.*updating.*|.*register.*|.*sign up.*|.*agree.*',s) and not re.search(r'\d',s)])
def find(p):
 return next((n for n in nodes if re.search(p,n[0],re.I)),None)
def tap(n):
 assert n
 shell('input','tap',n[1],n[2])
def click(p):tap(find(p))
private=False
screen(6)
if find('start messaging|start chatting'):
 click('start messaging|start chatting')
 screen()
for _ in range(7):
 if find("don.t allow|deny|not now|continue|while using"):click("don.t allow|deny|not now|continue|while using");screen()
 else:break

assert find("test backend")
backend=find("test backend")
if backend[4]!='true':tap(backend)
screen()
assert find('test backend')[4]=='true'
private=True
for i in range(7):
 screen(4)
 if find('send a gift|telegram premium|chat settings|data and storage'):break
 if find('^allow$|^continue$|^not now$|^skip$'):click('^allow$|^continue$|^not now$|^skip$')
if find('wrong code|enter code'):raise RuntimeError('Test code not accepted')
def scroll(p):
 for i in range(7):
  if find(p):return find(p)
  shell('input','swipe',width//2,int(height*.78),width//2,int(height*.32),450)
  screen(1)
width,height=map(int,re.findall(rb'\d+',shell('wm','size'))[-2:])
if find('^my profile$|^profile$') and not find('^settings$'):click('^my profile$|^profile$');screen()
if not find('^settings$') and find('navigation menu|open menu'):click('navigation menu|open menu');screen()
if find('^settings$'):click('^settings$');screen()
def market(expected,phase):
 send=scroll('send a gift')
 assert send, 'no adjacent row'
 gift=find('gift market')
 print('PROBE',phase,'visible',bool(gift),'send',bool(send))
 assert bool(gift)==expected
 assert 'ua.entaytion.entinygram' in shell('dumpsys','window').decode()
 if gift or not expected:
  import io,base64
  from PIL import Image
  im=Image.open(io.BytesIO(sp.check_output(['adb','exec-out','screencap','-p'])))
  y=send[2]
  out=io.BytesIO()
  im.crop((0,max(0,y-76),width,y+21)).convert('RGB').save(out,'JPEG',quality=78)
  print('ROWIMG',base64.b64encode(out.getvalue()).decode())
market(True,'before')
for label,visible in [('hidden',False),('restored',True)]:
 shell('am','start','-a','android.intent.action.VIEW','-d','tg://entinySettings/profile-settings-rows-order','ua.entaytion.entinygram')
 screen(3)
 row=scroll('gift market')
 assert row
 shell('input','tap',width-35,row[2])
 screen()
 shell('input','keyevent',4)
 screen()
 market(visible,label)
PY