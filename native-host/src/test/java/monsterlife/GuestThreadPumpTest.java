package monsterlife;

import com.github.unidbg.AbstractEmulator;
import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import com.github.unidbg.thread.ThreadTask;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static unicorn.ArmConst.*;

/** Executes authored ARM code; checks full context restoration and real cooperative resumptions. */
public class GuestThreadPumpTest {
    static long[] registers(Emulator<?> e){
        int[] ids={UC_ARM_REG_R0,UC_ARM_REG_R1,UC_ARM_REG_R2,UC_ARM_REG_R3,UC_ARM_REG_R4,UC_ARM_REG_R5,UC_ARM_REG_R6,
            UC_ARM_REG_R7,UC_ARM_REG_R8,UC_ARM_REG_R9,UC_ARM_REG_R10,UC_ARM_REG_R11,UC_ARM_REG_R12,UC_ARM_REG_SP,UC_ARM_REG_LR,UC_ARM_REG_PC,UC_ARM_REG_CPSR};
        long[] result=new long[ids.length];for(int i=0;i<ids.length;i++)result[i]=e.getBackend().reg_read(ids[i]).longValue()&0xffffffffL;return result;
    }
    static final class Worker extends ThreadTask {
        final UnidbgPointer state,tls;final long address;final List<Integer> completed;
        Worker(Emulator<?> e,int id,long address,UnidbgPointer state,UnidbgPointer tls,List<Integer> completed){super(id,e.getReturnAddress());this.address=address;this.state=state;this.tls=tls;this.completed=completed;}
        @Override protected Number runThread(AbstractEmulator<?> e){
            e.getBackend().reg_write(UC_ARM_REG_SP,allocateStack(e).peer);
            e.getBackend().reg_write(UC_ARM_REG_R0,state.peer);
            e.getBackend().reg_write(UC_ARM_REG_C13_C0_3,tls.peer);
            e.getBackend().reg_write(UC_ARM_REG_LR,until);
            return e.emulate(address,until);
        }
        @Override public void setResult(Emulator<?> e,Number value){NativeHost.ensureReturned(e,"authored worker return");completed.add(value.intValue());}
        @Override public String toThreadString(){return "authored-context-worker-"+getId();}
    }
    @Test public void pendingWorkersRunAndRestoreMainRegistersTlsAndFp()throws Exception{
        Path root=ElfRuntimeTest.root(),logs=root.resolve("logs/guest-thread-pump");Files.createDirectories(logs);
        try(StartupTrace trace=new StartupTrace(logs.resolve("trace.jsonl"));
            StrictAndroidEmulator e=new StrictAndroidEmulator("thread.fixture",root.resolve("build/thread-pump-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            e.getSyscallHandler().setEnableThreadDispatcher(true);
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            var write=e.getSvcMemory().registerSvc(new ArmSvc("host_pump_write"){
                @Override public long handle(Emulator<?> emulator){output.write(0x41);return GuestThreadPump.yieldAfterHostWrite(emulator,1);}
            });
            e.getMemory().loadVirtualModule("libthreadhost.so",Map.of("host_pump_write",write));
            Module module=e.loadLibrary(root.resolve("build/native-thread-fixture/libthreadfixture.so").toFile(),true);
            assertEquals(write.peer,Integer.toUnsignedLong(module.findSymbolByName("pump_write_pointer",false).createPointer(e).getInt(0)),"Real data relocation to the host write bridge");
            MemoryBlock mainTls=e.getMemory().malloc(64,true),tls1=e.getMemory().malloc(64,true),tls2=e.getMemory().malloc(64,true),
                state1=e.getMemory().malloc(64,true),state2=e.getMemory().malloc(64,true),capture=e.getMemory().malloc(64,true);
            List<MemoryBlock> blocks=List.of(mainTls,tls1,tls2,state1,state2,capture);
            try{
                e.getBackend().reg_write(UC_ARM_REG_C13_C0_3,mainTls.getPointer().peer);
                module.callFunction(e,"pump_seed_fp");NativeHost.ensureReturned(e,"seed FP");
                module.callFunction(e,"pump_capture_fp_tls",capture.getPointer());NativeHost.ensureReturned(e,"capture FP/TLS");
                byte[] expectedFpTls=capture.getPointer().getByteArray(0,32);
                assertEquals(mainTls.getPointer().peer,Integer.toUnsignedLong(capture.getPointer().getInt(0)));
                long[] mainRegisters=registers(e);long mainStack=e.getMemory().getStackPoint();
                state1.getPointer().setInt(12,Integer.MAX_VALUE);state2.getPointer().setInt(12,Integer.MAX_VALUE);
                List<Integer> completed=new ArrayList<>();long workerAddress=module.findSymbolByName("pump_worker",false).getAddress();
                e.getThreadDispatcher().addThread(new Worker(e,9001,workerAddress,state1.getPointer(),tls1.getPointer(),completed));
                e.getThreadDispatcher().addThread(new Worker(e,9002,workerAddress,state2.getPointer(),tls2.getPointer(),completed));
                assertEquals(0,e.getThreadDispatcher().getTaskList().size(),"Test the upstream pending-only queue edge case");
                GuestThreadPump pump=new GuestThreadPump(e);
                for(int i=0;i<10&&(state1.getPointer().getInt(4)==0||state2.getPointer().getInt(4)==0);i++){
                    pump.pump(2);assertArrayEquals(mainRegisters,registers(e));assertEquals(mainStack,e.getMemory().getStackPoint());
                }
                assertTrue(state1.getPointer().getInt(4)>0);assertTrue(state2.getPointer().getInt(4)>0);
                assertEquals(tls1.getPointer().peer,Integer.toUnsignedLong(state1.getPointer().getInt(0)));
                assertEquals(tls2.getPointer().peer,Integer.toUnsignedLong(state2.getPointer().getInt(0)));
                assertEquals(1,state1.getPointer().getInt(8));assertEquals(1,state2.getPointer().getInt(8));
                state1.getPointer().setInt(12,state1.getPointer().getInt(4)+3);state2.getPointer().setInt(12,state2.getPointer().getInt(4)+3);
                pump.pump(100);assertArrayEquals(mainRegisters,registers(e));assertEquals(0,e.getThreadDispatcher().getTaskCount());
                assertEquals(List.of(77,77),completed);assertTrue(output.size()>=8);
                module.callFunction(e,"pump_capture_fp_tls",capture.getPointer());NativeHost.ensureReturned(e,"recapture FP/TLS");
                assertArrayEquals(expectedFpTls,capture.getPointer().getByteArray(0,32));
                assertFalse(pump.pump(2).ran());assertEquals(23,GuestThreadPump.yieldAfterHostWrite(e,23));
                Files.writeString(logs.resolve("result.json"),"{\"status\":\"passed\",\"pending_queue_bootstrap\":true,\"two_workers_progress\":true,\"main_gpr_cpsr_sp_pc\":true,\"main_tls_fpscr_d0_d15_d31\":true,\"write_yield_result\":1,\"worker_return\":77,\"hard_preemption\":false}");
            }finally{for(MemoryBlock block:blocks)block.free();}
        }
    }
}
