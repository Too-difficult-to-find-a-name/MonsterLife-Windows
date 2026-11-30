package monsterlife;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

class PushNotificationServiceTest {
    private record Delivered(int request,int status,GuestBundle bundle,Thread thread){}
    private static void await(GuestEventLoop loop,BooleanSupplier ready)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(!ready.getAsBoolean()&&System.nanoTime()<deadline){loop.drainDue();Thread.sleep(1);}
        assertTrue(ready.getAsBoolean(),"Worker completion was not delivered before the test deadline");
    }
    @Test void actualOfflineTransportQueuesFailureAndRetriesAtTwentyThenFortySeconds()throws Exception {
        AtomicLong clock=new AtomicLong();List<Delivered> calls=new ArrayList<>();Thread owner=Thread.currentThread();
        try(GuestEventLoop loop=new GuestEventLoop(clock::get,Executors.newSingleThreadExecutor());
            PushNotificationService service=new PushNotificationService(loop,(request,status,bundle)->
                calls.add(new Delivered(request,status,bundle,Thread.currentThread())))){
            assertEquals(0,service.setOfflineDeviceCredential());
            assertTrue(calls.isEmpty(),"A queued request must not deliver a callback inside the submission");
            await(loop,()->calls.size()==1);
            assertEquals(owner,calls.get(0).thread());assertEquals(0,calls.get(0).request());assertEquals(-1,calls.get(0).status());
            assertEquals(2020,service.getErrorCode(0));assertEquals(-1,calls.get(0).bundle().getInt("jrtry"));
            assertEquals(40_000,calls.get(0).bundle().getLong("jbckff"));
            clock.set(19_999);loop.drainDue();assertEquals(1,service.attempts());
            clock.set(20_000);loop.drainDue();await(loop,()->calls.size()==2);
            assertEquals(80_000,calls.get(1).bundle().getLong("jbckff"));
            clock.set(59_999);loop.drainDue();assertEquals(2,service.attempts());
            clock.set(60_000);loop.drainDue();await(loop,()->calls.size()==3);
            assertEquals(160_000,calls.get(2).bundle().getLong("jbckff"));
            assertEquals(3,service.deliveredFailures());assertTrue(service.retryPending());
        }
    }
    @Test void discoveryActuallyRunsOffOwnerThreadAndGenericIoFailureHasDistinctError()throws Exception {
        AtomicReference<Thread> worker=new AtomicReference<>();List<Delivered> calls=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop();PushNotificationService service=new PushNotificationService(loop,
            (request,status,bundle)->calls.add(new Delivered(request,status,bundle,Thread.currentThread())),()->{
                worker.set(Thread.currentThread());throw new PushNotificationService.NetworkDisabledException("injected generic network policy failure");
            },Duration.ofSeconds(5))){
            service.setOfflineDeviceCredential();await(loop,()->!calls.isEmpty());
            assertNotEquals(Thread.currentThread(),worker.get());assertEquals(9999,service.getErrorCode(0));
            assertEquals(-1,calls.get(0).status());
        }
    }
    @Test void hostWatchdogDeliversFailureWithoutTreatingTimeoutAsAuthorization()throws Exception {
        AtomicLong clock=new AtomicLong();CountDownLatch started=new CountDownLatch(1);List<Delivered> calls=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop(clock::get,Executors.newSingleThreadExecutor());
            PushNotificationService service=new PushNotificationService(loop,
                (request,status,bundle)->calls.add(new Delivered(request,status,bundle,Thread.currentThread())),()->{
                    started.countDown();
                    try{new CountDownLatch(1).await();}catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new java.io.IOException("watchdog interrupted transport",stopped);}
                },Duration.ofSeconds(5))){
            service.setOfflineDeviceCredential();assertTrue(started.await(2,TimeUnit.SECONDS));
            clock.set(5_000);await(loop,()->calls.size()==1);
            assertEquals(9999,service.getErrorCode(0));assertEquals(-1,calls.get(0).status());
            loop.drainDue();assertEquals(1,calls.size(),"Late worker completion must not deliver a second callback");
        }
    }
    @Test void lifecycleCancellationSuppressesCallbacksAndFutureRetries()throws Exception {
        AtomicLong clock=new AtomicLong();List<Delivered> calls=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop(clock::get,Executors.newSingleThreadExecutor());
            PushNotificationService service=new PushNotificationService(loop,(request,status,bundle)->
                calls.add(new Delivered(request,status,bundle,Thread.currentThread())))){
            service.setOfflineDeviceCredential();await(loop,()->calls.size()==1);
            service.cancelPending();assertFalse(service.retryPending());
            clock.set(100_000);loop.drainDue();assertEquals(1,service.attempts());assertEquals(1,calls.size());
            service.setOfflineDeviceCredential();service.cancelPending();
            loop.drainDue();assertEquals(1,calls.size());
            service.close();assertThrows(IllegalStateException.class,service::setOfflineDeviceCredential);
        }
    }
    @Test void notificationCancelAllLeavesCredentialRetryAlive()throws Exception {
        AtomicLong clock=new AtomicLong();List<Delivered> calls=new ArrayList<>();
        try(GuestEventLoop loop=new GuestEventLoop(clock::get,Executors.newSingleThreadExecutor());
            PushNotificationService service=new PushNotificationService(loop,(request,status,bundle)->
                calls.add(new Delivered(request,status,bundle,Thread.currentThread())))){
            service.setOfflineDeviceCredential();await(loop,()->calls.size()==1);
            service.cancelAllNotifications(true);assertTrue(service.retryPending());
            clock.set(20_000);loop.drainDue();await(loop,()->calls.size()==2);
            assertEquals(2,service.attempts());assertEquals(-1,calls.get(1).status());
            assertEquals(0,service.notifications().diagnostics().get("tracked_remote_messages"));
        }
    }
    @Test void bundleCopiesOwnPayloadAcrossQueuedCallbackBoundaries(){
        byte[] source={1,2,3};GuestBundle first=new GuestBundle().putBytes("bytes",source).putLong("jbckff",20_000);
        GuestBundle next=first.copy();source[0]=9;first.putLong("jbckff",40_000);
        next.getBytes("bytes")[1]=8;
        assertArrayEquals(new byte[]{1,2,3},next.getBytes("bytes"));assertEquals(20_000,next.getLong("jbckff"));
        assertEquals(41,next.getInt("missing",41));assertNull(next.getString("missing"));
    }
}
