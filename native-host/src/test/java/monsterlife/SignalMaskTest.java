package monsterlife;

import com.github.unidbg.Module;
import com.github.unidbg.linux.android.AndroidResolver;
import com.github.unidbg.memory.MemoryBlock;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class SignalMaskTest {
    static final class Session implements AutoCloseable {
        final StrictAndroidEmulator emulator;final Module module;final StartupTrace trace;final MemoryBlock bytes;
        Session(String name)throws Exception{
            Path root=ElfRuntimeTest.root();trace=new StartupTrace(root.resolve("logs/signal-mask/"+name+".jsonl"));
            emulator=new StrictAndroidEmulator("signal.fixture",root.resolve("build/signal-mask-fs").toFile(),List.of(new StrictDynarmicFactory()));
            emulator.getMemory().setLibraryResolver(new AndroidResolver(19));emulator.getSyscallHandler().setEnableThreadDispatcher(true);
            module=emulator.loadLibrary(root.resolve("build/native-host-fixtures/libruntimefixture.so").toFile(),true);
            bytes=emulator.getMemory().malloc(64,true);
        }
        int call(String name,Object...args){int result=module.callFunction(emulator,name,args).intValue();NativeHost.ensureReturned(emulator,name);return result;}
        int syscall(int nr,int how,Object input,Object output,int size){return call("runtime_raw_sigmask",nr,how,input,output,size);}
        int pointer(int offset){return (int)(bytes.getPointer().peer+offset);}
        int field(String name){return module.findSymbolByName(name,false).createPointer(emulator).getInt(0);}
        public void close()throws Exception{try{bytes.free();emulator.close();}finally{trace.close();}}
    }
    @Test public void legacyQueryBlockUnblockRestoreAndUnblockableBits()throws Exception{
        try(Session s=new Session("legacy")){
            var p=s.bytes.getPointer();p.setLong(8,-1);
            assertEquals(0,s.syscall(126,99,0,s.pointer(8),0));assertEquals(0,p.getInt(8));assertEquals(-1,p.getInt(12));
            int killStop=(1<<8)|(1<<18),user1=1<<9,user2=1<<11;
            p.setInt(0,killStop|user1);assertEquals(0,s.syscall(126,0,s.pointer(0),s.pointer(8),0));assertEquals(0,p.getInt(8));
            p.setInt(0,user2);assertEquals(0,s.syscall(126,0,s.pointer(0),s.pointer(8),0));assertEquals(user1,p.getInt(8));
            p.setInt(0,user1);assertEquals(0,s.syscall(126,1,s.pointer(0),s.pointer(8),0));assertEquals(user1|user2,p.getInt(8));
            assertEquals(0,s.syscall(126,123,0,s.pointer(8),0));assertEquals(user2,p.getInt(8));
            p.setInt(0,0);assertEquals(0,s.syscall(126,2,s.pointer(0),s.pointer(8),0));assertEquals(user2,p.getInt(8));
            assertEquals(-22,s.syscall(126,99,s.pointer(0),s.pointer(8),0));
            assertEquals(-14,s.syscall(126,0,0x40000000,0,0));assertEquals(-14,s.syscall(126,0,0,0x40000000,0));
            p.setInt(0,user1);assertEquals(-14,s.syscall(126,2,s.pointer(0),0x40000000,0));
            assertEquals(0,s.syscall(126,0,0,s.pointer(8),0));assertEquals(user1,p.getInt(8)); // set precedes oldset EFAULT
            s.emulator.getThreadDispatcher().setSigPendingSet(new com.github.unidbg.signal.UnixSigSet(user1));
            p.setInt(0,user2);assertEquals(0,s.syscall(126,0,s.pointer(0),0,0));
            assertEquals(user1,s.emulator.getThreadDispatcher().getSigPendingSet().getMask()); // mask updates do not clear pending
            p.setInt(0,user1);
            assertThrows(RuntimeException.class,()->s.syscall(126,1,s.pointer(0),0,0));
            assertEquals(user1|user2,s.emulator.getThreadDispatcher().getSigMaskSet().getMask());
            assertEquals(user1,s.emulator.getThreadDispatcher().getSigPendingSet().getMask());
        }
    }
    @Test public void realtimeWidthAliasesAndLegacyUnsignedBit31()throws Exception{
        try(Session s=new Session("rt")){
            var p=s.bytes.getPointer();long high=1L<<48,low=1L<<31;
            p.setLong(0,high|low|(1L<<8)|(1L<<18));p.setLong(8,0x1122334455667788L);
            assertEquals(-22,s.syscall(175,2,s.pointer(0),s.pointer(8),4));assertEquals(0x1122334455667788L,p.getLong(8));
            assertEquals(0,s.syscall(175,2,s.pointer(0),s.pointer(0),8));assertEquals(0,p.getLong(0)); // aliased set/oldset
            assertEquals(0,s.syscall(175,99,0,s.pointer(8),8));assertEquals(high|low,p.getLong(8));
            p.setInt(0,1<<9);assertEquals(0,s.syscall(126,0,s.pointer(0),s.pointer(8),0));assertEquals((int)low,p.getInt(8));
            assertEquals(0,s.syscall(175,0,0,s.pointer(8),8));assertEquals(high|low|(1L<<9),p.getLong(8));
            p.setInt(0,(int)low);assertEquals(0,s.syscall(126,2,s.pointer(0),0,0));
            assertEquals(0,s.syscall(175,0,0,s.pointer(8),8));assertEquals(high|low,p.getLong(8)); // legacy changes low word only
        }
    }
    @Test public void bionicSetjmpLongjmpActuallyRestoresSavedMask()throws Exception{
        try(Session s=new Session("setjmp")){assertEquals(37,s.call("runtime_signal_setjmp"));}
    }
    @Test public void bionicPthreadInheritsThenSeparatelyChangesItsMask()throws Exception{
        try(Session s=new Session("pthread")){
            s.bytes.getPointer().setInt(0,1<<9);assertEquals(0,s.syscall(126,2,s.pointer(0),0,0));
            assertEquals(0,s.call("runtime_signal_thread_start"));
            GuestThreadPump pump=new GuestThreadPump(s.emulator);
            for(int i=0;i<10&&s.field("runtime_signal_thread_done")==0;i++)pump.pump(5);
            assertEquals(1,s.field("runtime_signal_thread_done"));assertEquals(1<<9,s.field("runtime_signal_thread_before"));assertEquals(1<<11,s.field("runtime_signal_thread_after"));
            assertEquals(0,s.syscall(126,0,0,s.pointer(8),0));assertEquals(1<<9,s.bytes.getPointer().getInt(8));
            assertEquals(0,s.call("runtime_signal_thread_join"));
        }
    }
}
