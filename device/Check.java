package test.sender;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.*;

public class Check extends Instrumentation {
 static final String M="org.telegram.messenger.", T="org.telegram.tgnet.", L=T+"TLRPC$", U="org.telegram.ui.", H="desu.inugram.helpers.accounts.ChatSenders";
 ClassLoader cl;
 boolean live;
 Object[] users=new Object[2], groups=new Object[2];
 long groupId;
 Activity app;
 Object original;
 ViewGroup popupList; int[] point=new int[2];
 @Override public void onCreate(Bundle b){super.onCreate(b); live="live".equals(b.getString("mode"));start();}
 void log(String s){Bundle b=new Bundle();b.putString("stream",s+"\n");sendStatus(0,b);}
 void require(boolean value,String what){if(!value)throw new AssertionError(what);}
 Class<?> cls(String s)throws Exception{return cl.loadClass(s);}
 Object make(String n)throws Exception{return cls(L+n).getConstructor().newInstance();}
 Object get(Object o,String n)throws Exception{return (o instanceof Class?(Class)o:o.getClass()).getField(n).get(o);}
 Object hidden(Object o,String n)throws Exception{Class<?> k=o.getClass(); Field f; while(true){try{f=k.getDeclaredField(n);break;}catch(NoSuchFieldException e){k=k.getSuperclass();if(k==null)throw e;}}f.setAccessible(true);return f.get(o);}
 void set(Object o,String n,Object value)throws Exception{o.getClass().getField(n).set(o,value);}
 Object invoke(Object o,String name,Object... p)throws Exception{
   Class<?> c=o instanceof Class?(Class)o:o.getClass();
   for(Method m:c.getMethods())if(m.getName().equals(name)&&m.getParameterCount()==p.length){
     try{return m.invoke(o instanceof Class?null:o,p);}catch(IllegalArgumentException ignored){}
   }
   throw new NoSuchMethodException(c.getName()+"."+name);
 }
 Object ui(Callable<Object> c)throws Exception{FutureTask<Object> f=new FutureTask<>(c);runOnMainSync(f);return f.get();}
 Object instance(String s,int a)throws Exception{return invoke(cls(s),"getInstance",a);}
 Object mc(int a)throws Exception{return instance(M+"MessagesController",a);}
 Object uc(int a)throws Exception{return instance(M+"UserConfig",a);}
 Object conn(int a)throws Exception{return instance(T+"ConnectionsManager",a);}
 void flag(String n,boolean v)throws Exception{invoke(get(cls("desu.inugram.InuConfig"),n),"setValue",v);}
 Object rpc(int a,Object req,boolean auth)throws Exception{
    require(live && (boolean)invoke(conn(a),"isTestBackend"),"not a test server");
    Object[] val=new Object[2];CountDownLatch latch=new CountDownLatch(1);
    Object cb=java.lang.reflect.Proxy.newProxyInstance(cl,new Class[]{cls(T+"RequestDelegate")},(o,m,p)->{
       if(m.getName().equals("run")){val[0]=p[0];val[1]=p[1];latch.countDown();}return null;
    });
    Class<?> c=cls(T+"ConnectionsManager");
    int flags=(int)get(c,"RequestFlagFailOnServerErrors");
    if(auth)flags|=(int)get(c,"RequestFlagWithoutLogin")|(int)get(c,"RequestFlagTryDifferentDc")|(int)get(c,"RequestFlagEnableUnauthorized");
    invoke(conn(a),"sendRequest",req,cb,flags);
    if(!latch.await(55,TimeUnit.SECONDS))throw new Exception("Test DC timed out: "+req.getClass().getSimpleName());
    if(val[1]!=null)throw new Exception("Test DC "+req.getClass().getSimpleName()+" "+get(val[1],"text"));
    return val[0];
 }
 Object login(int a)throws Exception{
    String phone="999661"+(1000+new java.security.SecureRandom().nextInt(9000));
    Object req=make("TL_auth_sendCode");
    set(req,"api_id",get(cls(M+"BuildVars"),"APP_ID"));set(req,"api_hash",get(cls(M+"BuildVars"),"APP_HASH"));
    set(req,"phone_number",phone);set(req,"settings",make("TL_codeSettings"));
    Object code=rpc(a,req,true);
    Object type=get(code,"type");log("Test DC response "+type.getClass().getSimpleName()+" length "+get(type,"length"));
    String hash=(String)get(code,"phone_code_hash");
    Object auth=make("TL_auth_signIn");set(auth,"phone_number",phone);set(auth,"phone_code_hash",hash);
    set(auth,"flags",1);set(auth,"phone_code","11111");
    Object res=rpc(a,auth,true);
    require(res.getClass().getSimpleName().equals("TL_auth_authorizationSignUpRequired"),"test number already registered; no existing session used");
    Object signup=make("TL_auth_signUp");set(signup,"phone_number",phone);set(signup,"phone_code_hash",hash);
    set(signup,"first_name","Sender "+a);set(signup,"last_name","Test");set(signup,"no_joined_notifications",true);
    return get(rpc(a,signup,true),"user");
 }
 void provision(int a)throws Exception{
   ui(()->{require(!(boolean)invoke(uc(a),"isClientActivated"),"requires clean emulator");
     if(!(boolean)invoke(conn(a),"isTestBackend"))invoke(conn(a),"switchBackend",false);
     invoke(conn(a),"setAppPaused",false,false);return null;});
   Thread.sleep(1800);
   require((boolean)invoke(conn(a),"isTestBackend"),"backend switch failed");
   if(live)users[a]=login(a);
   else {Object u=make("TL_user");set(u,"id",870000001L+a);set(u,"self",true);set(u,"first_name","Sender "+a);set(u,"flags",2);users[a]=u;}
   ui(()->{Object u=users[a];invoke(conn(a),"setUserId",get(u,"id"));invoke(uc(a),"setCurrentUser",u);
     invoke(uc(a),"saveConfig",true);invoke(mc(a),"putUser",u,false);return null;});
   log("Prepared "+(live?"test DC":"isolated local")+" slot "+a);
 }
 void group()throws Exception{
    if(live){
      Object req=make("TL_channels_createChannel");set(req,"title","Sender QA");set(req,"about","Disposable integration test");set(req,"megagroup",true);
      Object created=rpc(0,req,false);groups[0]=((List)get(created,"chats")).get(0);
      groupId=(long)get(groups[0],"id");
      ui(()->invoke(mc(0),"putChat",groups[0],false));
      Object invite=make("TL_messages_exportChatInvite");set(invite,"peer",invoke(mc(0),"getInputPeer",-groupId));
      String url=(String)get(rpc(0,invite,false),"link");
      Object join=make("TL_messages_importChatInvite");set(join,"hash",url.substring(url.lastIndexOf('/')+1).replace("+",""));
      Object updates=get(rpc(1,join,false),"updates");
      groups[1]=((List)get(updates,"chats")).get(0);
      require(get(groups[1],"id").equals(groupId),"wrong group");
    }else{
      groupId=870000101L;
      for(int a=0;a<2;a++){
        Object g=make("TL_channel");set(g,"id",groupId);set(g,"title","Sender QA");
        set(g,"access_hash",8888L+a);set(g,"megagroup",true);set(g,"flags",256|8192);
        set(g,"photo",make("TL_chatPhotoEmpty"));set(g,"default_banned_rights",make("TL_chatBannedRights"));groups[a]=g;
      }
    }
    ui(()->{for(int a=0;a<2;a++)invoke(mc(a),"putChat",groups[a],false);return null;});
 }
 Object last()throws Exception{return invoke(cls(U+"LaunchActivity"),"getLastFragment");}
 Object menu(Object owner)throws Exception{return invoke(cls(H),"choices",owner,null);}
 int size(Object o)throws Exception{return o==null?0:((List)get(o,"peers")).size();}
 Object enter(Object owner)throws Exception{return invoke(owner,"getChatActivityEnterView");}
 void open()throws Exception{
    Intent launch=new Intent().setClassName(getTargetContext(),U+"LaunchActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    app=startActivitySync(launch);Thread.sleep(3500);
    ui(()->{Bundle args=new Bundle();args.putLong("chat_id",groupId);
       original=cls(U+"ChatActivity").getConstructor(Bundle.class).newInstance(args);
       invoke(original,"setCurrentAccount",0);invoke(app,"presentFragment",original);return null;});
    Thread.sleep(2100);
    ui(()->{require(last()==original,"chat not active");flag("LINKED_CHATS",false);
       flag("MULTI_ACCOUNT_SEND_AS",false);require(menu(original)==null,"not opt in");
       flag("MULTI_ACCOUNT_SEND_AS",true);flag("RESTORE_SENDER",true);
       require(size(menu(original))==2,"two senders missing");
       if(!live){
         set(groups[1],"left",true);require(menu(original)==null,"left peer");set(groups[1],"left",false);
         Object rights=make("TL_chatBannedRights");set(rights,"send_messages",true);set(groups[1],"banned_rights",rights);
         require(menu(original)==null,"banned peer");set(groups[1],"banned_rights",null);
       }
       require(invoke(cls(H),"sender",1,groups[1],null).equals(get(users[1],"id")),"incorrect fallback sender");
       Object e=enter(original);invoke(e,"updateSendAsButton",false,false);
       View button=(View)get(e,"senderSelectView");require(button!=null && button.getVisibility()==0,"no sender button");
       button.performClick();return null;});
    Thread.sleep(1700);
    ui(()->{Object e=enter(original), popup=hidden(e,"senderSelectPopupWindow");
      require(popup!=null,"missing popup");ViewGroup list=(ViewGroup)hidden(popup,"recyclerView");
      Object peers=hidden(popup,"sendAsPeers");
      List rows=(List)get(peers,"peers");int pos=-1;
      for(int i=0;i<rows.size();i++)if(rows.get(i).getClass().getName().endsWith("$AccountRow"))pos=i;
      require(pos>=0,"missing account row");
      View row=(View)invoke(invoke(list,"getLayoutManager"),"findViewByPosition",pos);
      require(row!=null,"sender not laid out");int[] loc=new int[2];popupList=list;row.getLocationOnScreen(loc);int[] offset=new int[2];list.getLocationOnScreen(offset);loc[0]-=offset[0];loc[1]-=offset[1];point[0]=loc[0]+row.getWidth()/2;point[1]=loc[1]+row.getHeight()/2;
      return null;});
 }
 @Override public void onStart(){
  cl=getTargetContext().getClassLoader();
  try{
    ui(()->invoke(cls(M+"ApplicationLoader"),"postInitApplication"));
    provision(0);provision(1);group();open();
    long now=SystemClock.uptimeMillis();
    ui(()->popupList.dispatchTouchEvent(MotionEvent.obtain(now,now,0,point[0],point[1],0)));
    Thread.sleep(80);
    ui(()->popupList.dispatchTouchEvent(MotionEvent.obtain(now,SystemClock.uptimeMillis(),1,point[0],point[1],0)));
    Thread.sleep(2600);
    ui(()->{Object f=last();require((int)invoke(f,"getCurrentAccount")==1,"sender did not change");
       require((long)invoke(f,"getDialogId")==-groupId,"chat mismatch");return null;});
    log("PASS popup + target account + group");
    if(live)verifySend();else{
      Object f=ui(()->last());
      ui(()->{Object e=enter(f);invoke(e,"setFieldText","Offline QA");invoke(e,"sendMessage");return null;});
      Thread.sleep(3200);
      ui(()->{require(last()==f,"early return");android.util.SparseArray dict=((android.util.SparseArray[])get(f,"messagesDict"))[0];
        for(int i=0;i<dict.size();i++){Object m=dict.valueAt(i);Object raw=get(m,"messageOwner");
          if(!"Offline QA".equals(get(raw,"message")))continue;
          require(get(m,"currentAccount").equals(1)&&get(get(raw,"from_id"),"user_id").equals(get(users[1],"id")),"incorrect queued sender");
          invoke(cls(H),"acknowledged",f,dict.keyAt(i),m); return null;}
        throw new AssertionError("no queued message "+dict.size());});
      Thread.sleep(2000);require((boolean)ui(()->last()==original),"return after simulated ACK");log("PASS queued text identity and simulated ACK return");
    }
    finish(Activity.RESULT_OK,new Bundle());
  }catch(Throwable e){while(e.getCause()!=null)e=e.getCause();log("FAIL "+e.getClass().getSimpleName()+" "+e.getMessage());for(StackTraceElement x:e.getStackTrace())log(x.toString());finish(Activity.RESULT_CANCELED,new Bundle());}
 }
 void verifySend()throws Exception{
   String text="Sender test "+System.nanoTime();
   ui(()->{Object e=enter(last());invoke(e,"setFieldText",text);invoke(e,"sendMessage");return null;});
   Thread.sleep(7000);
   Object req=make("TL_messages_getHistory");set(req,"peer",invoke(mc(0),"getInputPeer",-groupId));set(req,"limit",5);
   boolean found=false;
   for(Object msg:(List)get(rpc(0,req,false),"messages")){
     if(text.equals(get(msg,"message"))&&get(get(msg,"from_id"),"user_id").equals(get(users[1],"id")))found=true;
   }
   require(found,"wrong server author");require((boolean)ui(()->last()==original),"auto-return missing");log("PASS live message and auto-return");
 }
}
