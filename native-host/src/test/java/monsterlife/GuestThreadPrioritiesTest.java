package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuestThreadPrioritiesTest {
    @Test void mapsAndroidNiceBandsToWindowsWorkerPriority(){
        assertEquals(Thread.MAX_PRIORITY,GuestThreadPriorities.windowsPriority(-20));
        assertEquals(Thread.MAX_PRIORITY,GuestThreadPriorities.windowsPriority(-8));
        assertEquals(Thread.NORM_PRIORITY+1,GuestThreadPriorities.windowsPriority(-4));
        assertEquals(Thread.NORM_PRIORITY,GuestThreadPriorities.windowsPriority(0));
        assertEquals(Thread.NORM_PRIORITY-1,GuestThreadPriorities.windowsPriority(8));
        assertEquals(Thread.MIN_PRIORITY,GuestThreadPriorities.windowsPriority(19));
    }
    @Test void rejectsOutOfRangeNiceValues(){
        assertThrows(IllegalArgumentException.class,()->GuestThreadPriorities.windowsPriority(-21));
        assertThrows(IllegalArgumentException.class,()->GuestThreadPriorities.windowsPriority(20));
    }
}
