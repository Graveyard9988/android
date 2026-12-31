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
 int phase=0;
 void tick(){
 try{
 Object f=cls("ui.LaunchActivity").getMethod("getLastFragment").invoke(null);
 if(f==null)return;
 String name=f.getClass().getSimpleName();
 if(phase==0){
 Object mc=f.getClass().getMethod("getMessagesController").invoke(f);
 Object cfg=mc.getClass().getField("config").get(mc);
 for(String key:new String[]{"stargiftsMergedResaleEnabled","premiumLocked"}){
 Object flag=cfg.getClass().getField(key).get(cfg);
 Field val=flag.getClass().getDeclaredField("value");val.setAccessible(true);val.setBoolean(flag,key.startsWith("star"));
 }
 Object page=cls("ui.SettingsActivity").newInstance();
 f.getClass().getMethod("presentFragment",cls("ui.ActionBar.BaseFragment")).invoke(f,page);
 phase=1; log("offline settings");
 }else if(name.equals("SettingsActivity") && android.provider.Settings.Global.getInt(getTargetContext().getContentResolver(),"gift_editor",0)==phase){
 Object page=getTargetContext().getClassLoader().loadClass("desu.inugram.ui.settings.ProfileSettingsMenuOrderActivity").newInstance();
 f.getClass().getMethod("presentFragment",cls("ui.ActionBar.BaseFragment")).invoke(f,page);
 phase++;log("order editor");
 }
 }catch(Throwable e){if(phase!=-1)log(e.toString());phase=-1;}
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
curl -fsSL https://raw.githubusercontent.com/Graveyard9988/android/55a01bfb73372a97bfdadca160293508c62c83a7/src/fork/helpers/menu/ProfileRowRegistry.kt -o ProfileRowRegistry.kt
cat >Config.kt <<'EOF'
package desu.inugram
import desu.inugram.helpers.menu.*
object InuConfig {
 lateinit var prefs: android.content.SharedPreferences
 @JvmField val PROFILE_SETTINGS_ROWS=ProfileMenuConfig()
 abstract class Item<T>(open var value:T)
}
EOF
cat >Menu.kt <<'EOF'
package desu.inugram.helpers.menu
import desu.inugram.InuConfig
interface MenuOrderItem
interface ProfileRow: MenuOrderItem
class DynamicProfileRow(val settingsId:Int,var label:CharSequence,var iconRes:Int,val ordinal:Int):ProfileRow
data class MenuOrderEntry<I:MenuOrderItem>(val item:I,val enabled:Boolean,val bottom:Boolean=false)
class ProfileMenuConfig:InuConfig.Item<List<MenuOrderEntry<ProfileRow>>>(emptyList())
EOF
kotlinc -cp "$JAR" -d api Config.kt Menu.kt
kotlinc -cp "api:$JAR" -d patch ProfileRowRegistry.kt
d8 --lib "$JAR" --min-api 29 --output dex classes/test/sender/*.class patch/desu/inugram/helpers/menu/*.class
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
adb shell svc wifi disable
adb shell svc data disable
adb shell am instrument -w test.sender/.Check >device.log 2>&1 &
trap 'adb logcat -b crash -d |head -15; adb logcat -d -s GiftTest:I | tail -25; grep -Eo "PROBE [A-Za-z0-9 =,.]+|INSTRUMENTATION_FAILED|Process crashed" device.log || true' EXIT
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
 if nodes:
  import base64
  raw=sp.check_output(['adb','exec-out','screencap','-p'])
  print('CAP',base64.b64encode(raw).decode()[:900000])
def find(p):
 return next((n for n in nodes if re.search(p,n[0],re.I)),None)
def tap(n):
 assert n
 shell('input','tap',n[1],n[2])
def click(p):tap(find(p))
private=False
screen(8)
def scroll(p):
 for i in range(7):
  if find(p) and (p=='reset to default' or find(p)[2]<height-85):return find(p)
  shell('input','swipe',width//2,int(height*.78),width//2,int(height*.32),450)
  screen(1)
width,height=map(int,re.findall(rb'\d+',shell('wm','size'))[-2:])
def market(expected,phase):
 send=scroll('send a gift')
 assert send, 'no adjacent row'
 gift=find('gift market')
 print('PROBE',phase,'visible',bool(gift),'send',bool(send))
 assert bool(gift)==expected
 assert 'ua.entaytion.entinygram' in shell('dumpsys','window').decode()
 if False:
  import io,base64
  from PIL import Image
  im=Image.open(io.BytesIO(sp.check_output(['adb','exec-out','screencap','-p'])))
  y=send[2]
  out=io.BytesIO()
  im.crop((0,max(0,y-76),width,y+21)).convert('RGB').save(out,'JPEG',quality=78)
  print('ROWIMG',base64.b64encode(out.getvalue()).decode())
market(True,'before')
shell('settings','put','global','gift_editor',1)
screen(3)
click('reset to default') if find('reset to default') else tap(scroll('reset to default'))
screen()
shell('input','keyevent',4)
screen()
market(True,'reset')
for label,visible in [('hidden',False),('restored',True)]:
 shell('settings','put','global','gift_editor',2 if not visible else 3)
 screen(3)
 row=scroll('gift market')
 assert row
 shell('input','tap',width-35,row[2])
 screen()
 shell('input','keyevent',4)
 screen()
 market(visible,label)
PY