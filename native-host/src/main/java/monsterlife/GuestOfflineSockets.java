package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.backend.Backend;
import com.github.unidbg.arm.backend.BackendException;
import com.github.unidbg.file.linux.AndroidFileIO;
import com.github.unidbg.file.linux.BaseAndroidFileIO;
import com.sun.jna.Pointer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntSupplier;

/** Real guest descriptor lifecycle, with no java.net sockets or host DNS calls. */
public final class GuestOfflineSockets {
    private final GuestNetworkPolicy policy;
    private final Set<Integer> allocatedDescriptors=new HashSet<>();
    public GuestOfflineSockets(GuestNetworkPolicy policy){this.policy=policy;}
    /** Returns a Linux ARM kernel result, or null for an unrelated syscall. */
    public Integer handle(Emulator<?> emulator,int number,Map<Integer,AndroidFileIO> files,IntSupplier nextFd){
        if(number==6){
            int fd=emulator.getContext().getIntArg(0);AndroidFileIO file=files.get(fd);
            if(file instanceof Endpoint){files.remove(fd);file.close();return 0;}
            if(file==null&&allocatedDescriptors.contains(fd))return -9;
            return null;
        }
        if(number==281){
            int domain=emulator.getContext().getIntArg(0),type=emulator.getContext().getIntArg(1),protocol=emulator.getContext().getIntArg(2);
            int error=policy.socketError(domain,type,protocol);if(error!=0){trace("socket_rejected","domain",domain,"type",type,"protocol",protocol,"result",-error);return -error;}
            int fd=nextFd.getAsInt();if(fd<0||files.containsKey(fd))throw new IllegalStateException("Invalid guest descriptor allocation");
            files.put(fd,new Endpoint(fd,domain,type,protocol));allocatedDescriptors.add(fd);trace("socket_created","fd",fd,"domain",domain,"type",type,"protocol",protocol,"host_socket",false);return fd;
        }
        if(number==283){
            int fd=emulator.getContext().getIntArg(0);AndroidFileIO file=files.get(fd);
            if(file==null)return -9;if(!(file instanceof Endpoint))return -88;
            try{return file.connect(emulator.getContext().getPointerArg(1),emulator.getContext().getIntArg(2));}
            catch(BackendException fault){return -14;}
        }
        if(number==294){
            int fd=emulator.getContext().getIntArg(0);AndroidFileIO file=files.get(fd);
            if(file==null)return allocatedDescriptors.contains(fd)?-9:-88;
            if(!(file instanceof GuestOfflineSockets.Endpoint))return -88;
            Endpoint endpoint=(Endpoint)file;
            int level=emulator.getContext().getIntArg(1),option=emulator.getContext().getIntArg(2);
            Pointer value=emulator.getContext().getPointerArg(3);int length=emulator.getContext().getIntArg(4);
            try{return endpoint.setOption(level,option,value,length);}
            catch(BackendException fault){return -14;}
        }
        return null;
    }
    private static void trace(String action,Object...pairs){
        Object[] values=new Object[pairs.length+2];values[0]="action";values[1]=action;System.arraycopy(pairs,0,values,2,pairs.length);
        StartupTrace.record("guest_network_offline",values);
    }
    private final class Endpoint extends BaseAndroidFileIO {
        final int fd,domain,type,protocol;boolean closed,reuseAddress,tcpNoDelay;int failures,lastError;
        Endpoint(int fd,int domain,int type,int protocol){super(2|(type&0x800));this.fd=fd;this.domain=domain;this.type=type;this.protocol=protocol;}
        @Override public int connect(Pointer address,int length){
            if(closed)return -9;
            if(address==null)return fail(14,null);
            if(length<2||length>128)return fail(22,null);
            int family=address.getShort(0)&0xffff;if(family!=domain)return fail(97,null);
            if(domain==1){
                if(length<=2||length>110)return fail(22,null);
                byte[] bytes=address.getByteArray(2,length-2);boolean abstractName=bytes[0]==0;
                int first=abstractName?1:0,end=first;while(end<bytes.length&&bytes[end]!=0)end++;
                if(end==first)return fail(2,"");
                String path=new String(bytes,first,end-first,StandardCharsets.UTF_8);
                return fail(policy.connectError(domain,abstractName),(abstractName?"@":"")+path);
            }
            if(length<(domain==2?16:28))return fail(22,null);
            // Validate mapped sockaddr bytes without converting through host DNS.
            address.getByteArray(0,domain==2?16:28);
            return fail(policy.connectError(domain,false),null);
        }
        private int fail(int errno,String endpoint){failures++;lastError=errno;trace("connect_failed","fd",fd,"domain",domain,"endpoint",endpoint,"errno",errno,"attempt",failures);return -errno;}
        int setOption(int level,int option,Pointer value,int length){
            if(closed)return -9;if(value==null)return -14;if(length!=4)return -22;
            int enabled=value.getInt(0);if(enabled!=0&&enabled!=1)return -22;
            if(level==1&&option==2)reuseAddress=enabled!=0; // SOL_SOCKET/SO_REUSEADDR
            else if(level==6&&option==1&&domain!=1)tcpNoDelay=enabled!=0; // IPPROTO_TCP/TCP_NODELAY
            else return -92; // ENOPROTOOPT; preserve strict capability bounds.
            trace("socket_option","fd",fd,"level",level,"option",option,"enabled",enabled,
                "reuse_address",reuseAddress,"tcp_nodelay",tcpNoDelay);
            return 0;
        }
        @Override public void close(){if(!closed){closed=true;trace("socket_closed","fd",fd,"failed_connects",failures,"last_errno",lastError);}}
        @Override public int read(Backend backend,Pointer buffer,int count){return closed?-9:-107;}
        @Override public int write(byte[] data){return closed?-9:-107;}
        @Override public String toString(){return "offline-guest-socket(fd="+fd+",domain="+domain+",type="+type+",protocol="+protocol+")";}
    }
}
