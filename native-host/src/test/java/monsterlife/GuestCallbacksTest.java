package monsterlife;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.github.unidbg.linux.android.AndroidResolver;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class GuestCallbacksTest {
    @Test public void workerFailureCallsRealArmJniOnceAtOwnerSafePoint()throws Exception{
        var root=ElfRuntimeTest.root();
        try(var trace=new StartupTrace(root.resolve("logs/async-tests/arm-callback.jsonl"));
            var emulator=new StrictAndroidEmulator("async.callback",root.resolve("build/async-callback-fs").toFile(),List.of(new StrictDynarmicFactory()));
            var loop=new GuestEventLoop()){
            emulator.getMemory().setLibraryResolver(new AndroidResolver(19));
            var vm=emulator.createDalvikVM();
            var module=vm.loadLibrary(root.resolve("build/native-host-fixtures/libruntimefixture.so").toFile(),true).getModule();
            NativeHost.ensureReturned(emulator,"async fixture initializers");
            var callbacks=new GuestCallbacks(loop,emulator,vm);AtomicInteger delivered=new AtomicInteger();
            loop.submit("real-offline-task",()->{throw new java.net.UnknownHostException("No guest DNS resolver");},Duration.ofSeconds(2),result->{
                assertInstanceOf(java.net.UnknownHostException.class,result.error());
                callbacks.callStatic("test/Callback","onResult(IIJ)V",0,-1,40000L);delivered.incrementAndGet();
            });
            assertEquals(0,module.callFunction(emulator,"runtime_callback_count").intValue());
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while(delivered.get()==0&&System.nanoTime()<deadline){loop.drainDue();loop.waitForWork(5);}
            assertEquals(1,delivered.get());loop.drainDue();
            assertEquals(1,module.callFunction(emulator,"runtime_callback_count").intValue());
            assertEquals(0,module.callFunction(emulator,"runtime_callback_request").intValue());
            assertEquals(-1,module.callFunction(emulator,"runtime_callback_status").intValue());
            assertEquals(40000L,module.callFunction(emulator,"runtime_callback_backoff").longValue());
            NativeHost.ensureReturned(emulator,"async result inspection");
        }
    }
}
