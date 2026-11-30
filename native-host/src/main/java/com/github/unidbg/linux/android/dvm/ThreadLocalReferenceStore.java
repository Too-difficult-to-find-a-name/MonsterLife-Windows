package com.github.unidbg.linux.android.dvm;

import com.github.unidbg.Emulator;
import com.github.unidbg.Svc;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.thread.Task;
import com.github.unidbg.thread.ThreadContextSwitchException;
import com.sun.jna.Pointer;
import java.util.*;
import monsterlife.StartupTrace;

/** Task-owned JNI locals. Outside a JNI service, the VM exposes only main locals.
 * This prevents upstream main-call cleanup from freeing suspended worker refs.
 * Uses pinned package APIs; no reflection, permanent globals or game patching.
 */
public final class ThreadLocalReferenceStore implements AutoCloseable {
    private static final Map<VM,ThreadLocalReferenceStore> STORES=new WeakHashMap<>();
    private static final class Scope {
        final Map<Integer,BaseVM.ObjRef> refs=new HashMap<>();
        final Deque<Set<Integer>> frames=new ArrayDeque<>();
        DvmObject<?> throwable;
    }
    private final BaseVM vm;
    private final Emulator<?> emulator;
    private final Thread owner=Thread.currentThread();
    private final Map<Task,Scope> workers=new IdentityHashMap<>();
    private final Scope main=new Scope();
    private final Set<Integer> classAliases=new HashSet<>();
    private Scope active;
    private Map<Integer,BaseVM.ObjRef> hiddenMain;
    private int alias=Integer.MIN_VALUE;
    private long deleted;
    private boolean closed;
    private ThreadLocalReferenceStore(BaseVM vm,Emulator<?> emulator){this.vm=vm;this.emulator=emulator;}
    public static void install(VM vm,Emulator<?> emulator){
        if(!(vm instanceof DalvikVM base)||!emulator.is32Bit())throw new IllegalArgumentException("ARM32 VM required");
        if(STORES.containsKey(vm))throw new IllegalStateException("Thread local JNI store already installed");
        ThreadLocalReferenceStore store=new ThreadLocalReferenceStore(base,emulator);store.wrapTable();STORES.put(vm,store);
    }
    public static void reap(VM vm){ThreadLocalReferenceStore store=STORES.get(vm);if(store!=null)store.reap();}
    public static void close(VM vm){ThreadLocalReferenceStore store=STORES.remove(vm);if(store!=null)store.close();}
    public static Map<String,Object> diagnostics(VM vm){ThreadLocalReferenceStore store=STORES.get(vm);return store==null?Map.of():store.diagnostics();}
    private void checkOwner(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("JNI local-reference owner/lifecycle violation");}
    private Task worker(){var task=emulator.getThreadDispatcher().getRunningTask();return task instanceof Task t&&!t.isMainThread()?t:null;}
    private void wrapTable(){
        Pointer table=vm.getJNIEnv().getPointer(0);
        // Pinned DalvikVM 0.9.9 provides 234 slots, including GetModule.
        for(int slot=4;slot<234;slot++){
            final int entry=slot;Pointer stub=table.getPointer(slot*4L);
            int instruction=stub.getInt(0),trailer=stub.getInt(4);
            if((instruction&0xff000000)!=0xef000000||(trailer!=0xe12fff1e&&trailer!=0xe49df004))
                throw new IllegalStateException("Unsupported JNI service trampoline at slot "+slot);
            Svc original=emulator.getSvcMemory().getSvc(instruction&0xffffff);
            if(original==null)throw new IllegalStateException("Missing JNI service at slot "+slot);
            Pointer replacement=emulator.getSvcMemory().registerSvc(new ArmSvc(){
                @Override public long handle(Emulator<?> current){return dispatch(entry,original);}
            });
            // ArmHook(false) pushes its jump address in handle(), requiring
            // pop {pc}; retain that ABI trailer rather than replacing it by bx lr.
            replacement.setInt(4,trailer);table.setPointer(slot*4L,replacement);
        }
        // Upstream leaves JavaVM.DetachCurrentThread as an invalid placeholder.
        vm.getJavaVM().getPointer(0).setPointer(5*4L,emulator.getSvcMemory().registerSvc(new ArmSvc(){
            @Override public long handle(Emulator<?> current){
                checkOwner();Task task=worker();if(task==null)throw new IllegalStateException("Cannot detach host-owned main JNI invocation");
                Scope removed=workers.remove(task);if(removed!=null)dispose(removed);return 0;
            }
        }));
        StartupTrace.record("jni_thread_locals_installed","wrapped_entries",230,"permanent_global_promotion",false);
    }
    private long dispatch(int slot,Svc original){
        checkOwner();if(active!=null)throw new IllegalStateException("Nested JNI local-reference scope");
        reapWorkers();Task task=worker();Scope scope=task==null?main:workers.computeIfAbsent(task,k->new Scope());
        DvmObject<?> mainThrowable=vm.throwable;
        if(task!=null){
            hiddenMain=new HashMap<>(vm.localObjectMap);vm.localObjectMap.clear();vm.localObjectMap.putAll(scope.refs);vm.throwable=scope.throwable;
        }
        active=scope;
        try{
            var args=emulator.getContext();
            if(slot==19){if(args.getIntArg(1)<0)throw new IllegalArgumentException("Negative local frame capacity");scope.frames.push(new HashSet<>(vm.localObjectMap.keySet()));return 0;}
            if(slot==20){
                if(scope.frames.isEmpty())throw new IllegalStateException("PopLocalFrame without PushLocalFrame");
                int resultId=args.getIntArg(1);DvmObject<?> result=resultId==0?null:vm.getObject(resultId);
                if(resultId!=0&&result==null)throw new IllegalArgumentException("Invalid PopLocalFrame result");
                Set<Integer> outer=scope.frames.pop();
                List<BaseVM.ObjRef> removed=new ArrayList<>();
                for(int id:new HashSet<>(vm.localObjectMap.keySet()))if(!outer.contains(id)){removed.add(vm.localObjectMap.remove(id));removeClassAlias(id);}
                int preserved=result==null?0:newAlias(result);
                removed.forEach(this::releaseIfUnreferenced);return preserved;
            }
            if(slot==23){
                int id=args.getIntArg(1);if(id==0)return 0;
                BaseVM.ObjRef ref=vm.localObjectMap.remove(id);
                if(ref==null)throw new IllegalArgumentException("DeleteLocalRef does not name a local reference in this thread");
                removeClassAlias(id);
                releaseIfUnreferenced(ref);return 0;
            }
            if(slot==24){
                int first=args.getIntArg(1),second=args.getIntArg(2);
                DvmObject<?> a=vm.getObject(first),b=vm.getObject(second);
                if((first!=0&&a==null)||(second!=0&&b==null))throw new IllegalArgumentException("IsSameObject with invalid reference");
                return a==b?1:0;
            }
            if(slot==25){
                int id=args.getIntArg(1);if(id==0)return 0;DvmObject<?> object=vm.getObject(id);
                if(object==null)throw new IllegalArgumentException("NewLocalRef with invalid reference");return newAlias(object);
            }
            long result=original.handle(emulator);
            // Upstream caches classes globally but these JNI APIs return local
            // handles. Materialize that ownership before DeleteLocalRef sees it.
            if((slot==6||slot==10||slot==15||slot==31)&&result!=0){
                DvmObject<?> object=vm.getObject((int)result);
                if(object==null)throw new IllegalStateException("JNI object result has no backing object");
                vm.localObjectMap.putIfAbsent((int)result,new BaseVM.ObjRef(object,false));
            }
            return result;
        }catch(ThreadContextSwitchException cooperative){throw cooperative;}
        catch(RuntimeException failure){StartupTrace.failure("jni_thread_locals",failure,emulator);throw failure;}
        finally{
            if(task!=null){scope.refs.clear();scope.refs.putAll(vm.localObjectMap);scope.throwable=vm.throwable;
                vm.localObjectMap.clear();vm.localObjectMap.putAll(hiddenMain);vm.throwable=mainThrowable;hiddenMain=null;}
            active=null;
        }
    }
    private int newAlias(DvmObject<?> object){
        int id;
        do{if(alias==-1)throw new IllegalStateException("JNI local alias space exhausted");id=alias++;}
        while(vm.getObject(id)!=null||vm.classMap.containsKey(id));
        vm.localObjectMap.put(id,new BaseVM.ObjRef(object,false));
        if(object instanceof DvmClass type){vm.classMap.put(id,type);classAliases.add(id);}
        return id;
    }
    private void removeClassAlias(int id){if(classAliases.remove(id))vm.classMap.remove(id);}
    private boolean contains(Map<Integer,BaseVM.ObjRef> refs,DvmObject<?> object){return refs.values().stream().anyMatch(ref->ref.obj==object);}
    private void releaseIfUnreferenced(BaseVM.ObjRef ref){
        if(ref==null)return;DvmObject<?> object=ref.obj;
        if(contains(vm.localObjectMap,object)||contains(vm.globalObjectMap,object)||contains(vm.weakGlobalObjectMap,object))return;
        if(hiddenMain!=null&&contains(hiddenMain,object))return;
        for(Scope scope:workers.values())if(scope!=active&&(contains(scope.refs,object)||scope.throwable==object))return;
        if(vm.throwable==object)return;
        object.onDeleteRef();deleted++;
    }
    private void dispose(Scope scope){
        List<BaseVM.ObjRef> refs=new ArrayList<>(scope.refs.values());
        if(scope.throwable!=null)refs.add(new BaseVM.ObjRef(scope.throwable,false));
        for(int id:scope.refs.keySet())removeClassAlias(id);
        scope.refs.clear();scope.frames.clear();scope.throwable=null;
        Set<DvmObject<?>> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        for(BaseVM.ObjRef ref:refs)if(seen.add(ref.obj))releaseIfUnreferenced(ref);
    }
    private void reapWorkers(){
        var live=emulator.getThreadDispatcher().getTaskList();var running=emulator.getThreadDispatcher().getRunningTask();
        // A scope is created only after a task actually executes JNI, so a task
        // absent from both the active list and running slot has exited, not just
        // waited in the dispatcher's never-started pending queue.
        for(Task task:new ArrayList<>(workers.keySet()))if(task.isFinish()||(task!=running&&!live.contains(task))){Scope scope=workers.remove(task);dispose(scope);}
    }
    public void reap(){
        checkOwner();if(active!=null)throw new IllegalStateException("Reap inside JNI handler");reapWorkers();
        for(int id:new HashSet<>(classAliases))if(!vm.localObjectMap.containsKey(id)&&workers.values().stream().noneMatch(scope->scope.refs.containsKey(id)))removeClassAlias(id);
        if(vm.localObjectMap.isEmpty())main.frames.clear();
    }
    private Map<String,Object> diagnostics(){checkOwner();return Map.of("worker_threads",workers.size(),
        "worker_local_references",workers.values().stream().mapToInt(scope->scope.refs.size()).sum(),
        "released_local_objects",deleted,"global_reference_handles",vm.globalObjectMap.size());}
    @Override public void close(){
        checkOwner();if(active!=null)throw new IllegalStateException("Close inside JNI handler");
        for(Task task:new ArrayList<>(workers.keySet()))dispose(workers.remove(task));
        for(int id:new HashSet<>(classAliases))removeClassAlias(id);main.frames.clear();closed=true;
    }
}
