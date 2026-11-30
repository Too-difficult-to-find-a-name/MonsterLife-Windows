package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.ArmSvc;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class JniLocalReferencesTest {
    @Test void workerLocalsSurviveMainCleanupThenDeleteAndThreadExitReclaimThem()throws Exception{
        var root=ElfRuntimeTest.root();
        try(var trace=new StartupTrace(root.resolve("logs/jni-extension/thread-locals.jsonl"));
            var emulator=new StrictAndroidEmulator("jni.locals",root.resolve("build/jni-locals-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            var vm=emulator.createDalvikVM();JniExtensions.install(vm,emulator);
            var module=vm.loadLibrary(root.resolve("build/native-host-fixtures/libjnifixture.so").toFile(),true).getModule();
            var type=vm.resolveClass("test/Locals");
            vm.resolveClass("[B");
            int globals=(Integer)JniExtensions.localReferenceDiagnostics(vm).get("global_reference_handles");
            var yield=emulator.getSvcMemory().registerSvc(new ArmSvc(){
                @Override public long handle(Emulator<?> e){return GuestThreadPump.yieldAfterHostWrite(e,0);}
            });
            var state=emulator.getMemory().malloc(32,true);var tls=emulator.getMemory().malloc(64,true);
            try{
                state.getPointer().setPointer(0,vm.getJNIEnv());state.getPointer().setPointer(4,yield);
                List<Integer> returns=new ArrayList<>();
                emulator.getThreadDispatcher().addThread(new GuestThreadPumpTest.Worker(emulator,9101,
                    module.findSymbolByName("jni_local_worker",false).getAddress(),state.getPointer(),tls.getPointer(),returns));
                GuestThreadPump pump=new GuestThreadPump(emulator);pump.pump(2);
                assertEquals(1,state.getPointer().getInt(8));
                assertEquals(1,JniExtensions.localReferenceDiagnostics(vm).get("worker_local_references"));
                type.callStaticJniMethod(emulator,"mainCleanup()V");NativeHost.ensureReturned(emulator,"main local cleanup");
                JniExtensions.reapThreadLocals(vm);
                assertEquals(1,JniExtensions.localReferenceDiagnostics(vm).get("worker_local_references"));
                state.getPointer().setInt(12,1);pump.pump(2);
                assertEquals(2,state.getPointer().getInt(8));assertEquals(1,state.getPointer().getInt(16));
                assertEquals(0,JniExtensions.localReferenceDiagnostics(vm).get("worker_local_references"));
                state.getPointer().setInt(12,2);pump.pump(20);JniExtensions.reapThreadLocals(vm);
                assertEquals(List.of(77),returns);assertEquals(0,JniExtensions.localReferenceDiagnostics(vm).get("worker_threads"));
                assertEquals(globals,JniExtensions.localReferenceDiagnostics(vm).get("global_reference_handles"));
                assertTrue(((Long)JniExtensions.localReferenceDiagnostics(vm).get("released_local_objects"))>=2);
                assertEquals(1,type.callStaticJniMethodInt(emulator,"frames()I"));
                StartupTrace.check();NativeHost.ensureReturned(emulator,"local frame preservation/global ownership");
                assertEquals(globals,JniExtensions.localReferenceDiagnostics(vm).get("global_reference_handles"));
            }finally{JniExtensions.close(vm);state.free();tls.free();}
        }
    }
}
