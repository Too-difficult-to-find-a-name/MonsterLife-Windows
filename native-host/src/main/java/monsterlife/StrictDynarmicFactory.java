package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.thread.PopContextException;
import com.github.unidbg.arm.backend.Backend;
import com.github.unidbg.arm.backend.BackendException;
import com.github.unidbg.arm.backend.DynarmicFactory;
import com.github.unidbg.arm.backend.dynarmic.Dynarmic;
import com.github.unidbg.arm.backend.dynarmic.DynarmicBackend32;
import com.github.unidbg.thread.ThreadContextSwitchException;

/** Keeps upstream DBT, but makes faults persistent even if an upper layer catches them. */
public final class StrictDynarmicFactory extends DynarmicFactory {
    public StrictDynarmicFactory(){super(false);}
    @Override protected Backend newBackendInternal(Emulator<?> emulator,boolean is64Bit){
        if(is64Bit)throw new IllegalArgumentException("This host only admits ARM32");
        return new StrictDynarmicBackend32(emulator,new Dynarmic(false));
    }
    public static final class StrictDynarmicBackend32 extends DynarmicBackend32 {
        private final Emulator<?> owner;
        public StrictDynarmicBackend32(Emulator<?> emulator,Dynarmic dynarmic){super(emulator,dynarmic);owner=emulator;}
        @Override public void callSVC(long pc,int swi){
            StartupTrace.check();
            try {super.callSVC(pc,swi);}
            catch(ThreadContextSwitchException|PopContextException scheduling){throw scheduling;}
            catch(RuntimeException failure){StartupTrace.failure("guest_host_bridge",failure,owner);throw failure;}
        }
        @Override public void handleExceptionRaised(long pc,int exception){
            BackendException failure=new BackendException("Dynarmic guest exception "+exception+" at "+StartupTrace.hex(pc));
            StartupTrace.failure("guest_exception",failure,owner);emu_stop();throw failure;
        }
        @Override public void handleMemoryReadFailed(long address,int size){failMemory("read",address,size);}
        @Override public void handleMemoryWriteFailed(long address,int size){failMemory("write",address,size);}
        private void failMemory(String kind,long address,int size){
            BackendException failure=new BackendException("Guest unmapped "+kind+" at "+StartupTrace.hex(address)+" size="+size);
            StartupTrace.failure("guest_memory",failure,owner);emu_stop();throw failure;
        }
    }
}
