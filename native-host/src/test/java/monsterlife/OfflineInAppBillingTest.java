package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OfflineInAppBillingTest {
    @Test void catalogRequestIsReturnedUnmodifiedAndScheduledAsOfflineWork(){
        try(GuestEventLoop loop=new GuestEventLoop()){
            GuestBundle request=new GuestBundle().putInt("O",1).putString("LIST","catalog");
            GuestBundle result=new OfflineInAppBilling(loop,GuestNetworkPolicy.isolatedOffline()).getData(request);
            assertSame(request,result);
            assertEquals(1,result.getInt("O"));
            assertEquals("catalog",result.getString("LIST"));
            assertEquals(1L,loop.diagnostics().get("submitted"));
            assertEquals(0L,loop.diagnostics().get("callbacks_delivered"));
        }
    }
    @Test void offlineCompletionPreservesListIdentityAndReportsZeroItems() throws Exception {
        try(GuestEventLoop loop=new GuestEventLoop()){
            OfflineInAppBilling billing=new OfflineInAppBilling(loop,GuestNetworkPolicy.isolatedOffline());
            GuestBundle request=new GuestBundle().putInt("O",1).putString("LIST","shop");
            java.util.List<String> replies=new java.util.ArrayList<>();
            billing.getData(request,result->replies.add(result.getString("LIST")));
            request.clear();
            long deadline=System.nanoTime()+2_000_000_000L;
            while(replies.isEmpty() && System.nanoTime()<deadline){loop.drainDue();loop.waitForWork(1);}
            assertEquals(java.util.List.of("shop"),replies);
            assertEquals(0,billing.itemCount());
        }
    }
    @Test void unverifiedBillingOperationFailsClosed(){
        try(GuestEventLoop loop=new GuestEventLoop()){
            OfflineInAppBilling billing=new OfflineInAppBilling(loop,GuestNetworkPolicy.isolatedOffline());
            assertThrows(UnsupportedOperationException.class,()->billing.getData(new GuestBundle().putInt("O",2)));
            assertEquals(0L,loop.diagnostics().get("submitted"));
        }
    }
}
