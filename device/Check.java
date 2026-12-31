package test.sender;
import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
import java.lang.reflect.*;

public class Check extends Instrumentation {
    private final Handler main = new Handler(Looper.getMainLooper());
    private long previous, worst;
    private void progress(String s) {
        phase = s;
        Bundle b = new Bundle();
        b.putString("stream", "STEP " + s + "\n");
        sendStatus(0, b);
    }
    private String phase = "launch";
    private final Runnable pulse = new Runnable() {
        public void run() {
            long now = SystemClock.uptimeMillis();
            if (previous != 0) worst = Math.max(worst, now - previous);
            previous = now;
            main.postDelayed(this, 50);
        }
    };
    public void onCreate(Bundle b) { super.onCreate(b); start(); }
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("org.telegram.messenger." + name);
    }
    private void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    private void drain(Object queue) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        queue.getClass().getMethod("postRunnable", Runnable.class).invoke(queue, (Runnable)done::countDown);
        check(done.await(20, TimeUnit.SECONDS));
    }
    private void exercise() throws Exception {
        Context ctx = getTargetContext();
        progress("launch");
        ((Application)ctx.getApplicationContext()).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks(){
            public void onActivityResumed(Activity a){screen=a;}
            public void onActivityStarted(Activity a){}
            public void onActivityPaused(Activity a){}
            public void onActivityStopped(Activity a){}
            public void onActivityCreated(Activity a,Bundle b){}
            public void onActivitySaveInstanceState(Activity a,Bundle b){}
            public void onActivityDestroyed(Activity a){}
        });
        ctx.startActivity(new Intent().setClassName(ctx, "org.telegram.ui.LaunchActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(3500);
        progress("init");check(screen!=null);
        FutureTask<Object> init = new FutureTask<>(() ->
            type("ApplicationLoader").getMethod("postInitApplication").invoke(null));
        main.post(init);
        init.get(40, TimeUnit.SECONDS);
        Class<?> user = type("UserConfig");
        try {login(0,1);} catch(Exception e){progress("sandbox_login_failed");uid=1234;flag("ALLOW_FORWARD_RESTRICTED",true);video(0);throw e;}
        progress("authenticated");
        uid=(Long)get(users[0],"id");
        flag("ALLOW_FORWARD_RESTRICTED",true);
        receipts();
        for(int i=0;i<3;i++)video(i);
        progress("all_verified");
    }
    Class<?> cls(String s)throws Exception{return getTargetContext().getClassLoader().loadClass(s);}
    Object obj(String name)throws Exception{return cls("org.telegram.tlgen."+name).newInstance();}
    Object get(Object o,String k)throws Exception{return o.getClass().getField(k).get(o);}
    void put(Object o,String k,Object v)throws Exception{o.getClass().getField(k).set(o,v);}
    Object[] managers=new Object[2],users=new Object[2];
    Object rpc(int i,Object req,int flags)throws Exception{
        Object cm=managers[i];
        check((Boolean)cm.getClass().getMethod("isTestBackend").invoke(cm));
        Class<?> cb=cls("org.telegram.tgnet.RequestDelegate");
        ArrayBlockingQueue<Object[]> q=new ArrayBlockingQueue<>(1);
        Object fn=Proxy.newProxyInstance(cb.getClassLoader(),new Class[]{cb},(p,m,a)->{if(m.getName().equals("run"))q.offer(a);return null;});
        for(Method m:cm.getClass().getMethods()){
            Class<?>[] t=m.getParameterTypes();
            if(m.getName().equals("sendRequest")&&t.length==3&&t[1]==cb&&t[2]==int.class){
                m.invoke(cm,req,fn,flags);
                Object[] a=q.poll(65,TimeUnit.SECONDS);
                if(a==null)throw new TimeoutException();
                if(a[1]!=null){
                    String err=String.valueOf(get(a[1],"text"));
                    progress(phase+"_"+(err.matches("[A-Z_]{1,60}")?err:"RPCERROR"));
                    throw new IllegalStateException();
                }
                return a[0];
            }
        }
        throw new NoSuchMethodException();
    }
    void login(int i,int dc)throws Exception{
        progress("backend"+i);
        Class<?> c=cls("org.telegram.tgnet.ConnectionsManager");
        Object cm=managers[i]=c.getMethod("getInstance",int.class).invoke(null,i);
        if(!(Boolean)c.getMethod("isTestBackend").invoke(cm))c.getMethod("switchBackend",boolean.class).invoke(cm,false);
        Thread.sleep(2500);
        check((Boolean)c.getMethod("isTestBackend").invoke(cm));
        c.getMethod("setAppPaused",boolean.class,boolean.class).invoke(cm,false,false);
        progress("initialDC"+noarg(cm,"getCurrentDatacenterId"));
        String phone="99966"+dc+String.format(java.util.Locale.US,"%04d",new java.security.SecureRandom().nextInt(10000));
        progress("sendcode"+i);
        Object r=obj("TLMethod_auth_sendCode");
        put(r,"phone_number",phone);
        put(r,"api_id",type("BuildVars").getField("APP_ID").get(null));
        put(r,"api_hash",type("BuildVars").getField("APP_HASH").get(null));
        put(r,"settings",obj("TLGen_CodeSettings"));
        Object sent=rpc(i,r,27);
        String hash=(String)get(sent,"phone_code_hash");
        int length=(Integer)get(get(sent,"type"),"length");
        progress("serverLength"+length+"_"+get(sent,"type").getClass().getSimpleName());
        
        check(length==5);
        progress("signin_DC"+noarg(cm,"getCurrentDatacenterId"));
        r=obj("TLMethod_auth_signIn");
        put(r,"phone_number",phone);put(r,"phone_code_hash",hash);
        put(r,"phone_code",String.valueOf(dc*11111));
        put(r,"auto_code_entry",false);
        Object resp=rpc(i,r,10);
        progress("fresh"+i);
        check(resp.getClass().getSimpleName().endsWith("SignUpRequired"));
        progress("signup"+i);
        r=obj("TLMethod_auth_signUp");
        put(r,"phone_number",phone);put(r,"phone_code_hash",hash);
        put(r,"first_name","Test");put(r,"last_name","Slot"+i);
        Object u=users[i]=get(rpc(i,r,10),"user");
        c.getMethod("setUserId",long.class).invoke(cm,get(u,"id"));
        Class<?> uc=type("UserConfig");
        Object slot=uc.getMethod("getInstance",int.class).invoke(null,i);
        uc.getMethod("setCurrentUser",cls("org.telegram.tlgen.TLGen_User")).invoke(slot,u);
        check((Boolean)uc.getMethod("isClientActivated").invoke(slot));
        progress("active"+i);
    }
    String stage;
    volatile Activity screen;
    Object instance(String name) throws Exception {
        return type(name).getMethod("getInstance",int.class).invoke(null,0);
    }
    Object tl(String name) throws Exception {
        return cls("org.telegram.tgnet.TLRPC$"+name).newInstance();
    }
    void flag(String name,boolean enabled) throws Exception {
        Object item=cls("desu.inugram.InuConfig").getField(name).get(null);
        item.getClass().getMethod("setValue",Object.class).invoke(item,enabled);
        check(Boolean.valueOf(enabled).equals(item.getClass().getMethod("getValue").invoke(item)));
    }
    Object noarg(Object o,String name)throws Exception{
        return o.getClass().getMethod(name).invoke(o);
    }
    long uid;
    Object storage,queue;
    int pending(long id)throws Exception{
        FutureTask<Integer> query=new FutureTask<>(()->{
            Object db=noarg(storage,"getDatabase");
            return (Integer)db.getClass().getMethod("executeInt",String.class,Object[].class)
              .invoke(db,"SELECT count(*) FROM pending_tasks WHERE id="+id,new Object[0]);
        });
        queue.getClass().getMethod("postRunnable",Runnable.class).invoke(queue,query);
        return query.get(15,TimeUnit.SECONDS);
    }
    void receipts()throws Exception{
        progress("receipt_settings");
        flag("SAVE_VIEW_ONCE_MEDIA",true);
        flag("ONE_TIME_PEEK",true);
        Class<?> helper=cls("desu.inugram.helpers.security.SelfDestructHelper");
        check((Boolean)helper.getMethod("shouldSkipViewed",long.class).invoke(null,uid));
        storage=instance("MessagesStorage");
        queue=noarg(storage,"getStorageQueue");
        Class<?> buf=cls("org.telegram.tgnet.NativeByteBuffer");
        long[] ids=new long[2];
        for(int i=0;i<2;i++){
            progress("queue"+i);
            Object data=buf.getConstructor(int.class).newInstance(20);
            Method write=buf.getMethod("writeInt32",int.class);
            write.invoke(data,i==0?101:23);
            buf.getMethod("writeInt64",long.class).invoke(data,uid);
            write.invoke(data,170001+i);
            write.invoke(data,20);
            ids[i]=(Long)storage.getClass().getMethod("createPendingTask",buf).invoke(storage,data);
            check(ids[i]!=0 && pending(ids[i])==1);
        }
        Method load=storage.getClass().getDeclaredMethod("loadPendingTasks");
        load.setAccessible(true);
        progress("replay_on");
        load.invoke(storage);
        drain(queue);
        FutureTask<Boolean> barrier=new FutureTask<>(()->true);main.post(barrier);barrier.get(15,TimeUnit.SECONDS);
        Thread.sleep(5000);
        for(long id:ids)check(pending(id)==1);
        progress("both_retained");
        flag("ONE_TIME_PEEK",false);
        check(!(Boolean)helper.getMethod("shouldSkipViewed",long.class).invoke(null,uid));
        progress("replay_off");
        load.invoke(storage);
        for(int i=0;i<45;i++){
            if(pending(ids[0])==0 && pending(ids[1])==0){progress("both_removed");return;}
            Thread.sleep(1000);
        }
        throw new TimeoutException();
    }
    Object doc(long id,int width,int size)throws Exception{
        Object d=tl("TL_document");
        put(d,"id",id);put(d,"dc_id",2);put(d,"size",(long)size);
        put(d,"mime_type","video/mp4");put(d,"file_reference",new byte[0]);
        Object attr=tl("TL_documentAttributeVideo");
        put(attr,"w",width);put(attr,"h",width/2);
        ((java.util.List)get(d,"attributes")).add(attr);
        Object filename=tl("TL_documentAttributeFilename");
        put(filename,"file_name","quality_"+id+".mp4");
        ((java.util.List)get(d,"attributes")).add(filename);
        return d;
    }
    java.io.File path(Object doc)throws Exception{
        Object loader=instance("FileLoader");
        return (java.io.File)loader.getClass().getMethod("getPathToAttach",cls("org.telegram.tgnet.TLObject"),String.class,boolean.class,boolean.class)
                .invoke(loader,doc,null,false,true);
    }
    byte[] read(java.io.InputStream in)throws Exception{
        try(java.io.InputStream input=in; java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
            byte[] b=new byte[8192];int n;while((n=input.read(b))>0)out.write(b,0,n);
            return out.toByteArray();
        }
    }
    void video(int test)throws Exception{
        progress("video_fixture"+test);
        byte[] clip=read(getContext().getAssets().open("clip.mp4"));
        long id=800000000000L+test*100;
        Object orig=doc(id,640,clip.length),high=doc(id+1,1280,clip.length+1000),low=doc(id+2,320,clip.length);
        Object media=tl("TL_messageMediaDocument");
        put(media,"document",orig);
        java.util.List alts=(java.util.List)get(media,"alt_documents");
        alts.add(high);alts.add(low);
        Object message=tl("TL_message");
        put(message,"id",7000+test);put(message,"message","");put(message,"media",media);
        put(message,"date",(int)(System.currentTimeMillis()/1000));
        put(message,"noforwards",true);
        Object peer=obj("TLGen_Peer_peerUser");put(peer,"user_id",uid);
        put(message,"peer_id",peer);put(message,"from_id",peer);
        Object mo=type("MessageObject").getConstructor(int.class,cls("org.telegram.tgnet.TLRPC$Message"),boolean.class,boolean.class)
          .newInstance(0,message,false,false);
        check((Boolean)noarg(mo,"isVideo"));
        progress("cache"+test);
        java.io.File cached=path(test==1?orig:low);
        cached.getParentFile().mkdirs();
        java.nio.file.Files.write(cached.toPath(),clip);
        if(test==2)put(mo,"qualityToSave",low);
        check(!path(high).exists());
        progress("save"+test);
        java.util.ArrayList<Object> messages=new java.util.ArrayList<>();messages.add(mo);
        Class<?> cb=type("MessagesStorage$IntCallback");
        ArrayBlockingQueue<Integer> saved=new ArrayBlockingQueue<>(1);
        Object fn=Proxy.newProxyInstance(cb.getClassLoader(),new Class[]{cb},(p,m,a)->{
            if(m.getName().equals("run"))saved.offer((Integer)a[0]);return null;});
        Object account=instance("AccountInstance");
        FutureTask<Object> start=new FutureTask<>(()->type("MediaController")
            .getMethod("inu_saveFilesFromMessages",Context.class,type("AccountInstance"),java.util.ArrayList.class,int.class,cb)
            .invoke(null,screen,account,messages,1,fn));
        main.post(start);start.get(15,TimeUnit.SECONDS);
        check(Integer.valueOf(1).equals(saved.poll(25,TimeUnit.SECONDS)));
        progress("compare"+test);
        android.net.Uri collection=android.provider.MediaStore.Video.Media.getContentUri("external_primary");
        ContentResolver cr=getTargetContext().getContentResolver();
        try(android.database.Cursor c=cr.query(collection,new String[]{"_id"},"_display_name LIKE ?",new String[]{"quality_"+id/100+"%"}, "_id DESC")){
            check(c!=null&&c.moveToFirst());
            android.net.Uri u=ContentUris.withAppendedId(collection,c.getLong(0));
            check(java.util.Arrays.equals(clip,read(cr.openInputStream(u))));
            cr.delete(u,null,null);
        }
        check(!path(high).exists());
        cached.delete();
        progress("saved_verified"+test);
    }
    public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "PASS authenticated\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            main.removeCallbacks(pulse);
            while (t.getCause()!=null) t=t.getCause();
            for(StackTraceElement el:t.getStackTrace())if(el.getClassName().equals("test.sender.Check")){progress(phase+"_line"+el.getLineNumber());break;}
            result.putString("stream", "FAIL phase=" + phase + " error=" + t.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
