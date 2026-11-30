package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.linux.android.dvm.*;
import java.nio.file.Path;

/** Observed native lifecycle order; invocation does not imply a rendered frame. */
public final class GameStartup {
    /** Observed landscape SurfaceView extent on the Android 7.1 reference device. */
    public static final int DEFAULT_SURFACE_WIDTH=960;
    public static final int DEFAULT_SURFACE_HEIGHT=540;
    private static void call(Emulator<?> emulator,VM vm,String type,String signature,Object...args) {
        System.out.println("GAME_STAGE begin "+type+"->"+signature);
        StartupTrace.record("game_stage_enter","class",type,"method",signature);
        vm.resolveClass(GameJni.PACKAGE+type).callStaticJniMethod(emulator,signature,args);
        StartupTrace.check();
        NativeHost.ensureReturned(emulator,type+"->"+signature);
        StartupTrace.record("game_stage_return","class",type,"method",signature);
        System.out.println("GAME_STAGE returned "+type+"->"+signature);
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady) {
        run(emulator,vm,module,projectRoot,renderReady,DEFAULT_SURFACE_WIDTH,DEFAULT_SURFACE_HEIGHT);
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady,int width,int height) {
        run(emulator,vm,module,projectRoot,renderReady,width,height,null,1,0,frame->{});
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady,int width,int height,
                           GuestEventLoop loop,int frameBudget,long timeBudgetMillis,java.util.function.IntConsumer onFrame) {
        run(emulator,vm,module,projectRoot,renderReady,width,height,loop,frameBudget,timeBudgetMillis,onFrame,new GuestThreadPriorities(emulator));
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady,int width,int height,
                           GuestEventLoop loop,int frameBudget,long timeBudgetMillis,java.util.function.IntConsumer onFrame,
                           GuestThreadPriorities threadPriorities) {
        run(emulator,vm,module,projectRoot,renderReady,width,height,loop,frameBudget,timeBudgetMillis,onFrame,threadPriorities,null);
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady,int width,int height,
                           GuestEventLoop loop,int frameBudget,long timeBudgetMillis,java.util.function.IntConsumer onFrame,
                           GuestThreadPriorities threadPriorities,DesktopGameWindow desktopWindow) {
        run(emulator,vm,module,projectRoot,renderReady,width,height,loop,frameBudget,timeBudgetMillis,onFrame,threadPriorities,desktopWindow,()->false);
    }
    public static void run(Emulator<?> emulator,VM vm,Module module,Path projectRoot,boolean renderReady,int width,int height,
                           GuestEventLoop loop,int frameBudget,long timeBudgetMillis,java.util.function.IntConsumer onFrame,
                           GuestThreadPriorities threadPriorities,DesktopGameWindow desktopWindow,java.util.function.BooleanSupplier needsPcm) {
        if(width<=0||height<=0) throw new IllegalArgumentException("Actual surface dimensions required");
        boolean freeSocialGoals=Boolean.getBoolean("monsterlife.freeSocialGoals");
        if(freeSocialGoals) SocialGoalPrices.enableZeroPriceButtons(emulator,module);
        // Native helpers are called by the original Activity before the renderer.
        // Activity constructs these wrappers first; constructors call nativeInit
        // solely to cache JNI class/method IDs used by later native callbacks.
        call(emulator,vm,"glsociallib/facebook/FacebookAndroidGLSocialLib","nativeInit()V");
        call(emulator,vm,"glsociallib/twitter/TwitterAndroidGLSocialLib","nativeInit()V");
        call(emulator,vm,"GLUtils/SUtils","nativeInit()V");
        call(emulator,vm,"GLUtils/Device","nativeInit()V");
        // Game.onStart/onActivityResult invokes C2DM Init after the Activity setup.
        // Its native entry registers class/method IDs and android.os.Bundle IDs.
        // Actual push token/credential operations remain unsupported and fail closed.
        call(emulator,vm,"PushNotification/C2DMAndroidUtils","nativeInit()V");
        // Original GetPhoneInfo is Java glue; GameJni serves actual host/GL queries.
        call(emulator,vm,"Game","nativeInit()V");
        // Game's Activity calls InAppBilling.init(this) during creation. The native
        // initializer caches Bundle class/method IDs used later by the offline
        // item-list path, even when no billing service is available. Supply an
        // Activity-typed guest object; no purchase, entitlement, or billing result
        // is synthesized here.
        DvmObject<?> activity=vm.resolveClass(GameJni.PACKAGE+"Game").newObject(new Object());
        call(emulator,vm,"iab/InAppBilling","nativeInit(Landroid/content/Context;)V",activity);
        if(!renderReady) {
            System.out.println("GAME_STAGE renderer_not_attempted_no_current_EGL_context");
            return;
        }
        call(emulator,vm,"GameRenderer","nativeInit(IIILjava/lang/String;)V",0,width,height,new StringObject(vm,"1.1.5"));
        call(emulator,vm,"GameRenderer","nativeResize(II)V",Math.max(width,height),Math.min(width,height));
        long start=System.nanoTime();
        GuestThreadPump threads=loop==null?null:new GuestThreadPump(emulator,threadPriorities);
        GameInput input=loop==null?null:GameInput.guest(emulator,vm,loop,width,height);
        if(desktopWindow!=null){if(input==null)throw new IllegalStateException("Desktop window needs the Guest event loop");desktopWindow.attachInput(input);}
        int autoTapCount=Integer.getInteger("monsterlife.autoTapCount",0);
        if(autoTapCount<0||autoTapCount>100)throw new IllegalArgumentException("autoTapCount must be 0..100");
        int autoTapInterval=Integer.getInteger("monsterlife.autoTapIntervalFrames",30);
        if(autoTapInterval<1)throw new IllegalArgumentException("autoTapIntervalFrames must be positive");
        int autoTapX=Integer.getInteger("monsterlife.autoTapX",width*3/4);
        int autoTapY=Integer.getInteger("monsterlife.autoTapY",height*4/5);
        GuestInputScript scriptedInputs=GuestInputScript.parse(System.getProperty("monsterlife.inputScript",""),width,height);
        StartupTrace.record("input_adapter_ready","surface_width",width,"surface_height",height,
            "scripted_taps",autoTapCount,"tap_interval_frames",autoTapInterval,"scripted_tap_x",autoTapX,"scripted_tap_y",autoTapY,
            "input_script_frames",scriptedInputs.size());
        for(int frame=1;frame<=frameBudget&&(desktopWindow==null||desktopWindow.isOpen());frame++){
            long frameStart=System.nanoTime();
            if(frame==Integer.getInteger("monsterlife.shakeAtFrame",-1) && input!=null)input.requestShake();
            if(input!=null)input.deliverShakeSample();
            if(loop!=null){loop.drainDue();loop.invokeGuest("nativeRender",()->call(emulator,vm,"GameRenderer","nativeRender()V"));}
            else call(emulator,vm,"GameRenderer","nativeRender()V");
            if(freeSocialGoals && frame>=90 && (frame-90)%60==0) SocialGoalPrices.apply(emulator,module);
            onFrame.accept(frame);
            if(desktopWindow!=null)desktopWindow.presentFrame();
            if(input!=null&&autoTapCount>0&&frame%autoTapInterval==0&&frame/autoTapInterval<=autoTapCount)
                input.postTap(autoTapX,autoTapY,width,height);
            GuestInputScript.Tap scripted=scriptedInputs.atFrame(frame);
            if(input!=null&&scripted!=null){
                if(scripted.holdMillis()>0)input.postHold(scripted.x(),scripted.y(),width,height,scripted.holdMillis());
                else input.postTap(scripted.x(),scripted.y(),width,height);
            }
            if(loop!=null){loop.drainDue();loop.invokeGuest("background_threads",()->{
                long pumpStart=System.nanoTime();
                do{threads.pump(1);}while(needsPcm.getAsBoolean() && System.nanoTime()-pumpStart<6_000_000L);
            });JniExtensions.reapThreadLocals(vm);loop.drainDue();}
            if(timeBudgetMillis>0&&(System.nanoTime()-start)/1_000_000>=timeBudgetMillis)break;
            if(loop!=null)try{loop.waitForWork(Math.max(0,16-(System.nanoTime()-frameStart)/1_000_000L));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException("Render loop interrupted",interrupted);}
        }
    }
    private GameStartup() {}
}
