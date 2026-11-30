package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.ArmSvc;
import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class StrictTraceTest {
    @Test public void numericMetadataKeysAreValidJsonAndFailurePersists() throws Exception {
        Path path=ElfRuntimeTest.root().resolve("logs/native-host-fixtures/trace-schema.jsonl");
        try(StartupTrace trace=new StartupTrace(path)){
            trace.event("counts","by_type",Map.of(23,49611,22,327));
            StartupTrace.latch(new UnsupportedOperationException("test failure"));
            assertThrows(IllegalStateException.class,StartupTrace::check);
            assertThrows(IllegalStateException.class,StartupTrace::check);
        }
        var json=JsonParser.parseString(Files.readAllLines(path).get(0)).getAsJsonObject();
        assertEquals(49611,json.getAsJsonObject("by_type").get("23").getAsInt());
        assertDoesNotThrow(StartupTrace::check);
    }
    @Test public void swallowedGuestHostExceptionCannotPassReturnGate() throws Exception {
        Path root=ElfRuntimeTest.root();
        try(StartupTrace trace=new StartupTrace(root.resolve("logs/native-host-fixtures/swallowed-error.jsonl"));
            StrictAndroidEmulator emulator=new StrictAndroidEmulator("failure-test",root.resolve("build/failure-test-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            var service=emulator.getSvcMemory().registerSvc(new ArmSvc("test_unsupported"){
                @Override public long handle(Emulator<?> e){throw new UnsupportedOperationException("authored interface failure");}
            });
            emulator.eFunc(service.peer); // Upstream may catch and convert the exception to -1.
            assertThrows(IllegalStateException.class,()->NativeHost.ensureReturned(emulator,"negative test"));
        }
    }
    @Test public void unknownCriticalSyscallIsNotAdmitted(){
        assertFalse(StrictSyscalls.admitted(999999));
        assertFalse(StrictSyscalls.admitted(67)); // signal handler registration not claimed implemented
        assertTrue(StrictSyscalls.admitted(220)); // explicit unavailable-advice errno handler
    }
    @Test public void unimplementedInterfacesAreCountedAndStackTraceIsPersisted() throws Exception {
        Path path=ElfRuntimeTest.root().resolve("logs/native-host-fixtures/unimplemented.jsonl");
        try(StartupTrace trace=new StartupTrace(path)){
            StartupTrace.unimplemented("JNI","android.example.Service->start()V","no verified adapter");
            StartupTrace.unimplemented("JNI","android.example.Service->start()V","no verified adapter");
            assertEquals(1,StartupTrace.unimplementedCount());
            assertEquals(2L,StartupTrace.unimplementedSnapshot().get(0).get("occurrences"));
            StartupTrace.failure("test",new UnsupportedOperationException("stack evidence"),null);
        }
        List<String> lines=Files.readAllLines(path);
        assertTrue(lines.stream().anyMatch(line->line.contains("interface_unimplemented")));
        assertTrue(lines.stream().anyMatch(line->line.contains("stack_trace")&&line.contains("stack evidence")));
    }
}
