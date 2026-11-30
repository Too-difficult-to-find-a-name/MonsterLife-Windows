package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuestIntentTest {
    @Test void defaultIntentHasAndroidEmptyState(){
        GuestIntent intent=new GuestIntent();
        assertNull(intent.getAction());
        assertNull(intent.getPackageName());
        assertNull(intent.getClassName());
        assertEquals(0,intent.getFlags());
        assertTrue(intent.extras().isEmpty());
    }
}
