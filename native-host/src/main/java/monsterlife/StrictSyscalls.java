package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.ARMEmulator;
import com.github.unidbg.arm.backend.Backend;
import com.github.unidbg.linux.ARM32SyscallHandler;
import com.github.unidbg.memory.SvcMemory;
import com.github.unidbg.thread.Task;
import com.github.unidbg.thread.ThreadContextSwitchException;
import com.github.unidbg.linux.thread.FutexWaiter;
import com.github.unidbg.thread.Waiter;
import unicorn.ArmConst;
import java.util.*;
import com.github.unidbg.file.IOResolver;
import com.github.unidbg.file.linux.AndroidFileIO;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import com.github.unidbg.signal.SignalOps;
import com.github.unidbg.signal.UnixSigSet;

/** Unknown or known-placeholder system calls fail instead of reporting success. */
public final class StrictSyscalls extends ARM32SyscallHandler {
    private static final Set<Integer> ADMITTED=new HashSet<>(Arrays.asList(
        1,3,4,5,6,10,12,19,20,33,38,39,41,45,63,78,85,91,93,120,122,125,126,140,146,162,168,172,175,183,192,
        186,195,196,197,199,200,201,202,217,220,221,224,240,248,263,266,281,283,294,322,323,327,328,330,334,336,0xf0005));
    private long calls;
    private final Map<Long,String> virtualMemoryNames=new LinkedHashMap<>();
    private final Map<Integer,Long> inheritedSignalMasks=new HashMap<>();
    private static final long UNBLOCKABLE=(1L<<(9-1))|(1L<<(19-1));
    private GameFiles gameFiles;
    private final GuestOfflineSockets offlineSockets=new GuestOfflineSockets(GuestNetworkPolicy.isolatedOffline());
    public StrictSyscalls(SvcMemory memory){super(memory);setEnableThreadDispatcher(true);}
    @Override public void addIOResolver(IOResolver<AndroidFileIO> resolver){
        if(resolver instanceof GameFiles){
            if(gameFiles!=null&&gameFiles!=resolver)throw new IllegalStateException("Guest cwd already bound to a mount table");
            gameFiles=(GameFiles)resolver;
        }
        super.addIOResolver(resolver);
    }
    public static boolean admitted(int number){return ADMITTED.contains(number);}
    @Override public void hook(Backend backend,int intno,int swi,Object user){
        Emulator<?> emulator=(Emulator<?>)user;
        Task activeTask=emulator.get(Task.TASK_KEY);
        if(activeTask!=null&&!activeTask.isMainThread()){
            Long inherited=inheritedSignalMasks.remove(activeTask.getId());
            if(inherited!=null&&activeTask.getSigMaskSet()==null)activeTask.setSigMaskSet(new UnixSigSet(inherited));
        }
        if(intno==ARMEmulator.EXCP_UDEF || intno==ARMEmulator.EXCP_BKPT){
            UnsupportedOperationException failure=new UnsupportedOperationException("Guest unsupported instruction/breakpoint "+intno);
            StartupTrace.unimplemented("ARM instruction","exception "+intno,failure.getMessage());
            StartupTrace.failure("guest_instruction",failure,emulator);throw failure;
        }
        int number=backend.reg_read(ArmConst.UC_ARM_REG_R7).intValue();
        // Nonzero SVCs are registered ABI bridges; upstream validates their IDs.
        if(intno==ARMEmulator.EXCP_SWI && swi==0 && number!=0){
            long lr=backend.reg_read(ArmConst.UC_ARM_REG_LR).longValue();
            if(++calls<=20000)StartupTrace.record("syscall","number",number,"lr",StartupTrace.location(emulator,lr),
                "r0",StartupTrace.hex(backend.reg_read(ArmConst.UC_ARM_REG_R0).longValue()),
                "r1",StartupTrace.hex(backend.reg_read(ArmConst.UC_ARM_REG_R1).longValue()));
            if(!admitted(number)){
                UnsupportedOperationException failure=new UnsupportedOperationException("Unimplemented/rejected ARM syscall "+number);
                StartupTrace.unimplemented("ARM syscall",Integer.toString(number),failure.getMessage());
                StartupTrace.failure("syscall",failure,emulator);throw failure;
            }
            if(number==10){
                var pointer=emulator.getContext().getPointerArg(0);
                int rc=-14;
                if(pointer!=null && gameFiles!=null){
                    String name=guestPath(pointer);
                    rc=name==null?-36:gameFiles.unlink(name);
                    StartupTrace.record("guest_unlink","path",name,"result",rc);
                }
                backend.reg_write(ArmConst.UC_ARM_REG_R0,rc);
                return;
            }
            if(number==38){
                if(gameFiles==null){backend.reg_write(ArmConst.UC_ARM_REG_R0,-38);return;}
                var ctx=emulator.getContext();
                var old=ctx.getPointerArg(0);
                var dest=ctx.getPointerArg(1);
                int rc=-14;
                if(old!=null && dest!=null){
                    String from=guestPath(old),to=guestPath(dest);
                    if(from==null || to==null){backend.reg_write(ArmConst.UC_ARM_REG_R0,-36);return;}
                    rc=gameFiles.rename(from,to);
                    StartupTrace.record("guest_rename","from",from,"to",to,"result",rc);
                }
                backend.reg_write(ArmConst.UC_ARM_REG_R0,rc);
                return;
            }
            Integer offlineResult=offlineSockets.handle(emulator,number,fdMap,this::getMinFd);
            if(offlineResult!=null){backend.reg_write(ArmConst.UC_ARM_REG_R0,offlineResult);return;}
            if(number==126||number==175){
                backend.reg_write(ArmConst.UC_ARM_REG_R0,signalMask(emulator,number==175));return;
            }
            if(number==266){backend.reg_write(ArmConst.UC_ARM_REG_R0,filesystemStat(emulator));return;}
            if(number==122){backend.reg_write(ArmConst.UC_ARM_REG_R0,hostIdentity(emulator));return;}
            if(number==120){
                long inherited=mask(signalOwner(emulator));
                super.hook(backend,intno,swi,user);
                int child=backend.reg_read(ArmConst.UC_ARM_REG_R0).intValue();
                if(child>0)inheritedSignalMasks.put(child,inherited);
                return;
            }
            if(number==12||number==183){
                if(gameFiles==null)throw new UnsupportedOperationException("Guest cwd has no mounted filesystem");
                int result;
                if(number==12){
                    com.sun.jna.Pointer pointer=emulator.getContext().getPointerArg(0);
                    if(pointer==null)result=-14;
                    else{
                        java.io.ByteArrayOutputStream path=new java.io.ByteArrayOutputStream();
                        boolean terminated=false;
                        try{
                            for(int i=0;i<4096;i++){int ch=pointer.getByte(i)&255;if(ch==0){terminated=true;break;}path.write(ch);}
                            result=terminated?gameFiles.changeDirectory(path.toString(StandardCharsets.UTF_8)):-36;
                        }catch(com.github.unidbg.arm.backend.BackendException fault){result=-14;}
                    }
                }else{
                    byte[] cwd=(gameFiles.currentDirectory()+'\0').getBytes(StandardCharsets.UTF_8);
                    long capacity=backend.reg_read(ArmConst.UC_ARM_REG_R1).longValue()&0xffffffffL;
                    long address=backend.reg_read(ArmConst.UC_ARM_REG_R0).longValue()&0xffffffffL;
                    if(capacity<cwd.length)result=-34;
                    else if(address==0)result=-14;
                    else{
                        try{backend.mem_write(address,cwd);result=cwd.length;}
                        catch(com.github.unidbg.arm.backend.BackendException fault){result=-14;}
                    }
                    StartupTrace.record("guest_getcwd","cwd",gameFiles.currentDirectory(),"capacity",capacity,"kernel_result",result);
                }
                backend.reg_write(ArmConst.UC_ARM_REG_R0,result);return;
            }
            if(number==224){ // Main guest task has a real virtual process identity, never TID zero.
                Task task=emulator.get(Task.TASK_KEY);
                backend.reg_write(ArmConst.UC_ARM_REG_R0,task==null?emulator.getPid():task.getId());return;
            }
            if(number==220){
                int advice=backend.reg_read(ArmConst.UC_ARM_REG_R2).intValue();
                // Linux KSM/page-discard semantics are not implemented by this
                // Windows memory manager. Report EINVAL, never pretend success.
                StartupTrace.record("madvise_unavailable","advice",advice,"kernel_result",-22);
                backend.reg_write(ArmConst.UC_ARM_REG_R0,-22);return;
            }
            if(number==186){
                StartupTrace.record("sigaltstack_unavailable","kernel_result",-38);
                backend.reg_write(ArmConst.UC_ARM_REG_R0,-38);return; // ENOSYS: no guest signal delivery yet.
            }
            if(number==172){
                int option=backend.reg_read(ArmConst.UC_ARM_REG_R0).intValue();
                if(option!=0x53564d41 || backend.reg_read(ArmConst.UC_ARM_REG_R1).intValue()!=0)
                    throw new UnsupportedOperationException("Unimplemented prctl option "+Integer.toHexString(option));
                long address=backend.reg_read(ArmConst.UC_ARM_REG_R2).longValue()&0xffffffffL;
                long size=backend.reg_read(ArmConst.UC_ARM_REG_R3).longValue()&0xffffffffL;
                long namePointer=backend.reg_read(ArmConst.UC_ARM_REG_R4).longValue()&0xffffffffL;
                if((address&4095)!=0 || size==0 || address+size>0x100000000L){backend.reg_write(ArmConst.UC_ARM_REG_R0,-22);return;}
                // PR_SET_VMA_ANON_NAME is observable guest VMA metadata, not an
                // allocation or a claim that Windows implements Linux prctl.
                long cursor=address;
                while(cursor<address+size){
                    final long probe=cursor;
                    com.github.unidbg.memory.MemoryMap map=emulator.getMemory().getMemoryMap().stream()
                        .filter(m->m.base<=probe && probe<m.base+m.size).findFirst().orElse(null);
                    if(map==null){backend.reg_write(ArmConst.UC_ARM_REG_R0,-12);return;}
                    cursor=Math.min(address+size,map.base+map.size);
                }
                StringBuilder name=new StringBuilder();
                if(namePointer!=0)for(int i=0;i<80;i++){
                    int ch=backend.mem_read(namePointer+i,1)[0]&255;
                    if(ch==0)break;
                    if(i==79 || ch<32 || ch>126){backend.reg_write(ArmConst.UC_ARM_REG_R0,-22);return;}
                    name.append((char)ch);
                }
                virtualMemoryNames.put(address,name.toString());
                StartupTrace.record("vma_named","address",StartupTrace.hex(address),"size",size,"name",name.toString());
                backend.reg_write(ArmConst.UC_ARM_REG_R0,0);return;
            }
            if(number==263){
                int clock=backend.reg_read(ArmConst.UC_ARM_REG_R0).intValue();
                if(clock==3)throw new UnsupportedOperationException("Guest thread CPU clock is not implemented");
            }
        }
        super.hook(backend,intno,swi,user);
    }
    private SignalOps signalOwner(Emulator<?> emulator){
        Task task=emulator.get(Task.TASK_KEY);
        return task==null||task.isMainThread()?emulator.getThreadDispatcher():task;
    }
    private int filesystemStat(Emulator<?> e){
        if(gameFiles==null)throw new UnsupportedOperationException("statfs64 requires an explicit guest mount table");
        if(e.getContext().getIntArg(1)!=88)return -22;
        long address=Integer.toUnsignedLong(e.getContext().getIntArg(0)),output=Integer.toUnsignedLong(e.getContext().getIntArg(2));
        java.io.ByteArrayOutputStream raw=new java.io.ByteArrayOutputStream();boolean terminated=false;
        for(int i=0;i<4096;i++){
            if(!mapped(e,address+i,1,1))return -14;
            int ch=e.getBackend().mem_read(address+i,1)[0]&255;if(ch==0){terminated=true;break;}raw.write(ch);
        }
        if(!terminated)return -36;
        GameFiles.FilesystemStat actual=gameFiles.filesystemStat(raw.toString(StandardCharsets.UTF_8));
        if(actual.errno()!=0)return -actual.errno();
        if(!mapped(e,output,88,2))return -14;
        var stat=new com.github.unidbg.linux.struct.StatFS32(e.getMemory().pointer(output));
        if(stat.size()!=88)throw new IllegalStateException("Unexpected host JNA ARM statfs64 size: "+stat.size());
        e.getBackend().mem_write(output,new byte[88]);
        stat.f_type=actual.hostType().equalsIgnoreCase("NTFS")?0x5346544e:0;
        stat.f_bsize=stat.f_frsize=(int)actual.blockSize();stat.f_blocks=actual.totalBytes()/actual.blockSize();
        stat.f_bfree=actual.freeBytes()/actual.blockSize();stat.f_bavail=actual.usableBytes()/actual.blockSize();
        stat.f_files=-1;stat.f_ffree=-1; // FileStore does not expose inode counts; no invented count.
        stat.f_fsid=new int[]{0,0};stat.f_namelen=0; // Unavailable metadata, explicitly not guessed.
        stat.f_flags=actual.readOnly()?1:0;stat.pack();
        StartupTrace.record("guest_statfs64","guest",actual.guest(),"host_type",actual.hostType(),"block_size",actual.blockSize(),
            "total_bytes",actual.totalBytes(),"unallocated_bytes",actual.freeBytes(),"usable_bytes",actual.usableBytes(),
            "read_only",actual.readOnly(),"inode_counts_available",false,"name_limit_available",false,"struct_bytes",stat.size());
        return 0;
    }
    private int hostIdentity(Emulator<?> e){
        long output=Integer.toUnsignedLong(e.getContext().getIntArg(0));
        if(!mapped(e,output,6*65,2))return -14;
        String node=System.getenv("COMPUTERNAME"),os=System.getProperty("os.name"),release=System.getProperty("os.version");
        if(node==null||node.isEmpty()||os==null||release==null)return -5;
        String[] fields={os,node,release,os+" "+release+" "+System.getProperty("os.arch"),"armv7l",""};
        byte[] bytes=new byte[6*65];
        for(int i=0;i<fields.length;i++){
            byte[] text=fields[i].getBytes(StandardCharsets.UTF_8);
            int length=Math.min(64,text.length);
            // Preserve a UTF-8 character boundary when a host field needs truncation.
            while(length<text.length&&length>0&&(text[length]&0xc0)==0x80)length--;
            System.arraycopy(text,0,bytes,i*65,length);
        }
        e.getBackend().mem_write(output,bytes);
        StartupTrace.record("guest_uname","sysname",os,"release",release,"machine","armv7l","identity_kind","Windows host / ARM guest compatibility identity","hostname_logged",false,"domainname_available",false);
        return 0;
    }
    private static String guestPath(com.sun.jna.Pointer pointer){
        byte[] buffer=new byte[4096];
        for(int i=0;i<buffer.length;i++){
            buffer[i]=pointer.getByte(i);
            if(buffer[i]==0)return new String(buffer,0,i,StandardCharsets.UTF_8);
        }
        return null;
    }
    private static long mask(SignalOps owner){return owner.getSigMaskSet()==null?0:owner.getSigMaskSet().getMask();}
    private static boolean mapped(Emulator<?> e,long address,int length,int permission){
        if(address==0||address+length>0x100000000L)return false;
        // AndroidElfLoader directly maps its RW main/thread stack arena without adding MemoryMap entries.
        long stackTop=e.getMemory().getStackBase();
        if(address>=stackTop-e.getMemory().getStackSize()&&address+length<=stackTop&&(permission&~3)==0)return true;
        long cursor=address;
        while(cursor<address+length){
            final long probe=cursor;
            var region=e.getMemory().getMemoryMap().stream().filter(m->m.base<=probe&&probe<m.base+m.size&&(m.prot&permission)==permission).findFirst().orElse(null);
            if(region==null)return false;cursor=Math.min(address+length,region.base+region.size);
        }
        return true;
    }
    private int signalMask(Emulator<?> e,boolean realtime){
        var context=e.getContext();int how=context.getIntArg(0),width=realtime?8:4;
        if(realtime&&context.getIntArg(3)!=8)return -22; // Linux kernel sigset_t, not Bionic's legacy typedef.
        long input=Integer.toUnsignedLong(context.getIntArg(1)),output=Integer.toUnsignedLong(context.getIntArg(2));
        SignalOps owner=signalOwner(e);long previous=mask(owner),next=previous;
        if(input!=0){
            if(!mapped(e,input,width,1))return -14;
            ByteBuffer bytes=ByteBuffer.wrap(e.getBackend().mem_read(input,width)).order(ByteOrder.LITTLE_ENDIAN);
            long requested=(realtime?bytes.getLong():Integer.toUnsignedLong(bytes.getInt()))&~UNBLOCKABLE;
            switch(how){case 0:next=previous|requested;break;case 1:next=previous&~requested;break;case 2:next=realtime?requested:(previous&0xffffffff00000000L)|requested;break;default:return -22;}
            next&=~UNBLOCKABLE;
            // Pending signal delivery is outside the admitted compatibility surface. Never drop it.
            long pending=owner.getSigPendingSet()==null?0:owner.getSigPendingSet().getMask();
            if((pending&previous&~next)!=0)throw new UnsupportedOperationException("Unblocking a pending guest signal requires signal delivery");
            owner.setSigMaskSet(new UnixSigSet(next));
        }
        // Kernel applies set before copying oldset, including the oldset EFAULT case.
        if(output!=0){
            if(!mapped(e,output,width,2))return -14;
            ByteBuffer bytes=ByteBuffer.allocate(width).order(ByteOrder.LITTLE_ENDIAN);
            if(realtime)bytes.putLong(previous);else bytes.putInt((int)previous);
            e.getBackend().mem_write(output,bytes.array());
        }
        Task task=e.get(Task.TASK_KEY);
        StartupTrace.record("guest_signal_mask","tid",task==null?e.getPid():task.getId(),"width",width,"how",how,
            "query",input==0,"old_mask",Long.toUnsignedString(previous,16),"new_mask",Long.toUnsignedString(next,16),"signal_delivery",false);
        return 0;
    }
    @Override protected int futex(Emulator<?> emulator){
        int operation=emulator.getContext().getIntArg(1)&127;
        int count=emulator.getContext().getIntArg(2);
        com.sun.jna.Pointer address=emulator.getContext().getPointerArg(0);
        if(operation==0){
            if(address.getInt(0)!=count)return -11; // EAGAIN is the specified value-mismatch result.
            if(emulator.getThreadDispatcher().getRunningTask()==null)
                throw new UnsupportedOperationException("FUTEX_WAIT without a scheduler task");
            return super.futex(emulator);
        }
        if(operation==1){
            if(count<0)return -22;
            if(count==0)return 0;
            int awakened=0;
            for(Task task:emulator.getThreadDispatcher().getTaskList()){
                Waiter waiter=task.getWaiter();
                if(waiter instanceof FutexWaiter && ((FutexWaiter)waiter).wakeUp(address)){
                    awakened++;if(awakened>=count)break;
                }
            }
            if(awakened>0)throw new ThreadContextSwitchException().setReturnValue(awakened);
            return 0; // Exactly zero waiters awakened; not upstream's unconditional one.
        }
        throw new UnsupportedOperationException("Unimplemented futex operation "+operation);
    }
}
