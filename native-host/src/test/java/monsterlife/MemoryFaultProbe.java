package monsterlife;

import java.nio.file.*;
import java.util.List;

/** Runs only as a subprocess: the pinned native backend may terminate on a fault. */
public final class MemoryFaultProbe {
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args[0]);
        try(StartupTrace trace=new StartupTrace(root.resolve("logs/native-host-fixtures/memory-fault.jsonl"));
            StrictAndroidEmulator emulator=new StrictAndroidEmulator("fault",root.resolve("build/native-host-fault-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            var code=emulator.getMemory().mmap(4096,7);
            // Authored LDR r0,[r0]; BX lr, never extracted from the game.
            code.write(0,new byte[]{0,0,(byte)0x90,(byte)0xe5,0x1e,(byte)0xff,0x2f,(byte)0xe1},0,8);
            StartupTrace.record("unmapped_probe_begin","guest_address","0x40000000","function",StartupTrace.hex(code.peer));
            emulator.eFunc(code.peer,0x40000000);
            NativeHost.ensureReturned(emulator,"unmapped fixture");
            throw new IllegalStateException("Unmapped probe unexpectedly returned");
        }
    }
}
