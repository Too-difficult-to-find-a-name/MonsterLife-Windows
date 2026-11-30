package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.backend.Backend;
import com.github.unidbg.file.linux.BaseAndroidFileIO;
import com.github.unidbg.file.linux.StatStructure;
import com.github.unidbg.unix.IO;
import com.sun.jna.Pointer;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;

final class ReadOnlyArchive extends BaseAndroidFileIO {
    private final FileChannel file;
    private final long length;
    private final String guestPath;
    private final byte[] scratch=new byte[65536];
    private long position;

    ReadOnlyArchive(int flags,String path,Path archive)throws IOException{
        super(flags);
        file=FileChannel.open(archive,StandardOpenOption.READ);
        length=file.size();
        guestPath=path;
    }
    @Override public int read(Backend backend,Pointer buffer,int count){
        int n=pread(backend,buffer,count,position);
        position+=n;
        return n;
    }
    @Override public int pread(Backend backend,Pointer buffer,int count,long offset){
        if(count<0||offset<0)throw new IllegalArgumentException("Negative archive read");
        int copied=0;
        try{
            while(copied<count && offset+copied<length){
                ByteBuffer chunk=ByteBuffer.wrap(scratch,0,Math.min(scratch.length,count-copied));
                int n=file.read(chunk,offset+copied);
                if(n<=0)break;
                buffer.write(copied,scratch,0,n);
                copied+=n;
            }
            return copied;
        }catch(IOException fault){throw new UncheckedIOException(fault);}
    }
    @Override public int lseek(int offset,int origin){
        long next=switch(origin){
            case SEEK_SET -> offset;
            case SEEK_CUR -> position+offset;
            case SEEK_END -> length+offset;
            default -> -1;
        };
        if(next<0 || next>Integer.MAX_VALUE)return -1;
        position=next;
        return (int)next;
    }
    @Override protected byte[] getMmapData(long addr,int offset,int size)throws IOException{
        byte[] data=new byte[size];
        ByteBuffer out=ByteBuffer.wrap(data);
        while(out.hasRemaining() && file.read(out,(long)offset+out.position())>0){}
        return data;
    }
    @Override public int fstat(Emulator<?> emulator,StatStructure stat){
        int block=emulator.getPageAlign();
        stat.st_dev=1;stat.st_ino=1;stat.st_mode=IO.S_IFREG;stat.st_size=length;
        stat.st_blksize=block;stat.st_blocks=(length+block-1)/block;
        stat.pack();
        return 0;
    }
    @Override public void close(){
        try{file.close();}catch(IOException fault){throw new UncheckedIOException(fault);}
    }
    @Override public String toString(){return guestPath;}
}
