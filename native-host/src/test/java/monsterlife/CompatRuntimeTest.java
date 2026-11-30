package monsterlife;

import com.github.unidbg.Module;
import com.github.unidbg.linux.LinuxModule;
import com.github.unidbg.linux.android.AndroidResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ARM Bionic/libm with strict syscall dispatch; no hosted function stubs. */
public class CompatRuntimeTest {
    private static final byte[] PAYLOAD={77,76,32,66,105,111,110,105,99,0,(byte)255,17,42};
    private static Path root(){return ElfRuntimeTest.root();}
    private static final class Session implements AutoCloseable {
        final StrictAndroidEmulator emulator;final Module module;final StartupTrace trace;final Path filesystem;
        Session(String name)throws Exception{
            Path root=root();filesystem=root.resolve("build/compat-runtime-fs/"+name);Files.createDirectories(filesystem);
            trace=new StartupTrace(root.resolve("logs/compat-runtime/"+name+".jsonl"));
            emulator=new StrictAndroidEmulator("compat.runtime."+name,filesystem.toFile(),List.of(new StrictDynarmicFactory()));
            emulator.getMemory().setLibraryResolver(new AndroidResolver(19));
            emulator.getSyscallHandler().addIOResolver(new GameFiles(root,filesystem));
            module=emulator.loadLibrary(root.resolve("build/native-host-fixtures/libruntimefixture.so").toFile(),true);
            NativeHost.ensureReturned(emulator,"runtime fixture initialization");
            assertTrue(emulator.getBackend().getClass().getName().contains("StrictDynarmic"));
            assertTrue(((LinuxModule)module).getUnresolvedSymbol().isEmpty());
        }
        Number call(String symbol,Object...arguments){Number result=module.callFunction(emulator,symbol,arguments);NativeHost.ensureReturned(emulator,symbol);return result;}
        public void close()throws Exception{try{emulator.close();}finally{trace.close();}}
    }
    @Test public void realBionicMemoryAndReallocation()throws Exception{
        try(Session s=new Session("memory")){
            for(int length:new int[]{1,17,257,4096,16384}){
                int expected=5381;for(int i=0;i<length;i++)expected=(expected*33)^((93+i*17)&255);
                assertEquals(expected,s.call("runtime_memory",length,93).intValue());
            }
            assertEquals(0,s.call("runtime_calloc_realloc").intValue());
        }
    }
    @Test public void realBionicFileWriteSeekReadAndErrno()throws Exception{
        try(Session s=new Session("files")){
            String prefix="/sdcard/gameloft/games/GloftMKHM/";
            Path file=s.filesystem.resolve("game-data/runtime-fixture.bin");
            Files.createDirectories(file.getParent());Files.write(file,new byte[257]);
            assertEquals(PAYLOAD.length,s.call("runtime_file",prefix+"runtime-fixture.bin").intValue());
            assertArrayEquals(PAYLOAD,Files.readAllBytes(file));
            assertEquals(2,s.call("runtime_missing_file",prefix+"does-not-exist-"+System.nanoTime()).intValue());
        }
    }
    @Test public void realArmLibmSoftfpArgumentsAndReturns()throws Exception{
        try(Session s=new Session("math")){
            for(double value:new double[]{0.0,0.125,1.25,-2.0,10.0}){
                double expected=StrictMath.sin(value)+StrictMath.sqrt(value*value+1)+StrictMath.pow(value,3);
                double actual=Double.longBitsToDouble(s.call("runtime_math",value).longValue());
                assertEquals(expected,actual,Math.max(1e-12,Math.abs(expected)*1e-12));
            }
        }
    }
    @Test public void realBionicPrivateSaveWriteIsIsolatedFromExternalData()throws Exception{
        try(Session s=new Session("private-save")){
            Path outside=s.filesystem.resolve("game-data/runtime-fixture.bin");
            Files.write(outside,new byte[]{42});
            String guest=GameFiles.SAVE_DIRECTORY+"/runtime-fixture.bin";
            assertEquals(PAYLOAD.length,s.call("runtime_file",guest).intValue());
            assertArrayEquals(PAYLOAD,Files.readAllBytes(s.filesystem.resolve("private-files/runtime-fixture.bin")));
            assertArrayEquals(new byte[]{42},Files.readAllBytes(outside));
            var output=s.emulator.getMemory().malloc(256,true);
            try{
                assertEquals(PAYLOAD.length,s.call("runtime_cwd",GameFiles.SAVE_DIRECTORY,output.getPointer(),256).intValue());
                assertEquals(GameFiles.SAVE_DIRECTORY,output.getPointer().getString(0));
                assertArrayEquals(PAYLOAD,Files.readAllBytes(s.filesystem.resolve("private-files/cwd-relative.bin")));
            }finally{output.free();}
        }
    }
    @Test public void realGuestCwdRelativeOpenAndErrnos()throws Exception{
        try(Session s=new Session("cwd")){
            String directory="/sdcard/gameloft/games/GloftMKHM";
            Files.createDirectories(s.filesystem.resolve("game-data/inside"));
            var output=s.emulator.getMemory().malloc(256,true);
            try{
                assertEquals(PAYLOAD.length,s.call("runtime_cwd",directory+"/inside/..",output.getPointer(),256).intValue());
                assertEquals(directory,output.getPointer().getString(0));
                assertArrayEquals(PAYLOAD,Files.readAllBytes(s.filesystem.resolve("game-data/cwd-relative.bin")));
                assertEquals(0,s.call("runtime_cwd_errors").intValue());
                assertEquals(0,s.call("runtime_current_cwd",output.getPointer(),256).intValue());
                assertEquals(directory,output.getPointer().getString(0));
            }finally{output.free();}
        }
    }
    @Test @Timeout(value=20,unit=TimeUnit.SECONDS,threadMode=Timeout.ThreadMode.SEPARATE_THREAD)
    public void realPthreadCallbackJoinAndMutex()throws Exception{
        try(Session s=new Session("thread")){
            assertEquals(192,s.call("runtime_thread").intValue());
        }
    }
}
