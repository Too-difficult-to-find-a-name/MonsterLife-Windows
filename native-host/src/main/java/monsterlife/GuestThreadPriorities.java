package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.thread.Task;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Android nice priorities attached to virtual guest TIDs, with scoped Windows worker mapping. */
public final class GuestThreadPriorities {
    private final Emulator<?> emulator;
    private final Map<Integer,Integer> priorities=new ConcurrentHashMap<>();
    public GuestThreadPriorities(Emulator<?> emulator){this.emulator=emulator;}
    private int currentTid(){Task task=emulator.get(Task.TASK_KEY);return task==null?emulator.getPid():task.getId();}
    public void setCurrent(int androidPriority){
        if(androidPriority < -20 || androidPriority > 19)throw new IllegalArgumentException("Android thread priority outside [-20,19]: "+androidPriority);
        int tid=currentTid();priorities.put(tid,androidPriority);
        StartupTrace.record("guest_thread_priority","tid",tid,"android_priority",androidPriority,
            "windows_mapping",windowsPriority(androidPriority),"scope","virtual guest scheduling metadata");
    }
    public int get(int tid){return priorities.getOrDefault(tid,0);}
    public static int windowsPriority(int androidPriority){
        if(androidPriority < -20 || androidPriority > 19)throw new IllegalArgumentException("Android thread priority outside [-20,19]");
        if(androidPriority<=-8)return Thread.MAX_PRIORITY;
        if(androidPriority<=-1)return Thread.NORM_PRIORITY+1;
        if(androidPriority<=4)return Thread.NORM_PRIORITY;
        if(androidPriority<=10)return Thread.NORM_PRIORITY-1;
        return Thread.MIN_PRIORITY;
    }
    /** Apply host scheduling only for the cooperative guest slice, then restore the owner thread. */
    public int enterSlice(){
        int previous=Thread.currentThread().getPriority();int selected=Thread.NORM_PRIORITY;
        for(Task task:emulator.getThreadDispatcher().getTaskList())selected=Math.max(selected,windowsPriority(get(task.getId())));
        Thread.currentThread().setPriority(selected);return previous;
    }
    public static void leaveSlice(int previous){Thread.currentThread().setPriority(previous);}
}
