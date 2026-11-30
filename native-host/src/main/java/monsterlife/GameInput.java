package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.linux.android.dvm.VM;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** Scaled desktop pointer input translated into the game's original JNI touch contract. */
public final class GameInput {
    @FunctionalInterface public interface TouchSink {void touch(int event,int x,int y,int pointer);}
    private static final long TAP_RELEASE_DELAY_MILLIS=75;
    private final GuestEventLoop loop;
    private final TouchSink sink;
    // Each sample is one original Android accelerometer reading relative to rest (m/s²).
    // Deliver one change before each render so opposite impulses cannot collapse into one update.
    private static final float[] SHAKE_X={14,-14,14,-14,0,0};
    @FunctionalInterface interface Accelerometer {void delta(float x,float y,float z);}
    private java.util.function.Consumer<Boolean> backKey;
    public void postBack(boolean down){
        loop.post("desktop.back",()->loop.invokeGuest("Game.back",()->backKey.accept(down)));
    }
    private Accelerometer accelerometer;
    private final java.util.concurrent.atomic.AtomicBoolean shakeRequested=new java.util.concurrent.atomic.AtomicBoolean();
    private int shakeIndex=SHAKE_X.length;
    void setAccelerometer(Accelerometer adapter){accelerometer=Objects.requireNonNull(adapter);}
    public void requestShake(){
        if(accelerometer==null)throw new IllegalStateException("Accelerometer is not attached");
        shakeRequested.set(true);
    }
    void deliverShakeSample(){
        boolean requested=shakeRequested.getAndSet(false);
        if(shakeIndex==SHAKE_X.length && requested)shakeIndex=0;
        if(shakeIndex==SHAKE_X.length)return;
        int index=shakeIndex++;
        float delta=SHAKE_X[index]-(index==0?0:SHAKE_X[index-1]);
        loop.invokeGuest("desktop.shake",()->accelerometer.delta(delta,0,0));
        StartupTrace.record("accelerometer_delivered","sample",index,"delta_x",delta);
    }
    private final AtomicLong pointerDownNanos=new AtomicLong();
    private final int surfaceWidth,surfaceHeight;

    public GameInput(GuestEventLoop loop,int surfaceWidth,int surfaceHeight,TouchSink sink){
        this.loop=Objects.requireNonNull(loop);this.sink=Objects.requireNonNull(sink);
        if(surfaceWidth<=0||surfaceHeight<=0)throw new IllegalArgumentException("Positive guest surface size required");
        this.surfaceWidth=surfaceWidth;this.surfaceHeight=surfaceHeight;
    }
    public static GameInput guest(Emulator<?> emulator,VM vm,GuestEventLoop loop,int width,int height){
        GameInput input=new GameInput(loop,width,height,(event,x,y,pointer)->{
            vm.resolveClass(GameJni.PACKAGE+"GameGLSurfaceView").callStaticJniMethod(emulator,
                "nativeOnTouch(IIII)V",event,x,y,pointer);
            NativeHost.ensureReturned(emulator,"GameGLSurfaceView.nativeOnTouch");
            StartupTrace.check();
        });
        input.backKey=down->{
            String signature=down?"nativeOnKeyDown(I)V":"nativeOnKeyUp(I)V";
            vm.resolveClass(GameJni.PACKAGE+"Game").callStaticJniMethod(emulator,signature,4);
            NativeHost.ensureReturned(emulator,signature);
            StartupTrace.record("android_back_delivered","down",down);
        };
        input.setAccelerometer((x,y,z)->{
            vm.resolveClass(GameJni.PACKAGE+"Game").callStaticJniMethod(emulator,"nativeAccelerator(FFF)V",x,y,z);
            NativeHost.ensureReturned(emulator,"Game.nativeAccelerator");
        });
        return input;
    }
    public int[] map(int hostX,int hostY,int hostWidth,int hostHeight){
        if(hostWidth<=0||hostHeight<=0)throw new IllegalArgumentException("Positive host client size required");
        if(hostX<0||hostY<0||hostX>=hostWidth||hostY>=hostHeight)throw new IllegalArgumentException("Pointer outside client surface");
        double scale=Math.min((double)hostWidth/surfaceWidth,(double)hostHeight/surfaceHeight);
        double viewportWidth=surfaceWidth*scale,viewportHeight=surfaceHeight*scale;
        double offsetX=(hostWidth-viewportWidth)*0.5,offsetY=(hostHeight-viewportHeight)*0.5;
        double localX=hostX-offsetX,localY=hostY-offsetY;
        if(localX<0||localY<0||localX>=viewportWidth||localY>=viewportHeight)
            throw new IllegalArgumentException("Pointer is inside the client but outside the fitted game viewport");
        return new int[]{Math.min(surfaceWidth-1,(int)(localX/scale)),
            Math.min(surfaceHeight-1,(int)(localY/scale))};
    }
    public void postTap(int hostX,int hostY,int hostWidth,int hostHeight){
        int[] point=map(hostX,hostY,hostWidth,hostHeight);
        loop.post("desktop.pointer.tap.begin",()->{
            loop.invokeGuest("desktop.pointer.tap.begin",()->{
                sink.touch(1,point[0],point[1],0); // Android ACTION_DOWN
            });
            loop.schedule("desktop.pointer.tap.release",TAP_RELEASE_DELAY_MILLIS,()->{
                loop.invokeGuest("desktop.pointer.tap.release",()->{
                    sink.touch(0,point[0],point[1],0); // Android ACTION_UP: release pointer 0
                    sink.touch(0,point[0],point[1],1); // Game view also clears pointer slot 1
                });
                StartupTrace.record("desktop_touch_delivered","guest_x",point[0],"guest_y",point[1],
                    "pointer_count",1,"down_up_delay_ms",TAP_RELEASE_DELAY_MILLIS);
            });
            StartupTrace.record("desktop_tap_started","guest_x",point[0],"guest_y",point[1],
                "down_up_delay_ms",TAP_RELEASE_DELAY_MILLIS);
        });
    }
    /** Queue one Android ACTION_DOWN from a live desktop pointer. */
    public void postDown(int hostX,int hostY,int hostWidth,int hostHeight){
        pointerDownNanos.set(System.nanoTime());postPointerEvent("desktop.pointer.down",1,hostX,hostY,hostWidth,hostHeight);
    }
    /** Queue an Android ACTION_MOVE while the desktop pointer is held. */
    public void postMove(int hostX,int hostY,int hostWidth,int hostHeight){postPointerEvent("desktop.pointer.move",2,hostX,hostY,hostWidth,hostHeight);}
    /** Queue ACTION_UP and clear both original GameGLSurfaceView pointer slots. */
    public void postUp(int hostX,int hostY,int hostWidth,int hostHeight){
        int[] point=map(hostX,hostY,hostWidth,hostHeight);
        long down=pointerDownNanos.getAndSet(0),elapsed=down==0?TAP_RELEASE_DELAY_MILLIS:(System.nanoTime()-down)/1_000_000L;
        long remaining=Math.max(0,TAP_RELEASE_DELAY_MILLIS-elapsed);
        loop.post("desktop.pointer.up",()->{
            Runnable release=()->loop.invokeGuest("desktop.pointer.up.release",()->{
                sink.touch(0,point[0],point[1],0);sink.touch(0,point[0],point[1],1);
            });
            if(remaining==0)release.run();else loop.schedule("desktop.pointer.up.release",remaining,release);
        });
    }
    private void postPointerEvent(String name,int event,int hostX,int hostY,int hostWidth,int hostHeight){
        int[] point=map(hostX,hostY,hostWidth,hostHeight);
        loop.post(name,()->loop.invokeGuest(name,()->{
            sink.touch(event,point[0],point[1],0);
            if(event==1)StartupTrace.record("desktop_touch_down","guest_x",point[0],"guest_y",point[1]);
        }));
    }
    /** Keep one guest pointer down for the requested dwell before releasing it. */
    public void postHold(int hostX,int hostY,int hostWidth,int hostHeight,long durationMillis){
        if(durationMillis<1||durationMillis>60000)throw new IllegalArgumentException("Hold duration must be 1..60000 ms");
        int[] point=map(hostX,hostY,hostWidth,hostHeight);
        loop.post("desktop.pointer.hold",()->{
            loop.invokeGuest("desktop.pointer.hold.begin",()->sink.touch(1,point[0],point[1],0));
            loop.schedule("desktop.pointer.hold.release",durationMillis,()->{
                loop.invokeGuest("desktop.pointer.hold.end",()->{
                    sink.touch(0,point[0],point[1],0);sink.touch(0,point[0],point[1],1);
                });
                StartupTrace.record("desktop_hold_delivered","guest_x",point[0],"guest_y",point[1],"duration_ms",durationMillis);
            });
            StartupTrace.record("desktop_hold_started","guest_x",point[0],"guest_y",point[1],"duration_ms",durationMillis);
        });
    }
}
