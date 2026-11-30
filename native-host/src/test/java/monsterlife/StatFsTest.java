package monsterlife;

import com.github.unidbg.Module;
import com.github.unidbg.linux.android.AndroidResolver;
import com.github.unidbg.memory.MemoryBlock;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Queries the actual Windows FileStore through ARM code and the bundled Bionic syscall wrapper. */
public class StatFsTest {
    static final String DATA="/sdcard/gameloft/games/GloftMKHM",OBB="/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM";
    static final class Session implements AutoCloseable {
        final StrictAndroidEmulator emulator;final Module module;final StartupTrace trace;final MemoryBlock output;final Path fs;final GameFiles files;
        Session(String name)throws Exception{
            Path root=ElfRuntimeTest.root();fs=root.resolve("build/statfs-fs/"+name);trace=new StartupTrace(root.resolve("logs/statfs/"+name+".jsonl"));
            emulator=new StrictAndroidEmulator("statfs.fixture",fs.toFile(),List.of(new StrictDynarmicFactory()));
            emulator.getMemory().setLibraryResolver(new AndroidResolver(19));files=new GameFiles(root,fs);emulator.getSyscallHandler().addIOResolver(files);
            module=emulator.loadLibrary(root.resolve("build/native-host-fixtures/libruntimefixture.so").toFile(),true);
            assertTrue(((com.github.unidbg.linux.LinuxModule)module).getUnresolvedSymbol().isEmpty(),"Fixture must have no unresolved imports");
            output=emulator.getMemory().malloc(512,true);
        }
        Number call(String name,Object...args){Number result=module.callFunction(emulator,name,args);NativeHost.ensureReturned(emulator,name);return result;}
        public void close()throws Exception{try{output.free();emulator.close();}finally{trace.close();}}
    }
    @Test void guestRenameReplacesSaveAndPreservesItOnError()throws Exception{
        try(Session s=new Session("save-rename")){
            String folder="/data/data/com.gameloft.android.ANMP.GloftMKHM/";
            Path local=Files.createDirectories(s.fs.resolve(folder.substring(1)));
            Files.writeString(local.resolve("tempSaveFile.dat"),"new progress");
            Files.writeString(local.resolve("monsterkeeper.sav"),"previous progress");
            assertEquals(0,s.call("runtime_save_rename",folder+"tempSaveFile.dat",folder+"monsterkeeper.sav").intValue());
            assertFalse(Files.exists(local.resolve("tempSaveFile.dat")));
            assertEquals("new progress",Files.readString(local.resolve("monsterkeeper.sav")));
            assertNotEquals(0,s.call("runtime_save_rename",folder+"tempSaveFile.dat",folder+"monsterkeeper.sav").intValue());
            assertEquals("new progress",Files.readString(local.resolve("monsterkeeper.sav")));
        }
    }
    @Test void directoryByteProbesPreserveEnumeration() throws Exception {
        try (Session session = new Session("directory-stream")) {
            Files.createDirectories(session.fs.resolve("game-data/sounds"));
            var stream = session.files.resolve(session.emulator, DATA + "/sounds", 0).io;
            var buffer = session.output.getPointer();
            assertEquals(-29, stream.lseek(0, 2));
            assertEquals(-29, stream.llseek(0, buffer, 2));
            assertEquals(-21, stream.read(null, buffer, 1));
            assertEquals(-21, stream.pread(null, buffer, 1, 0));
            assertTrue(stream.getdents64(buffer, 256) > 0);
        }
    }
    @Test void lazyArchiveReadSeekAndMmapPreserveTheGuestCursor(@org.junit.jupiter.api.io.TempDir Path dir)throws Exception{
        Path file=dir.resolve("fixture.obb");
        byte[] payload=new byte[66000];
        for(int i=0;i<payload.length;i++)payload[i]=(byte)(i*13);
        Files.write(file,payload);
        var archive=new ReadOnlyArchive(0,"/example.obb",file);
        try{
            var out=new com.sun.jna.Memory(payload.length);
            assertEquals(66000,archive.read(null,out,66000));
            assertArrayEquals(payload,out.getByteArray(0,66000));
            assertEquals(65998,archive.lseek(-2,2));
            assertEquals(3,archive.pread(null,out,3,1));
            assertEquals(2,archive.read(null,out,20));
            assertEquals(payload[65998],out.getByte(0));
            assertArrayEquals(new byte[]{payload[65999],0},archive.getMmapData(0,65999,2));
            assertEquals(0,archive.read(null,out,1));
        }finally{archive.close();}
    }
    @Test void saveRotationUnlinksOnlyWritableFiles()throws Exception{
        try(Session s=new Session("rotation")){
            String dir="/data/data/com.gameloft.android.ANMP.GloftMKHM/";
            Path local=Files.createDirectories(s.fs.resolve(dir.substring(1)));
            Path backup=Files.writeString(local.resolve("backupSaveFile.dat"),"older");
            assertEquals(0,s.call("runtime_unlink",dir+"backupSaveFile.dat").intValue());
            assertFalse(Files.exists(backup));
            assertNotEquals(0,s.call("runtime_unlink",dir+"backupSaveFile.dat").intValue());
            assertNotEquals(0,s.call("runtime_unlink",OBB+"/protected.obb").intValue());
        }
    }
    @Test public void bionicStatfs64MatchesActualHostCapacityAndArmLayout()throws Exception{
        try(Session s=new Session("capacity")){
            var p=s.output.getPointer();p.setMemory(0,128,(byte)0xa5);
            assertEquals(88,s.call("runtime_statfs_size").intValue());
            FileStore host=Files.getFileStore(s.fs);long block=host.getBlockSize(),total=host.getTotalSpace();
            assertEquals(0,s.call("runtime_statfs",DATA,p).intValue());
            assertEquals(block,Integer.toUnsignedLong(p.getInt(4)));assertEquals(block,Integer.toUnsignedLong(p.getInt(60)));
            assertEquals(total/block,p.getLong(8));assertTrue(p.getLong(16)>=0);assertTrue(p.getLong(24)>=0);
            assertTrue(Math.abs(p.getLong(16)*block-host.getUnallocatedSpace())<(64L<<20));
            assertTrue(Math.abs(p.getLong(24)*block-host.getUsableSpace())<(64L<<20));
            assertEquals(-1,p.getLong(32));assertEquals(-1,p.getLong(40));assertEquals(0,p.getInt(64)&1);
            for(int i=68;i<88;i++)assertEquals(0,p.getByte(i));assertEquals((byte)0xa5,p.getByte(88));
            long actual=s.call("runtime_statfs_available",DATA).longValue();
            assertTrue(Math.abs(actual-host.getUsableSpace())<(64L<<20));assertEquals(0,actual%block);
        }
    }
    @Test public void readOnlyObbPrivateSaveAndRelativePathsUseCorrectMount()throws Exception{
        try(Session s=new Session("mounts")){
            var p=s.output.getPointer();
            assertEquals(0,s.call("runtime_statfs",OBB,p).intValue());assertEquals(1,p.getInt(64)&1);
            var host=Files.getFileStore(ElfRuntimeTest.root().resolve("original/agmod/payload"));assertEquals(host.getTotalSpace()/host.getBlockSize(),p.getLong(8));
            assertEquals(0,s.call("runtime_statfs",GameFiles.SAVE_DIRECTORY,p).intValue());assertEquals(0,p.getInt(64)&1);
            assertEquals(0,s.files.changeDirectory(GameFiles.SAVE_DIRECTORY));assertEquals(0,s.call("runtime_statfs",".",p).intValue());
            assertEquals(13,s.files.filesystemStat(OBB+"/../escape").errno());
        }
    }
    @Test public void malformedSizePointersAndPathsReportRealErrnos()throws Exception{
        try(Session s=new Session("errors")){
            var p=s.output.getPointer();
            assertEquals(-22,s.call("runtime_raw_statfs",DATA,84,p).intValue());
            assertEquals(-14,s.call("runtime_raw_statfs",0,88,p).intValue());
            assertEquals(-14,s.call("runtime_raw_statfs",DATA,88,0x40000000).intValue());
            assertEquals(2,s.call("runtime_statfs_errno",DATA+"/missing",p).intValue());
            assertEquals(2,s.call("runtime_statfs_errno","/outside-mount",p).intValue());
            assertEquals(2,s.call("runtime_statfs_errno","",p).intValue());
            Files.write(s.fs.resolve("game-data/file"),new byte[]{1});
            assertEquals(20,s.call("runtime_statfs_errno",DATA+"/file/child",p).intValue());
            assertEquals(-36,s.call("runtime_raw_statfs","/"+"x".repeat(4096),88,p).intValue());
        }
    }
    @Test public void bionicUnameAndGetHostnameReportWindowsHostAndArmGuest()throws Exception{
        try(Session s=new Session("identity")){
            var p=s.output.getPointer();p.setMemory(0,512,(byte)0xa5);
            assertEquals(0,s.call("runtime_uname",p).intValue());
            assertEquals(System.getProperty("os.name"),p.getString(0));assertEquals(System.getenv("COMPUTERNAME"),p.getString(65));
            assertEquals(System.getProperty("os.version"),p.getString(130));assertEquals("armv7l",p.getString(260));assertEquals("",p.getString(325));
            for(int i=0;i<6;i++){boolean nul=false;for(int j=0;j<65;j++)nul|=p.getByte(i*65L+j)==0;assertTrue(nul);}
            assertEquals((byte)0xa5,p.getByte(390));
            assertEquals(0,s.call("runtime_hostname",p,65).intValue());assertEquals(System.getenv("COMPUTERNAME"),p.getString(0));
            assertEquals(-1,s.call("runtime_uname",0x40000000).intValue());
        }
    }
}
