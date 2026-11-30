package monsterlife;

import java.io.IOException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Offline implementation of the observed push-device request/failure protocol. */
public final class PushNotificationService implements AutoCloseable {
    public static final int DEVICE_REQUEST=0, RETRYABLE_FAILURE=-1;
    public static final String RETRIES="jrtry", BACKOFF="jbckff";
    public static final long INITIAL_BACKOFF_MILLIS=20_000L;
    // A host watchdog, not a claim that the Java HTTP discovery had this timeout.
    public static final Duration HOST_WATCHDOG=Duration.ofSeconds(5);
    @FunctionalInterface public interface Callback {void complete(int request,int status,GuestBundle bundle);}
    @FunctionalInterface public interface DiscoveryTransport {void discoverAuthService() throws IOException;}
    public static final class OfflineTransport implements DiscoveryTransport {
        private final OfflineNameResolver resolver=new OfflineNameResolver();
        @Override public void discoverAuthService() throws IOException {
            // The source discovery URL's host must resolve before an HTTP request.
            // This guest network has no DNS service, independently of Windows DNS.
            resolver.resolveHost("vgold.gameloft.com");
            throw new IllegalStateException("An isolated offline resolver unexpectedly returned an address");
        }
    }
    public static final class NetworkDisabledException extends IOException {
        public NetworkDisabledException(String message){super(message);}
    }
    public record Failure(int errorCode,String stage,String cause) {}
    private final GuestEventLoop loop;
    private final Callback callback;
    private final DiscoveryTransport transport;
    private final Duration watchdog;
    private final HostNotifications notifications;
    private final List<GuestEventLoop.Handle> handles=new ArrayList<>();
    private final int[] errors=new int[7];
    private GuestEventLoop.Handle retry;
    private boolean closed, retryPending;
    private long attempts, deliveredFailures, cancellationGeneration;

    public PushNotificationService(GuestEventLoop loop,Callback callback){this(loop,callback,new OfflineTransport(),HOST_WATCHDOG);}
    public PushNotificationService(GuestEventLoop loop,Callback callback,DiscoveryTransport transport,Duration watchdog){
        this.loop=Objects.requireNonNull(loop);this.callback=Objects.requireNonNull(callback);
        this.transport=Objects.requireNonNull(transport);this.watchdog=Objects.requireNonNull(watchdog);
        this.notifications=new HostNotifications(loop);
        if(watchdog.isNegative()||watchdog.isZero())throw new IllegalArgumentException("Positive host watchdog required");
    }
    /** 0 acknowledges a genuinely queued job; the result arrives later through nativeCallBack. */
    public int setOfflineDeviceCredential(){
        loop.assertOwnerThread();ensureOpen();
        enqueue(new GuestBundle().putInt(RETRIES,-1).putLong(BACKOFF,INITIAL_BACKOFF_MILLIS));
        return 0;
    }
    private void enqueue(GuestBundle bundle){
        loop.assertOwnerThread();ensureOpen();
        long attempt=++attempts;
        long generation=cancellationGeneration;
        GuestEventLoop.Handle[] jobRef=new GuestEventLoop.Handle[1];
        GuestEventLoop.Handle job=loop.submit("push.device.discovery."+attempt,()->{
            try {
                transport.discoverAuthService();
            } catch(UnknownHostException unavailable) {
                return new Failure(2020,"service_discovery",unavailable.getClass().getSimpleName());
            } catch(IOException unavailable) {
                // Original GetPandoraURLService catches non-DNS failures as 9999.
                return new Failure(9999,"service_discovery",unavailable.getClass().getSimpleName());
            }
            throw new UnsupportedOperationException("Online push authorization is not implemented; discovery success cannot manufacture a token");
        },watchdog,outcome->{
            loop.assertOwnerThread();
            handles.remove(jobRef[0]);
            if(closed||generation!=cancellationGeneration||outcome.cancelled())return;
            Failure failure=outcome.value();
            if(outcome.timedOut())failure=new Failure(9999,"service_discovery_host_watchdog","TimeoutException");
            else if(outcome.error()!=null)throw new IllegalStateException("Unexpected push worker failure",outcome.error());
            if(failure==null)throw new IllegalStateException("Push worker produced no failure result");
            finishFailure(bundle,failure,attempt);
        });
        jobRef[0]=job;
        handles.add(job);
        StartupTrace.record("push_task_queued","request",DEVICE_REQUEST,"attempt",attempt,
            "network_policy",GuestNetworkPolicy.isolatedOffline().mode(),"acknowledgement",0,"credential_created",false);
    }
    private void finishFailure(GuestBundle bundle,Failure failure,long attempt){
        loop.assertOwnerThread();errors[DEVICE_REQUEST]=failure.errorCode();
        long delay=bundle.getLong(BACKOFF,INITIAL_BACKOFF_MILLIS);
        if(bundle.getInt(RETRIES,0)!=-1)throw new UnsupportedOperationException("Only the observed infinite device-registration retry contract is implemented");
        if(delay<=0||delay>Long.MAX_VALUE/2)throw new IllegalStateException("Push backoff overflow; refusing to invent a retry interval");
        bundle.putLong(BACKOFF,delay*2);
        // Android PendingIntent uses request=1 with UPDATE_CURRENT: replace the prior alarm.
        if(retry!=null){retry.cancel();handles.remove(retry);}
        GuestBundle scheduled=bundle.copy();
        retry=loop.schedule("push.device.retry",delay,()->{handles.remove(retry);retry=null;retryPending=false;enqueue(scheduled);});
        handles.add(retry);retryPending=true;
        StartupTrace.record("push_offline_failure","request",DEVICE_REQUEST,"status",RETRYABLE_FAILURE,
            "error",failure.errorCode(),"stage",failure.stage(),"cause",failure.cause(),
            "attempt",attempt,"retry_delay_ms",delay,"next_backoff_ms",delay*2,"credential_created",false);
        // This is already a safe owner-thread completion; caller invokes the actual ARM callback.
        callback.complete(DEVICE_REQUEST,RETRYABLE_FAILURE,bundle.copy());
        deliveredFailures++;
    }
    public int getErrorCode(int request){loop.assertOwnerThread();if(request<0||request>=errors.length)throw new IllegalArgumentException("Invalid push request");return errors[request];}
    public void recordOriginalError(int request,int code){loop.assertOwnerThread();ensureOpen();if(request<0||request>=errors.length||code<0)throw new IllegalArgumentException("Invalid push error");errors[request]=code;StartupTrace.record("push_original_error", "request",request,"error",code);}
    public boolean retryPending(){loop.assertOwnerThread();return retryPending;}
    public long attempts(){loop.assertOwnerThread();return attempts;}
    public long deliveredFailures(){loop.assertOwnerThread();return deliveredFailures;}
    public HostNotifications notifications(){loop.assertOwnerThread();return notifications;}
    public void cancelAllNotifications(boolean originalFlag){loop.assertOwnerThread();ensureOpen();notifications.cancelAll(originalFlag);}
    /** Host lifecycle control, not an emulation of original CancelAll (which deletes messages). */
    public void cancelPending(){
        loop.assertOwnerThread();cancellationGeneration++;for(GuestEventLoop.Handle handle:handles)handle.cancel();handles.clear();
        retry=null;retryPending=false;
        StartupTrace.record("push_tasks_cancelled","reason","host_lifecycle_control");
    }
    private void ensureOpen(){if(closed)throw new IllegalStateException("Push service closed");}
    @Override public void close(){loop.assertOwnerThread();if(!closed){closed=true;cancelPending();notifications.close();}}
}
