package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.linux.LinuxModule;
import com.github.unidbg.pointer.UnidbgPointer;
import com.github.unidbg.spi.InitFunctionListener;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Actual two-DSO ARM fixtures: load/relocate/construct/cross ABI on Windows Dynarmic. */
public class ElfRuntimeTest {
    static Path root(){Path p=Path.of("").toAbsolutePath();return Files.exists(p.resolve("native-host"))?p:p.getParent();}
    @Test public void loadTwoLibrariesAndCrossAbi() throws Exception {
        Path root=root(),output=root.resolve("logs/native-host-fixtures");Files.createDirectories(output);
        try(StartupTrace trace=new StartupTrace(output.resolve("trace.jsonl"));
            StrictAndroidEmulator emulator=new StrictAndroidEmulator("fixture",root.resolve("build/native-host-fixture-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            assertTrue(emulator.getBackend().getClass().getName().contains("Dynarmic"));
            Map<String,UnidbgPointer> services=new HashMap<>();
            List<String> calls=new ArrayList<>(),inits=new ArrayList<>();
            services.put("host_sum6",emulator.getSvcMemory().registerSvc(new ArmSvc("host_sum6"){
                @Override public long handle(Emulator<?> e){long sum=0;for(int i=0;i<6;i++)sum+=ArmAbi.word(e.getContext(),i);calls.add("sum6");return sum;}
            }));
            services.put("host_mix64",emulator.getSvcMemory().registerSvc(new ArmSvc("host_mix64"){
                @Override public long handle(Emulator<?> e){
                    var c=e.getContext();assertEquals(9,ArmAbi.word(c,0));assertEquals(0x1234567887654321L,ArmAbi.aligned64(c,2));assertEquals(17,ArmAbi.word(c,4));
                    calls.add("mix64");return ArmAbi.return64(e,ArmAbi.aligned64(c,2)^((ArmAbi.word(c,0)<<32)|ArmAbi.word(c,4)));
                }
            }));
            services.put("host_fp",emulator.getSvcMemory().registerSvc(new ArmSvc("host_fp"){
                @Override public long handle(Emulator<?> e){var c=e.getContext();assertEquals(1.25,ArmAbi.float64(c,0));assertEquals(2.5f,ArmAbi.float32(c,2));calls.add("fp");return ArmAbi.return64(e,Double.doubleToRawLongBits(ArmAbi.float64(c,0)+ArmAbi.float32(c,2)));}
            }));
            emulator.getMemory().loadVirtualModule("libhost-fixture.so",services);
            emulator.getMemory().addModuleListener((e,m)->m.setInitFunctionListener(new InitFunctionListener(){
                public void onPreCallInitFunction(Module module,long address,int index){StartupTrace.record("fixture_init_enter","module",module.name,"address",address);}
                public void onPostCallInitFunction(Module module,long address,int index){NativeHost.ensureReturned(e,"fixture constructor");inits.add(module.name);}
            }));
            Module main=emulator.loadLibrary(root.resolve("build/native-host-fixtures/libfixture.so").toFile(),true);
            assertTrue(((LinuxModule)main).getUnresolvedSymbol().isEmpty());
            assertEquals(List.of("libfixturedep.so","libfixture.so"),inits);
            assertEquals(42,call(emulator,main,"get_observed").intValue());
            assertEquals(0,call(emulator,main,"get_bss").intValue());
            assertEquals(7,call(emulator,main,"get_relocated_value").intValue());
            assertEquals(121,call(emulator,main,"bridge_probe").intValue());
            assertEquals(0x1234567887654321L^((9L<<32)|17),call(emulator,main,"bridge_mix_probe").longValue());
            assertEquals(3.75,Double.longBitsToDouble(call(emulator,main,"bridge_fp_probe").longValue()));
            assertEquals(0,call(emulator,main,"stack_alignment_probe").intValue());
            assertEquals(List.of("sum6","mix64","fp"),calls);
            assertTrue(main.getRegions().stream().anyMatch(r->(r.perms&4)!=0));
            assertTrue(main.getRegions().stream().anyMatch(r->(r.perms&2)!=0));
            Files.writeString(output.resolve("result.json"),"{\"status\":\"passed\",\"backend\":\"Dynarmic\",\"two_libraries\":true,\"dependency_init_order\":true,\"bss\":true,\"pointer_relocation\":true,\"six_word_abi\":true,\"aligned_uint64\":true,\"softfp_double_float\":true,\"stack_alignment\":true}");
        }
    }
    static Number call(Emulator<?> e,Module m,String name){Number r=m.callFunction(e,name);NativeHost.ensureReturned(e,"fixture "+name);return r;}
    @Test public void originalMountRejectsWritesAndTraversal() throws Exception {
        Path root=root();GameFiles files=new GameFiles(root,root.resolve("build/native-host-file-test"));
        String prefix="/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM/";
        assertEquals(13,files.resolve(null,prefix+"main.obb",1).errno);
        assertEquals(13,files.resolve(null,prefix+"../secret",0).errno);
        assertEquals(2,files.resolve(null,prefix+"missing.obb",0).errno);
    }
    @Test public void guestMemoryFaultCannotBecomeSuccess() throws Exception {
        Path root=root(),logs=root.resolve("logs/native-host-fixtures");Files.createDirectories(logs);
        String javaBinary=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
        String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        Process child=new ProcessBuilder(javaBinary,"--enable-native-access=ALL-UNNAMED","-Dorg.slf4j.simpleLogger.defaultLogLevel=warn","-cp",classpath,
            "monsterlife.MemoryFaultProbe",root.toString()).redirectErrorStream(true).redirectOutput(logs.resolve("memory-fault-child.log").toFile()).start();
        boolean finished=child.waitFor(20,java.util.concurrent.TimeUnit.SECONDS);
        if(!finished)child.destroyForcibly();
        assertTrue(finished,"Memory-fault child exceeded deadline");
        assertNotEquals(0,child.exitValue(),"Unmapped guest access must never report success");
        String evidence=Files.readString(logs.resolve("memory-fault-child.log"));
        assertTrue(evidence.contains("0x40000000"),evidence);
        assertTrue(evidence.contains("MemoryRead32")||evidence.contains("Guest unmapped"),evidence);
        String callback=Files.readString(logs.resolve("memory-fault.jsonl"));
        assertTrue(callback.contains("guest_memory")&&callback.contains("Guest unmapped read at 0x40000000"),callback);
        Files.writeString(logs.resolve("memory-fault-result.json"),"{\"status\":\"rejected\",\"child_exit\":"+child.exitValue()+",\"guest_address\":\"0x40000000\",\"failure_callback_recorded\":true,\"limitation\":\"This upstream native backend aborts the worker after recording an unmapped-read callback; process isolation is required, callback recovery is not claimed\"}");
    }
    @Test public void elfAuditRejectsWrongFormat() throws Exception {
        assertThrows(IllegalArgumentException.class,()->new RelocationAudit(root().resolve("native-host/pom.xml")));
    }
}
