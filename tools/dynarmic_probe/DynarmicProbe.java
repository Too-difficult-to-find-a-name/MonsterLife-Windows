import java.nio.file.Files;
import java.nio.file.Path;
import com.github.unidbg.arm.backend.dynarmic.Dynarmic;
import com.github.unidbg.arm.backend.dynarmic.DynarmicCallback;

/** Isolated A32 function probe. No ELF loader, Android services or interpreter fallback. */
public final class DynarmicProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 8) throw new IllegalArgumentException("dll code data r0 r1 r2 r3 output-data");
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        byte[] code = Files.readAllBytes(Path.of(args[1]));
        byte[] data = Files.readAllBytes(Path.of(args[2]));
        if (code.length > 0x1000 || data.length > 0x1000) throw new IllegalArgumentException("page limit");
        try (Dynarmic cpu = new Dynarmic(false)) {
            final boolean[] stopped = {false};
            final int[] callbacks = {0};
            cpu.setDynarmicCallback(new DynarmicCallback() {
                public void callSVC(long pc, int swi) {
                    callbacks[0]++;
                    if (pc != 0x3004 || swi != 0x51) throw new IllegalStateException("Unexpected SVC");
                    stopped[0] = true;
                    cpu.emu_stop();
                }
                public boolean handleInterpreterFallback(long pc, int count) {
                    cpu.emu_stop();
                    throw new IllegalStateException("Interpreter fallback is forbidden: " + pc);
                }
                public void handleExceptionRaised(long pc, int exception) {
                    cpu.emu_stop();
                    throw new IllegalStateException("Unexpected guest exception: " + pc + "/" + exception);
                }
                public void handleMemoryReadFailed(long address, int size) {
                    cpu.emu_stop();
                    throw new IllegalStateException("Unmapped read: " + address);
                }
                public void handleMemoryWriteFailed(long address, int size) {
                    cpu.emu_stop();
                    throw new IllegalStateException("Unmapped write: " + address);
                }
            });
            cpu.mem_map(0x1000, 0x1000, 5);
            cpu.mem_map(0x2000, 0x1000, 3);
            cpu.mem_map(0x3000, 0x1000, 5);
            cpu.mem_map(0x4000, 0x1000, 3);
            cpu.mem_write(0x1000, code);
            cpu.mem_write(0x2000, data);
            // Our own return sentinel: SVC #0x51. Never reaches an Android service.
            cpu.mem_write(0x3000, new byte[] {0x51, 0, 0, (byte)0xef});
            for (int i=0; i<4; i++) cpu.reg_write32(i, Long.parseUnsignedLong(args[3+i]));
            cpu.reg_write32(13, 0x4ff0);
            cpu.reg_write32(14, 0x3000);
            cpu.emu_start(0x1000);
            if (!stopped[0] || callbacks[0] != 1) throw new IllegalStateException("Did not return once");
            long result = Integer.toUnsignedLong(cpu.reg_read32(0));
            Files.write(Path.of(args[7]), cpu.mem_read(0x2000, data.length));
            System.out.println("{\"r0\":" + result + ",\"sentinel_calls\":" + callbacks[0]
                + ",\"interpreter_fallbacks\":0,\"host_arch\":\"" + System.getProperty("os.arch") + "\"}");
        }
    }
}
