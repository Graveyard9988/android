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
        Object[] slots=new Object[2];
        for(int i=0;i<2;i++){
          slots[i]=user.getMethod("getInstance",int.class).invoke(null,i);
          assign(slots[i],810001L+i);
        }
        progress("rules");
        Class<?> gh=cls("desu.inugram.helpers.security.GhostHelper");
        Object helper=gh.getField("INSTANCE").get(null);
        Method set=gh.getMethod("updateOverride",int.class,long.class,int.class,int.class,int.class);
        Method read=gh.getMethod("shouldSuppressRead",long.class,int.class);
        Method live=gh.getMethod("shouldHideLive",long.class,int.class);
        Method secret=gh.getMethod("suppressSecretReceipt",int.class,long.class,int.class);
        for(int i=0;i<2;i++) {
          set.invoke(helper,i,-55L,i+1,i+1,i+1);
          set.invoke(helper,i,810002L,i+1,i+1,i+1);
        }
        for(int i=0;i<2;i++){
          user.getField("selectedAccount").setInt(null,1-i);
          check((Boolean)read.invoke(null,-55L,i)==(i==0));
          check((Boolean)live.invoke(null,-55L,i)==(i==0));
          check((Boolean)secret.invoke(null,i,-55L,Integer.MIN_VALUE)==(i==0));
        }
        progress("relay");
        Class<?> fw=cls("desu.inugram.helpers.chat.CrossAccountForwardHelper");
        Object relay=fw.getField("INSTANCE").get(null);
        config("GHOST_SCHEDULE_SEND",true);
        check((Boolean)fw.getMethod("needsPrivateRelay",int.class,int.class).invoke(relay,0,1));
        config("GHOST_SCHEDULE_SEND",false);
        check(!(Boolean)fw.getMethod("needsPrivateRelay",int.class,int.class).invoke(relay,0,1));
        Method match=fw.getDeclaredMethod("matchRelayed",java.util.List.class,java.util.List.class);
        match.setAccessible(true);
        Object a=photo(1,111), b=photo(2,111), c=photo(3,222);
        check(java.util.Arrays.asList(2).equals(match.invoke(relay,java.util.Arrays.asList(a),java.util.Arrays.asList(b,c))));
        check(match.invoke(relay,java.util.Arrays.asList(a),java.util.Arrays.asList(b,photo(4,111)))==null);
        progress("replace");
        assign(slots[0],810003L);
        check(!(Boolean)read.invoke(null,-55L,0));
        assign(slots[0],810001L);
        check((Boolean)read.invoke(null,-55L,0));
        progress("calendar");
        Class<?> cal=cls("desu.inugram.helpers.chat.ChatCalendar");
        Method grid=cal.getMethod("grid",int.class,int.class,int.class);
        config("CHAT_CALENDAR","persian");
        Object g=grid.invoke(null,2025,2,31);
        String[] days=(String[])g.getClass().getField("days").get(g);
        check(days.length==31 && Integer.parseInt(days[20])==1 && Integer.parseInt(days[19])==30);
        config("CHAT_CALENDAR","");
        check(grid.invoke(null,2025,2,31)==null);
    }
    void assign(Object slot,long id)throws Exception{
        Object u=cls("org.telegram.tlgen.TLGen_User_user").newInstance();
        u.getClass().getField("id").setLong(u,id);
        Field f=slot.getClass().getDeclaredField("currentUser"); f.setAccessible(true); f.set(slot,u);
        slot.getClass().getField("clientUserId").setLong(slot,id);
    }
    Class<?> cls(String s)throws Exception{return getTargetContext().getClassLoader().loadClass(s);}
    Object photo(int id,long pid)throws Exception{
        String p="org.telegram.tgnet.TLRPC$";
        Object m=cls(p+"TL_message").newInstance(),media=cls(p+"TL_messageMediaPhoto").newInstance(),ph=cls(p+"TL_photo").newInstance();
        ph.getClass().getField("id").setLong(ph,pid);
        media.getClass().getField("photo").set(media,ph);
        m.getClass().getField("media").set(m,media);
        m.getClass().getField("message").set(m,"");
        m.getClass().getField("id").setInt(m,id);
        return m;
    }
    void config(String key,Object value)throws Exception{
        Class<?> cfg=cls("desu.inugram.InuConfig");
        Field f=cfg.getDeclaredField(key); f.setAccessible(true);
        Object item=f.get(null);
        for(Method m:item.getClass().getMethods())if(m.getName().equals("setValue")&&m.getParameterTypes().length==1){
          m.invoke(item,value);return;
        }
        throw new NoSuchMethodException();
    }
    public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "PASS slots=2 checks=14\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            main.removeCallbacks(pulse);
            while (t.getCause()!=null) t=t.getCause();
            result.putString("stream", "FAIL phase=" + phase + " error=" + t.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
