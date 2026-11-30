package monsterlife;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Local alarm and presented-notification state, separate from credential jobs. */
public final class HostNotifications implements AutoCloseable {
    private final GuestEventLoop loop;
    private final Map<Integer,GuestEventLoop.Handle> alarms=new LinkedHashMap<>();
    private final Set<Integer> storedAlarmIds=new LinkedHashSet<>();
    private final Map<Integer,Runnable> presented=new LinkedHashMap<>();
    private final Set<String> remoteMessageIds=new LinkedHashSet<>();
    private int storedLastAlarmId;
    private GuestBundle launchPayload;
    private boolean launchNotificationPending;
    private boolean closed;
    public HostNotifications(GuestEventLoop loop){this.loop=Objects.requireNonNull(loop);}
    /** Called only when the host actually receives notification-launch data. */
    public void receiveLaunchNotification(GuestBundle payload,boolean launchGame,boolean multiplayer){
        loop.assertOwnerThread();ensureOpen();
        launchPayload=Objects.requireNonNull(payload).copy().putInt("pn_launch_game",launchGame?1:0)
            .putInt("pn_goto_multiplayer",multiplayer?1:0);
        launchNotificationPending=true;
    }
    public boolean hasPushNotification(){loop.assertOwnerThread();return launchNotificationPending;}
    public GuestBundle launchBundle(){loop.assertOwnerThread();return launchPayload==null?null:launchPayload.copy();}
    public void resetNotificationStatus(){loop.assertOwnerThread();ensureOpen();launchNotificationPending=false;}
    /** Host scheduling primitive. Presentation must actually succeed before it is tracked. */
    public void scheduleLocal(int slot,long delayMillis,Runnable present,Runnable dismiss){
        loop.assertOwnerThread();ensureOpen();
        if(slot<0)throw new IllegalArgumentException("Negative notification slot");
        Objects.requireNonNull(present);Objects.requireNonNull(dismiss);
        GuestEventLoop.Handle prior=alarms.remove(slot);if(prior!=null)prior.cancel();
        GuestEventLoop.Handle handle=loop.schedule("notification.local."+slot,delayMillis,()->{
            alarms.remove(slot);present.run();presented.put(slot,dismiss);
            StartupTrace.record("notification_presented","slot",slot);
        });
        alarms.put(slot,handle);storedAlarmIds.add(slot);storedLastAlarmId=Math.max(storedLastAlarmId,slot);
    }
    /** Original LocalPushManager uses the first free slot 0..127 and returns its PN_LID token. */
    public String scheduleLocalNext(long delayMillis,GuestBundle payload){
        loop.assertOwnerThread();ensureOpen();Objects.requireNonNull(payload);
        int slot=0;while(slot<128&&storedAlarmIds.contains(slot))slot++;
        if(slot>=128)throw new IllegalStateException("No free local notification slot");
        final int alarmSlot=slot;
        String id="PN_LID_"+alarmSlot;payload.putString("lID",id);
        GuestBundle owned=payload.copy();
        scheduleLocal(alarmSlot,delayMillis,()->StartupTrace.record("local_notification_due","slot",alarmSlot,
            "payload_keys",owned.size(),"host_presentation","not implemented"),()->{});
        StartupTrace.record("local_notification_scheduled","slot",alarmSlot,"delay_ms",delayMillis,"id",id);
        return id;
    }
    /** Only a future real remote sender may register an actually issued message ID. */
    public void rememberRemoteMessage(String id){
        loop.assertOwnerThread();ensureOpen();if(id==null||id.isBlank())throw new IllegalArgumentException("Actual remote message ID required");
        remoteMessageIds.add(id);
    }
    /** Exact scope of C2DM CancelAll: remote tracked messages, local slots 1..10. */
    public void cancelAll(boolean originalFlag){
        loop.assertOwnerThread();ensureOpen();
        if(!remoteMessageIds.isEmpty())throw new UnsupportedOperationException("Remote notification deletion transport is not implemented");
        int removed=0;
        for(int slot=1;slot<=10;slot++){
            GuestEventLoop.Handle handle=alarms.remove(slot);if(handle!=null)handle.cancel();
            if(storedAlarmIds.remove(slot))removed++;
        }
        storedLastAlarmId=0;
        StartupTrace.record("notifications_cancel_all","argument",originalFlag,"remote_messages",remoteMessageIds.size(),
            "removed_local_records",removed,"pending_local_alarms",alarms.size(),"presented_notifications",presented.size(),
            "credential_retry_affected",false,"network_requests",0);
    }
    /** Separate NotificationManager.cancelAll behavior; CancelAll above does not call this. */
    public void clearPresented(){
        loop.assertOwnerThread();ensureOpen();
        for(var entry:new LinkedHashMap<>(presented).entrySet()){entry.getValue().run();presented.remove(entry.getKey());}
    }
    public Map<String,Object> diagnostics(){
        loop.assertOwnerThread();return Map.of("pending_local_alarms",alarms.size(),"stored_local_records",storedAlarmIds.size(),
            "presented_notifications",presented.size(),"tracked_remote_messages",remoteMessageIds.size(),"stored_PN_AID",storedLastAlarmId,
            "launch_notification_pending",launchNotificationPending);
    }
    private void ensureOpen(){if(closed)throw new IllegalStateException("Notification service closed");}
    @Override public void close(){
        loop.assertOwnerThread();if(closed)return;
        for(GuestEventLoop.Handle handle:alarms.values())handle.cancel();alarms.clear();storedAlarmIds.clear();
        clearPresented();closed=true;
    }
}
