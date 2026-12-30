package test.sender;
import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
import java.lang.reflect.*;

public class Check extends Instrumentation {
    private final Handler main = new Handler(Looper.getMainLooper());
    private long previous, worst;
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
        startActivitySync(new Intent().setClassName(ctx, "org.telegram.ui.LaunchActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(3500);
        phase = "init";
        FutureTask<Object> init = new FutureTask<>(() ->
            type("ApplicationLoader").getMethod("postInitApplication").invoke(null));
        runOnMainSync(init);
        init.get();
        Class<?> user = type("UserConfig");
        Class<?> service = type("GcmPushListenerService");
        Object listener = service.getConstructor().newInstance();
        Method token = service.getMethod("onNewToken", String.class);
        Object queue = type("Utilities").getField("stageQueue").get(null);
        Field flag = user.getField("registeredForPush");
        Object[] slots = new Object[16];
        SharedPreferences[] prefs = new SharedPreferences[16];
        phase = "profiles";
        check(user.getField("MAX_ACCOUNT_COUNT").getInt(null) == 16);
        for (int i=0; i<16; i++) {
            Object u = slots[i] = user.getMethod("getInstance", int.class).invoke(null, i);
            user.getMethod("loadConfig").invoke(u);
            check(((Number)user.getMethod("getClientUserId").invoke(u)).longValue() == 0);
            prefs[i] = (SharedPreferences)user.getMethod("getPreferences").invoke(u);
        }
        runOnMainSync(pulse);
        for (int round=0; round<4; round++) {
            phase = "prepare";
            for (int i=0; i<16; i++) {
                flag.setBoolean(slots[i], true);
                prefs[i].edit().putBoolean("registeredForPush", true).apply();
            }
            phase = "callback";
            String expected = "emulator-test-" + round;
            for (int i=0; i<8; i++) token.invoke(listener, expected);
            runOnMainSync(() -> {});
            phase = "service";
            check(ctx.startService(new Intent(ctx, service)) != null);
            phase = "queue";
            drain(queue);
            phase = "flags";
            for (int i=0; i<16; i++) {
                check(!flag.getBoolean(slots[i]));
                check(prefs[i].edit().commit());
                check(!prefs[i].getBoolean("registeredForPush", true));
            }
            phase = "token";
            check(expected.equals(prefs[0].getString("pushString2", "")));
            Thread.sleep(250);
        }
        phase = "responsiveness";
        runOnMainSync(() -> { main.removeCallbacks(pulse); pulse.run(); main.removeCallbacks(pulse); });
        check(worst < 5000);
    }
    public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "PASS slots=16 callbacks=32 maxGapMs=" + worst + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            main.removeCallbacks(pulse);
            while (t.getCause()!=null) t=t.getCause();
            result.putString("stream", "FAIL phase=" + phase + " error=" + t.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
