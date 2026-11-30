package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuestBundleTest {
    @Test void clearRemovesAllOwnedEntries(){
        GuestBundle bundle=new GuestBundle().putInt("id",9).putString("name","item");
        assertEquals(2,bundle.size());
        bundle.clear();
        assertEquals(0,bundle.size());
        assertFalse(bundle.containsKey("id"));
    }
}
