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
        ctx.startActivity(new Intent().setClassName(ctx, "org.telegram.ui.LaunchActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(3500);
        progress("init");
        FutureTask<Object> init = new FutureTask<>(() ->
            type("ApplicationLoader").getMethod("postInitApplication").invoke(null));
        main.post(init);
        init.get(40, TimeUnit.SECONDS);
        Class<?> user = type("UserConfig");
        for(int i=0;i<2;i++) login(i,3-i);
        progress("authenticated");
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
        progress("serverLength"+length);
        if(i==0 && length==5)throw new UnsupportedOperationException();
        check(length==6||length==5);
        progress("signin"+i);
        r=obj("TLMethod_auth_signIn");
        put(r,"phone_number",phone);put(r,"phone_code_hash",hash);
        put(r,"phone_code",String.valueOf(dc*(length==6?111111:11111)));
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
    public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "PASS authenticated\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            main.removeCallbacks(pulse);
            while (t.getCause()!=null) t=t.getCause();
            result.putString("stream", "FAIL phase=" + phase + " error=" + t.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
