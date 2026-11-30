package com.github.unidbg.linux.android.dvm;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.pointer.UnidbgPointer;
import com.github.unidbg.thread.ThreadContextSwitchException;
import com.sun.jna.Pointer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import monsterlife.StartupTrace;

/** Self-authored adapter using unidbg 0.9.9's package API, without reflection.
 * Upstream API source: zhkl0228/unidbg (Apache-2.0), DalvikVM/DvmMethod/VaList32.
 * Only missing CallNonvirtualIntMethodV is installed. V decoding is delegated
 * to the pinned upstream ARM32 va_list decoder, not copied implementation.
 */
public final class NonvirtualIntExtension {
    private static final int SLOT=80;
    private static final Map<VM,Boolean> INSTALLED=Collections.synchronizedMap(new WeakHashMap<>());
    public static void install(VM vm,Emulator<?> emulator){
        if(!(vm instanceof DalvikVM base)||!emulator.is32Bit())throw new IllegalArgumentException("Pinned ARM32 DalvikVM required");
        synchronized(INSTALLED){
            if(INSTALLED.containsKey(vm))throw new IllegalStateException("JNI nonvirtual extension already installed");
            Pointer env=vm.getJNIEnv(),table=env.getPointer(0);
            if(!(env instanceof UnidbgPointer)||table==null)throw new IllegalStateException("JNIEnv table unavailable");
            Pointer previous=table.getPointer(SLOT*4L);
            Pointer bridge=emulator.getSvcMemory().registerSvc(new ArmSvc(){
                private long calls;
                @Override public long handle(Emulator<?> current){
                    try {
                        if(current!=emulator)throw new IllegalStateException("JNI VM/emulator mismatch");
                        var context=current.getContext();
                        long suppliedEnv=Integer.toUnsignedLong(context.getIntArg(0));
                        if(suppliedEnv!=((UnidbgPointer)env).toUIntPeer())throw new IllegalArgumentException("Invalid JNIEnv for nonvirtual call");
                        DvmObject<?> receiver=base.getObject(context.getIntArg(1));
                        DvmClass declared=base.classMap.get(context.getIntArg(2));
                        if(receiver==null||receiver.getObjectType()==null)throw new IllegalArgumentException("Invalid nonvirtual receiver");
                        if(declared==null)throw new IllegalArgumentException("Invalid nonvirtual declaring class");
                        if(!receiver.getObjectType().isInstance(declared))throw new IllegalArgumentException("Nonvirtual receiver is incompatible with declaring class");
                        int methodId=context.getIntArg(3);
                        // Upstream hashes IDs from class/name/descriptor without
                        // staticness. Reject an ambiguous ID present in both maps,
                        // not merely whichever map happened to be queried first.
                        if(declared.getStaticMethod(methodId)!=null)throw new IllegalArgumentException("Static or ambiguous method ID used for a nonvirtual instance call");
                        DvmMethod method=declared.getMethod(methodId);
                        if(method==null||method.isStatic()||method.isConstructor())throw new IllegalArgumentException("Invalid nonvirtual instance method ID");
                        if(!declared.isInstance(method.getDvmClass()))throw new IllegalArgumentException("Method ID does not belong to declaring class hierarchy");
                        if(!method.getArgs().endsWith(")I"))throw new IllegalArgumentException("Nonvirtual Int entry used for a different return type");
                        // Unlike ordinary CallIntMethodV, nonvirtual has an extra
                        // jclass parameter. Word 4 and va_list both reside on stack.
                        UnidbgPointer arguments=context.getPointerArg(4);
                        if(arguments==null&&method.decodeArgsShorty().length!=0)throw new IllegalArgumentException("Null va_list with nonempty method arguments");
                        if(++calls<=8)StartupTrace.record("jni_nonvirtual_int_v","method",method.getSignature(),
                            "receiver_class",receiver.getObjectType().getClassName(),"declaring_class",declared.getClassName(),"argument_word",4);
                        return method.callIntMethodV(receiver,new VaList32(current,base,arguments,method));
                    }catch(ThreadContextSwitchException cooperative){throw cooperative;}
                    catch(RuntimeException failure){StartupTrace.failure("jni_nonvirtual_int_v",failure,current);throw failure;}
                }
            });
            table.setPointer(SLOT*4L,bridge);
            INSTALLED.put(vm,true);
            StartupTrace.record("jni_extension_installed","entry","CallNonvirtualIntMethodV","slot",SLOT,
                "previous_host_entry",String.valueOf(previous),"replacement_host_entry",String.valueOf(bridge),"guest_library_modified",false);
        }
    }
    private NonvirtualIntExtension(){}
}
