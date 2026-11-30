package monsterlife;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class GuestEventLoopTest {
    @Test public void workRunsOffOwnerAndCompletionOnlyAtSafePoint()throws Exception{
        Thread owner=Thread.currentThread();List<String> results=new ArrayList<>();CountDownLatch worked=new CountDownLatch(1);
        try(GuestEventLoop loop=new GuestEventLoop()){
            loop.invokeGuest("test-entry",()->{
                loop.submit("actual-worker",()->{assertNotSame(owner,Thread.currentThread());worked.countDown();return 42;},Duration.ofSeconds(2),r->{assertSame(owner,Thread.currentThread());results.add("value="+r.value());});
                assertThrows(IllegalStateException.class,loop::drainDue);
                assertTrue(results.isEmpty());
            });
            assertTrue(worked.await(2,TimeUnit.SECONDS));
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while(results.isEmpty()&&System.nanoTime()<end){loop.drainDue();loop.waitForWork(5);}
            assertEquals(List.of("value=42"),results);
        }
    }
    @Test public void deadlinesOrderCancellationAndRetryAreDeterministic(){
        AtomicLong time=new AtomicLong();List<Integer> calls=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop(time::get,Executors.newSingleThreadExecutor())){
            loop.schedule("later",40000,()->calls.add(4));
            loop.schedule("same-first",20000,()->{calls.add(1);loop.schedule("retry",40000,()->calls.add(6));});
            loop.schedule("same-second",20000,()->calls.add(2));
            var cancelled=loop.schedule("cancel",20000,()->fail("Cancelled event ran"));assertTrue(cancelled.cancel());
            time.set(19999);assertEquals(0,loop.drainDue());time.set(20000);assertEquals(2,loop.drainDue());
            assertEquals(List.of(1,2),calls);time.set(40000);loop.drainDue();time.set(60000);loop.drainDue();
            assertEquals(List.of(1,2,4,6),calls);
        }
    }
    @Test public void timeoutDeliveredOnceAndLateResultSuppressed()throws Exception{
        AtomicLong time=new AtomicLong();CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        List<GuestEventLoop.Outcome<Integer>> results=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop(time::get,Executors.newSingleThreadExecutor())){
            loop.submit("blocked",()->{entered.countDown();try{release.await();}catch(InterruptedException ignored){}return 99;},Duration.ofMillis(50),results::add);
            assertTrue(entered.await(2,TimeUnit.SECONDS));time.set(50);loop.drainDue();release.countDown();loop.drainDue();
            assertEquals(1,results.size());assertTrue(results.get(0).timedOut());assertNull(results.get(0).value());
        }
    }
    @Test public void workerErrorIsARealFailureOutcome()throws Exception{
        List<GuestEventLoop.Outcome<Object>> results=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop()){
            loop.submit("error",()->{throw new java.io.IOException("offline");},Duration.ZERO,results::add);
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while(results.isEmpty()&&System.nanoTime()<end){loop.drainDue();loop.waitForWork(5);}
            assertEquals(1,results.size());assertFalse(results.get(0).succeeded());assertInstanceOf(java.io.IOException.class,results.get(0).error());
        }
    }
    @Test public void closeCancelsPendingJobsAndDisallowsNewWork()throws Exception{
        GuestEventLoop loop=new GuestEventLoop();CountDownLatch entered=new CountDownLatch(1);
        var handle=loop.submit("pending",()->{entered.countDown();Thread.sleep(10000);return 1;},Duration.ZERO,r->fail("Callback after close"));
        assertTrue(entered.await(2,TimeUnit.SECONDS));loop.close();assertTrue(handle.isDone());
        assertThrows(IllegalStateException.class,()->loop.schedule("late",0,()->{}));loop.close();
    }
    @Test public void callbackCannotRunOnForeignThread()throws Exception{
        try(GuestEventLoop loop=new GuestEventLoop()){
            AtomicReference<Throwable> failure=new AtomicReference<>();Thread thread=new Thread(()->{try{loop.drainDue();}catch(Throwable t){failure.set(t);}});
            thread.start();thread.join();assertInstanceOf(IllegalStateException.class,failure.get());
        }
    }
}
