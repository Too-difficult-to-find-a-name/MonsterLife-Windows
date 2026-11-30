package monsterlife;

import org.junit.jupiter.api.Test;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class HostNotificationsTest {
    @Test void notificationLaunchFlagIsSeparateFromAlarmCancellationAndPayloadLifetime(){
        try(GuestEventLoop loop=new GuestEventLoop();HostNotifications notifications=new HostNotifications(loop)){
            assertFalse(notifications.hasPushNotification());assertNull(notifications.launchBundle());
            GuestBundle actualEvent=new GuestBundle().putString("event","self-authored test event");
            notifications.receiveLaunchNotification(actualEvent,true,false);
            assertTrue(notifications.hasPushNotification());notifications.cancelAll(true);
            assertTrue(notifications.hasPushNotification());
            assertEquals(1,notifications.launchBundle().getInt("pn_launch_game"));
            notifications.resetNotificationStatus();assertFalse(notifications.hasPushNotification());
            assertEquals("self-authored test event",notifications.launchBundle().getString("event"));
        }
    }
    @Test void cancelAllCancelsOnlyObservedAlarmSlotsAndDoesNotDismissPresentedNotifications(){
        AtomicLong clock=new AtomicLong();AtomicInteger presented=new AtomicInteger(),dismissed=new AtomicInteger();
        try(GuestEventLoop loop=new GuestEventLoop(clock::get,Executors.newSingleThreadExecutor());
            HostNotifications notifications=new HostNotifications(loop)){
            notifications.scheduleLocal(2,0,presented::incrementAndGet,dismissed::incrementAndGet);
            loop.drainDue();assertEquals(1,presented.get());
            notifications.scheduleLocal(3,100,presented::incrementAndGet,dismissed::incrementAndGet);
            notifications.scheduleLocal(11,100,presented::incrementAndGet,dismissed::incrementAndGet);
            notifications.cancelAll(true);
            assertEquals(0,dismissed.get());assertEquals(1,notifications.diagnostics().get("pending_local_alarms"));
            assertEquals(1,notifications.diagnostics().get("presented_notifications"));
            assertEquals(0,notifications.diagnostics().get("stored_PN_AID"));
            clock.set(100);loop.drainDue();assertEquals(2,presented.get());
            notifications.clearPresented();assertEquals(2,dismissed.get());
        }
    }
    @Test void cancellationCannotClaimToDeleteRemoteMessagesWithoutTransport(){
        try(GuestEventLoop loop=new GuestEventLoop();HostNotifications notifications=new HostNotifications(loop)){
            notifications.rememberRemoteMessage("test-only-issued-message");
            assertThrows(UnsupportedOperationException.class,()->notifications.cancelAll(false));
            assertEquals(1,notifications.diagnostics().get("tracked_remote_messages"));
        }
    }
}
