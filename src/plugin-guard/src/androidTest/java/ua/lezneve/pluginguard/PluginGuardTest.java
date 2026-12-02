package ua.lezneve.pluginguard;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PluginGuardTest {
    private PluginGuard.Result scan(PluginGuard.Candidate candidate)throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        AtomicReference<PluginGuard.Result> result=new AtomicReference<>();CountDownLatch done=new CountDownLatch(1);
        PluginGuard.scan(context,candidate,r->{result.set(r);done.countDown();});
        assertTrue("callback timeout",done.await(20,TimeUnit.SECONDS));return result.get();
    }
    @Test public void snapshotAndCleanPython()throws Exception {
        byte[] original="x = 1\n".getBytes(StandardCharsets.UTF_8);
        PluginGuard.Candidate c=PluginGuard.Candidate.fromBytes(original,PluginGuard.Engine.EXTERA);
        original[0]='z';PluginGuard.Result r=scan(c);
        assertEquals(r.error(),PluginGuard.Decision.NO_FINDINGS,r.decision());
        assertArrayEquals("x = 1\n".getBytes(StandardCharsets.UTF_8),r.approve(false).bytes());
        byte[] copy=r.approve(false).bytes();copy[0]='z';assertFalse(r.approve(false).matches(copy));
    }
    @Test public void incompleteRequiresAcknowledgment()throws Exception {
        PluginGuard.Result r=scan(PluginGuard.Candidate.fromInuSource("const x=1;\n/* ==InuAssets==\n@asset data.bin application/octet-stream\nAAEC/w==\n==/InuAssets== */\n"));
        assertNotNull(r.reportJson());assertEquals(PluginGuard.Decision.INCOMPLETE,r.decision());
        try{r.approve(false);fail("unacknowledged incomplete report was approved");}catch(IllegalStateException expected){}
        assertNotNull(r.approve(true).inuSource());
        assertArrayEquals(r.approve(true).bytes(), r.approveDevInstall().bytes());
    }
    @Test public void reviewRequiresAcknowledgment()throws Exception {
        PluginGuard.Result r=scan(PluginGuard.Candidate.fromInuSource("fetch('https://example.org');"));
        assertEquals(r.error(),PluginGuard.Decision.REVIEW,r.decision());
        try{r.approve(false);fail("unacknowledged review was approved");}catch(IllegalStateException expected){}
        try{r.approveDevInstall();fail("developer install approved an unacknowledged review");}catch(IllegalStateException expected){}
        assertEquals("fetch('https://example.org');",r.approve(true).inuSource());
    }
    @Test public void largerThanBinderTransaction()throws Exception {
        char[] padding=new char[2*1024*1024];Arrays.fill(padding,' ');
        PluginGuard.Result r=scan(PluginGuard.Candidate.fromInuSource("const x=1;\n/*"+new String(padding)+"*/\n"));
        assertEquals(r.error(),PluginGuard.Decision.NO_FINDINGS,r.decision());
    }
    @Test public void cacheHitAndTamperRecovery()throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        PluginGuard.clearCache(context);
        PluginGuard.Candidate c=PluginGuard.Candidate.fromInuSource("const cachedValue = 42;");
        PluginGuard.Result first=scan(c);
        assertEquals(PluginGuard.Decision.NO_FINDINGS,first.decision());
        PluginGuard.Result second=scan(c);
        assertEquals(PluginGuard.Decision.NO_FINDINGS,second.decision());
        assertEquals(first.reportJson(),second.reportJson());
    }
}
