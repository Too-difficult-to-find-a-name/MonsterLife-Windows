package monsterlife;

import com.github.unidbg.linux.android.dvm.*;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class JniExtensionsTest {
    @Test void realArmNonvirtualVaListDispatchesDeclaredMethodAndDecodesPromotedAlignedArguments()throws Exception {
        run(0,false);
    }
    @Test void invalidReceiverClassMethodReturnTypeStaticMethodAndNullVaListAreRejected()throws Exception {
        for(int mode:new int[]{1,2,3,4,5,6,8})run(mode,true);
    }
    private void run(int mode,boolean rejected)throws Exception {
        var root=ElfRuntimeTest.root();var log=root.resolve("logs/jni-extension/nonvirtual-"+mode+".jsonl");
        try(var trace=new StartupTrace(log);
            var emulator=new StrictAndroidEmulator("jni.extension",root.resolve("build/jni-extension-fs").toFile(),List.of(new StrictDynarmicFactory()))){
            VM vm=emulator.createDalvikVM();AtomicInteger calls=new AtomicInteger();
            vm.setJni(new AbstractJni(){
                @Override public int callIntMethodV(BaseVM base,DvmObject<?> receiver,String signature,VaList args){
                    assertEquals("test/Base->check(IJFDLjava/lang/Object;)I",signature);
                    assertEquals("test/Derived",receiver.getObjectType().getClassName());
                    assertEquals(7,args.getIntArg(0));assertEquals(0x1234567887654321L,args.getLongArg(1));
                    assertEquals(1.25f,args.getFloatArg(2));assertEquals(2.5,args.getDoubleArg(3));
                    assertSame(receiver,args.getObjectArg(4));calls.incrementAndGet();return 123;
                }
            });
            JniExtensions.install(vm,emulator);
            DvmClass declared=vm.resolveClass("test/Base"),other=vm.resolveClass("test/Unrelated");
            DvmObject<?> receiver=vm.resolveClass("test/Derived",declared).newObject("owned fixture receiver");
            if(mode==1)receiver=other.newObject("incompatible receiver");
            var module=emulator.loadLibrary(root.resolve("build/native-host-fixtures/libjnifixture.so").toFile(),true);
            int receiverId=vm.addLocalObject(receiver),classId=vm.addLocalObject(mode==2?other:declared),otherId=vm.addLocalObject(other);
            Number result=module.callFunction(emulator,"jni_nonvirtual_probe",vm.getJNIEnv(),receiverId,classId,otherId,mode);
            if(rejected){
                assertThrows(IllegalStateException.class,StartupTrace::check);assertEquals(0,calls.get());
                String evidence=Files.readString(log);assertTrue(evidence.contains("jni_nonvirtual_int_v"));
            }else{
                StartupTrace.check();NativeHost.ensureReturned(emulator,"ARM nonvirtual JNI fixture");
                assertEquals(123,result.intValue());assertEquals(1,calls.get());
                assertThrows(IllegalStateException.class,()->JniExtensions.install(vm,emulator));
            }
            JniExtensions.close(vm);
        }
    }
}
