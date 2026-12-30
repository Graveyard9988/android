package test.sender;
import android.app.*;
import android.content.*;
import android.content.res.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import java.util.*;

public class Check extends Instrumentation {
 public void onCreate(Bundle b){super.onCreate(b);start();}
 void log(String s){ Bundle b=new Bundle();b.putString("stream",s+"\n");sendStatus(0,b);}
 String get(Context c,String key,Object... a){return c.getString(c.getResources().getIdentifier("Inu"+key,"string","test.sender"),a);}
 int errors=0, draws=0;
 void check(boolean ok,String msg){if(!ok){log("ISSUE "+msg);errors++;}}
 public void onStart(){
  try{
   runOnMainSync(()->{
    for(String lang:"ur ckb ps sw ne tk vi tr kk uz tg bn fil ko ja".split(" ")){
     boolean rtl=Arrays.asList("ur","ckb","ps").contains(lang);
     for(float scale:new float[]{1f,1.3f}){
      Configuration cfg=new Configuration(getTargetContext().getResources().getConfiguration());
      cfg.setLocale(Locale.forLanguageTag(lang));cfg.fontScale=scale;
      Context c=getTargetContext().createConfigurationContext(cfg);
      check((cfg.getLayoutDirection()==1)==rtl,lang+" config");
      check(!get(c,"About").equals("About"),lang+" missing");
      for(int dp:new int[]{280,380}){
       for(String key:"About AccountsSection FullWipe FullWipeConfirm BackupImportSheetCancel SettingsWebLinksInfo PluginGrantUnsafeInvokeRaw PluginGrantUnsafeInvokeRawInfo ChatExportMediaProgress ContactChangeLine PrivacyCheckStatusOk AiAllowInsecure LogsHeapDumpWarning HideSendAsPicker DeleteForBoth GhostPresenceModeInfo AccountSendAs SenderUnavailable DeviceSpoofLoginHint BestStoryPostsInfo TranslateNewGoogleInfo AdvancedGlobalSearchInfo LocalProfilePhotosInfo SearchServerFilters HiddenChatsUnhide HiddenChatsRemovePinConfirm".split(" ")){
        String info=lang+" "+scale+" "+dp+" "+key;
        String s=key.equals("ContactChangeLine")?get(c,key,get(c,"ContactFieldFirstName"),"Alice","Bob"):key.equals("ChatExportMediaProgress")?get(c,key,12,345):key.equals("HiddenChatsRemovePinConfirm")?get(c,key,15):get(c,key);
        TextView v=new TextView(c);
        v.setLayoutDirection(rtl?1:0);v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        v.setTextSize(16);v.setGravity(Gravity.START);v.setText(s.replace("**",""));
        int w=Math.round(c.getResources().getDisplayMetrics().density*dp);
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),0);v.layout(0,0,w,v.getMeasuredHeight());
        Layout layout=v.getLayout();
        check(layout!=null && layout.getLineEnd(layout.getLineCount()-1)==v.length(),info+" clipped");
        for(int i=0;i<layout.getLineCount();i++)check(layout.getLineLeft(i)>=-1 && layout.getLineRight(i)<=w+1,info+" overflow");
        if (rtl && key.equals("ChatExportMediaProgress") && dp==280 && scale==1f) {String coords="";for(int k=0;k<s.length();k++)coords+=Integer.toHexString(s.charAt(k))+"="+(int)layout.getPrimaryHorizontal(k)+" ";log(lang+" ratio x "+coords);}
        if(rtl && key.equals("SettingsWebLinksInfo"))check(layout.getParagraphDirection(0)==-1,info+" URL first");
        if(key.equals("ChatExportMediaProgress") && rtl) {
         int slash=s.indexOf('/');check(slash>0 && layout.getPrimaryHorizontal(slash-1)<layout.getPrimaryHorizontal(slash+2),info+" ratio");
        }
        if(key.equals("ContactChangeLine")){
         int a=s.indexOf("Alice"),b=s.indexOf("Bob");
         if(layout.getLineForOffset(a)==layout.getLineForOffset(b))
           check(layout.getPrimaryHorizontal(a+1)<layout.getPrimaryHorizontal(b+1),info+" contact order");
        }
        Bitmap b=Bitmap.createBitmap(w,v.getHeight(),Bitmap.Config.ARGB_8888);v.draw(new Canvas(b));b.recycle();draws++;
       }
      }
     }
     log("rendered "+lang);
    }
   });
   log("draws="+draws+" errors="+errors);if(errors==0)log("PASS all");
  }catch(Throwable e){log("FAIL "+LogTrace(e));}
  finish(0,new Bundle());
 }
 String LogTrace(Throwable e){return android.util.Log.getStackTraceString(e);}
}
