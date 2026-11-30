package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.linux.android.dvm.VM;
import com.github.unidbg.linux.android.dvm.NonvirtualIntExtension;
import com.github.unidbg.linux.android.dvm.ThreadLocalReferenceStore;
import java.util.Map;

/** Explicit host-JNI extensions; never modifies a loaded game's machine code. */
public final class JniExtensions {
    public static void install(VM vm,Emulator<?> emulator){NonvirtualIntExtension.install(vm,emulator);ThreadLocalReferenceStore.install(vm,emulator);}
    public static void reapThreadLocals(VM vm){ThreadLocalReferenceStore.reap(vm);}
    public static Map<String,Object> localReferenceDiagnostics(VM vm){return ThreadLocalReferenceStore.diagnostics(vm);}
    public static void close(VM vm){ThreadLocalReferenceStore.close(vm);}
    private JniExtensions(){}
}
