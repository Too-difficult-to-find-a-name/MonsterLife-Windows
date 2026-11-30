package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuestInputScriptTest {
    @Test void parsesDeterministicFrameIndexedTouches(){
        GuestInputScript script=GuestInputScript.parse("30:12:15,60:20:25",1024,768);
        assertEquals(2,script.size());
        assertEquals(new GuestInputScript.Tap(12,15,0),script.atFrame(30));
        assertNull(script.atFrame(31));
    }
    @Test void rejectsDuplicateFramesAndOutOfSurfaceCoordinates(){
        assertThrows(IllegalArgumentException.class,()->GuestInputScript.parse("10:1:1,10:2:2",100,100));
        assertThrows(IllegalArgumentException.class,()->GuestInputScript.parse("1:100:1",100,100));
        assertThrows(IllegalArgumentException.class,()->GuestInputScript.parse("1:10:10:60001",100,100));
    }
}
