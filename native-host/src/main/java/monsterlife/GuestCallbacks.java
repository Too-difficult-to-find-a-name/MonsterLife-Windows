package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.linux.android.dvm.VM;

/** Reusable JNI callback gateway. Host workers must post through GuestEventLoop first. */
public final class GuestCallbacks {
    private final GuestEventLoop loop;private final Emulator<?> emulator;private final VM vm;
    public GuestCallbacks(GuestEventLoop loop,Emulator<?> emulator,VM vm){this.loop=loop;this.emulator=emulator;this.vm=vm;}
    public void callStatic(String type,String signature,Object... arguments){
        loop.invokeGuest(type+"->"+signature,()->{
            StartupTrace.record("guest_callback_enter","class",type,"method",signature,"owner_thread",Thread.currentThread().getName());
            vm.resolveClass(type).callStaticJniMethod(emulator,signature,arguments);
            NativeHost.ensureReturned(emulator,"callback "+type+"->"+signature);
            StartupTrace.record("guest_callback_return","class",type,"method",signature);
        });
    }
}
