package monsterlife;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class GameInputTest {
    @Test void mapsScaledClientCoordinatesAndDispatchesAndroidTapOnOwnerSafePoint(){
        AtomicLong now=new AtomicLong();
        try(GuestEventLoop loop=new GuestEventLoop(now::get,java.util.concurrent.Executors.newSingleThreadExecutor())){
            List<String> events=new ArrayList<>();
            GameInput input=new GameInput(loop,960,540,(event,x,y,pointer)->events.add(event+":"+x+":"+y+":"+pointer));
            assertArrayEquals(new int[]{480,270},input.map(400,300,800,600));
            assertThrows(IllegalArgumentException.class,()->input.map(400,30,800,600));
            input.postTap(400,300,800,600);
            assertTrue(events.isEmpty());
            assertEquals(1,loop.drainDue());
            assertEquals(List.of("1:480:270:0"),events);
            now.set(74);assertEquals(0,loop.drainDue());
            now.set(75);assertEquals(1,loop.drainDue());
            assertEquals(List.of("1:480:270:0","0:480:270:0","0:480:270:1"),events);
        }
    }
    @Test void shakeSubmitsOneAccelerationChangePerFrameAndReturnsToRest(){
        try(GuestEventLoop loop=new GuestEventLoop()){
            List<Float> values=new ArrayList<>();
            GameInput input=new GameInput(loop,960,540,(event,x,y,pointer)->fail());
            input.setAccelerometer((x,y,z)->values.add(x));
            input.requestShake();
            for(int i=0;i<8;i++)input.deliverShakeSample();
            assertEquals(List.of(14f,-28f,28f,-28f,14f,0f),values);
        }
    }
    @Test void rejectsInvalidAndOutsideClientCoordinates(){
        try(GuestEventLoop loop=new GuestEventLoop()){
            GameInput input=new GameInput(loop,1024,768,(event,x,y,pointer)->fail("unexpected touch"));
            assertThrows(IllegalArgumentException.class,()->input.map(-1,0,100,100));
            assertThrows(IllegalArgumentException.class,()->input.map(10,10,0,100));
        }
    }
    @Test void preservesReferenceSurfaceAspectRatio(){
        try(GuestEventLoop loop=new GuestEventLoop()){
            GameInput input=new GameInput(loop,GameStartup.DEFAULT_SURFACE_WIDTH,GameStartup.DEFAULT_SURFACE_HEIGHT,(event,x,y,pointer)->{});
            assertArrayEquals(new int[]{480,270},input.map(480,270,960,540));
            assertArrayEquals(new int[]{480,270},input.map(400,300,800,600));
            assertEquals(16.0/9.0,(double)GameStartup.DEFAULT_SURFACE_WIDTH/GameStartup.DEFAULT_SURFACE_HEIGHT,0.0001);
        }
    }
    @Test void holdKeepsPointerDownUntilGuestEventLoopDeadline(){
        AtomicLong now=new AtomicLong();
        try(GuestEventLoop loop=new GuestEventLoop(now::get,java.util.concurrent.Executors.newSingleThreadExecutor())){
            List<String> events=new ArrayList<>();
            GameInput input=new GameInput(loop,1024,768,(event,x,y,pointer)->events.add(event+":"+pointer));
            input.postHold(50,50,100,100,500);
            assertEquals(1,loop.drainDue());
            assertEquals(List.of("1:0"),events);
            now.set(500);
            assertEquals(1,loop.drainDue());
            assertEquals(List.of("1:0","0:0","0:1"),events);
        }
    }
    @Test void livePointerPreservesDownMoveUpAndClearsAndroidPointerSlots(){
        AtomicLong now=new AtomicLong();
        try(GuestEventLoop loop=new GuestEventLoop(now::get,java.util.concurrent.Executors.newSingleThreadExecutor())){
            List<String> events=new ArrayList<>();
            GameInput input=new GameInput(loop,960,540,(event,x,y,pointer)->events.add(event+":"+x+":"+y+":"+pointer));
            input.postDown(200,100,400,225);
            input.postMove(240,110,400,225);
            input.postUp(240,110,400,225);
            assertEquals(3,loop.drainDue());
            assertEquals(List.of("1:480:240:0","2:576:264:0"),events);
            now.set(75);
            assertEquals(1,loop.drainDue());
            assertEquals(List.of("1:480:240:0","2:576:264:0","0:576:264:0","0:576:264:1"),events);
        }
    }
}
