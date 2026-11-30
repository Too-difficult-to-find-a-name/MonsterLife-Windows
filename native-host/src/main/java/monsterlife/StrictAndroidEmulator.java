package monsterlife;

import com.github.unidbg.arm.backend.BackendFactory;
import com.github.unidbg.file.linux.AndroidFileIO;
import com.github.unidbg.linux.android.AndroidARMEmulator;
import com.github.unidbg.memory.SvcMemory;
import com.github.unidbg.unix.UnixSyscallHandler;
import java.io.File;
import java.util.Collection;

/** Reuses upstream ELF/Bionic/CPU machinery with explicit syscall admission. */
public final class StrictAndroidEmulator extends AndroidARMEmulator {
    public StrictAndroidEmulator(String processName,File rootDir,Collection<BackendFactory> factories){
        super(processName,rootDir,factories);
    }
    @Override protected UnixSyscallHandler<AndroidFileIO> createSyscallHandler(SvcMemory memory){
        return new StrictSyscalls(memory);
    }
}
