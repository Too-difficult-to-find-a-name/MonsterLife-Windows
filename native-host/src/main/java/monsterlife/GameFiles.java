package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.file.FileResult;
import com.github.unidbg.file.IOResolver;
import com.github.unidbg.file.linux.AndroidFileIO;
import com.github.unidbg.linux.file.SimpleFileIO;
import com.github.unidbg.linux.file.DirectoryFileIO;
import java.nio.file.*;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;

/** Explicit original-data read-only mount and separate writable guest game directory. */
public final class GameFiles implements IOResolver<AndroidFileIO> {
    private final Path payload,writable,privateFiles;
    public static final String SAVE_DIRECTORY="/data/data/com.gameloft.android.ANMP.GloftMKHM/files";
    private static final String OBB="/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM";
    private static final String DATA="/sdcard/gameloft/games/GloftMKHM";
    private static final Set<String> VIRTUAL_DIRECTORIES=Set.of("/","/sdcard","/sdcard/gameloft","/sdcard/gameloft/games","/sdcard/Android","/sdcard/Android/obb",
        "/data","/data/data","/data/data/com.gameloft.android.ANMP.GloftMKHM");
    private final Path appDirectory;
    private static final String APP="/data/data/com.gameloft.android.ANMP.GloftMKHM";
    private String cwd="/";
    public GameFiles(Path root,Path filesystem){
        payload=root.resolve("original/agmod/payload").toAbsolutePath().normalize();writable=filesystem.resolve("game-data").toAbsolutePath().normalize();
        appDirectory=filesystem.toAbsolutePath().normalize().resolve(APP.substring(1));
        privateFiles=filesystem.resolve("private-files").toAbsolutePath().normalize();
        try{Files.createDirectories(writable);Files.createDirectories(privateFiles);}catch(IOException failure){throw new IllegalStateException("Writable guest mount unavailable",failure);}
    }
    public synchronized String currentDirectory(){return cwd;}
    public record FilesystemStat(int errno,String guest,String hostType,long blockSize,long totalBytes,long freeBytes,long usableBytes,boolean readOnly){}
    /** Query actual host capacity of an existing mounted guest path, without opening for writing. */
    public FilesystemStat filesystemStat(String requested){
        String path=requested;
        try{
            String raw=requested.startsWith("/")?requested:currentDirectory()+"/"+requested;
            if(raw.startsWith(OBB+"/")&&(raw.substring(OBB.length()+1).contains("..")||raw.indexOf('\\')>=0))return fsError(13,path);
            path=absolute(requested);if(path.isEmpty())return fsError(2,path);
            Path mapped,base;boolean readonly=false;
            if(path.equals(DATA)||path.startsWith(DATA+"/")){base=writable;mapped=base.resolve(path.substring(DATA.length()).replaceFirst("^/","")).normalize();}
            else if(path.equals(SAVE_DIRECTORY)||path.startsWith(SAVE_DIRECTORY+"/")){base=privateFiles;mapped=base.resolve(path.substring(SAVE_DIRECTORY.length()).replaceFirst("^/","")).normalize();}
            else if(path.equals(OBB)||path.startsWith(OBB+"/")){base=payload;mapped=base.resolve(path.substring(OBB.length()).replaceFirst("^/","")).normalize();readonly=true;}
            else if(VIRTUAL_DIRECTORIES.contains(path)){base=writable.getParent();mapped=base;}
            else return fsError(2,path);
            if(!mapped.startsWith(base))return fsError(13,path);
            if(!Files.exists(mapped)){
                for(Path ancestor=mapped.getParent();ancestor!=null&&ancestor.startsWith(base);ancestor=ancestor.getParent())
                    if(Files.exists(ancestor)&&!Files.isDirectory(ancestor))return fsError(20,path);
                return fsError(2,path);
            }
            if(!mapped.toRealPath().startsWith(base.toRealPath()))return fsError(13,path);
            FileStore store=Files.getFileStore(mapped);
            long block=store.getBlockSize(),total=store.getTotalSpace(),free=store.getUnallocatedSpace(),usable=store.getUsableSpace();
            if(block<=0||block>Integer.MAX_VALUE||total<0||free<0||usable<0)throw new IOException("Invalid FileStore capacity");
            return new FilesystemStat(0,path,store.type(),block,total,free,usable,readonly||store.isReadOnly());
        }catch(IllegalArgumentException invalid){return fsError(13,path);}
        catch(AccessDeniedException denied){return fsError(13,path);}
        catch(NoSuchFileException missing){return fsError(2,path);}
        catch(NotDirectoryException invalid){return fsError(20,path);}
        catch(UnsupportedOperationException unavailable){return fsError(38,path);}
        catch(IOException unavailable){return fsError(5,path);}
    }
    private static FilesystemStat fsError(int errno,String path){return new FilesystemStat(errno,path,"",0,0,0,0,false);}
    private synchronized String absolute(String path){
        if(path.isEmpty())return "";
        if(path.indexOf('\\')>=0||path.indexOf('\0')>=0)throw new IllegalArgumentException("Invalid guest path");
        String full=path.startsWith("/")?path:cwd+"/"+path;
        Deque<String> parts=new ArrayDeque<>();
        for(String part:full.split("/")){
            if(part.isEmpty()||part.equals("."))continue;
            if(part.equals("..")){if(!parts.isEmpty())parts.removeLast();}
            else parts.addLast(part);
        }
        return "/"+String.join("/",parts);
    }
    /** Linux-style negative errno; changes guest process cwd, never host cwd. */
    public synchronized int changeDirectory(String requested){
        final String path;
        try{path=absolute(requested);}catch(IllegalArgumentException invalid){return -13;}
        if(path.isEmpty())return -2;
        Path mapped=null;
        if(path.equals(DATA)||path.startsWith(DATA+"/"))mapped=writable.resolve(path.substring(DATA.length()).replaceFirst("^/","")).normalize();
        else if(path.equals(SAVE_DIRECTORY)||path.startsWith(SAVE_DIRECTORY+"/"))mapped=privateFiles.resolve(path.substring(SAVE_DIRECTORY.length()).replaceFirst("^/","")).normalize();
        else if(path.equals(OBB))mapped=payload;
        else if(path.startsWith(OBB+"/"))mapped=payload.resolve(path.substring(OBB.length()+1)).normalize();
        else if(!VIRTUAL_DIRECTORIES.contains(path))return -2;
        if(mapped!=null){
            if(!Files.exists(mapped))return -2;
            if(!Files.isDirectory(mapped))return -20;
        }
        cwd=path;StartupTrace.record("guest_chdir","requested",requested,"cwd",cwd);return 0;
    }
    private static boolean appFile(String path){
        return path.startsWith(APP+"/") && path.substring(APP.length()+1).matches("[A-Za-z0-9_.-]+");
    }
    private Path mutableFile(String path){
        if(appFile(path))return appDirectory.resolve(path.substring(APP.length()+1));
        for(String mount:new String[]{SAVE_DIRECTORY,DATA}){
            if(path.startsWith(mount+"/")){
                String suffix=path.substring(mount.length()+1);
                if(!suffix.matches("[A-Za-z0-9_./ -]+"))return null;
                return (mount.equals(DATA)?writable:privateFiles).resolve(suffix);
            }
        }
        return null;
    }
    int unlink(String name){
        try{
            Path file=mutableFile(absolute(name));
            if(file==null)return -13;
            if(!file.getParent().toRealPath().equals(file.getParent()) || Files.isSymbolicLink(file))return -13;
            if(Files.isDirectory(file))return -21;
            Files.delete(file);
            return 0;
        }catch(NoSuchFileException missing){return -2;}
        catch(AccessDeniedException denied){return -13;}
        catch(IllegalArgumentException invalid){return -22;}
        catch(IOException problem){return -5;}
    }
    int rename(String from,String to){
        try{
            Path src=mutableFile(absolute(from)),dst=mutableFile(absolute(to));
            if(src==null||dst==null)return -13;
            if(!src.getParent().toRealPath().equals(src.getParent())||
               !dst.getParent().toRealPath().equals(dst.getParent())||
               Files.isSymbolicLink(src)||Files.isSymbolicLink(dst))return -13;
            if(Files.isDirectory(src)||Files.isDirectory(dst))return -21;
            Files.move(src,dst,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return 0;
        }catch(NoSuchFileException missing){return -2;}
        catch(AccessDeniedException denied){return -13;}
        catch(AtomicMoveNotSupportedException crossDevice){return -18;}
        catch(IllegalArgumentException invalid){return -22;}
        catch(IOException problem){return -5;}
    }
    private static DirectoryFileIO directoryStream(int flags, String path, Path directory) {
        // DirectoryFileIO consumes entries through getdents64 and has no seek cursor.
        // Bionic callers probing an asset need guest errno values for byte operations.
        return new DirectoryFileIO(flags, path, directory.toFile()) {
            @Override public int lseek(int offset, int whence) { return -29; } // ESPIPE
            @Override public int llseek(long offset, com.sun.jna.Pointer result, int whence) { return -29; }
            @Override public int read(com.github.unidbg.arm.backend.Backend backend, com.sun.jna.Pointer out, int size) {
                return -21; // EISDIR
            }
            @Override public int pread(com.github.unidbg.arm.backend.Backend backend, com.sun.jna.Pointer out, int size, long offset) {
                return -21;
            }
        };
    }
    @Override public FileResult<AndroidFileIO> resolve(Emulator<AndroidFileIO> emulator,String path,int flags){
        try {
            boolean relative=!path.startsWith("/");
            String raw=relative?currentDirectory()+"/"+path:path;
            String obb=OBB+"/",data=DATA;
            // Preserve the read-only mount's traversal rejection before normalization.
            if(raw.startsWith(obb)&&(raw.substring(obb.length()).contains("..")||raw.indexOf('\\')>=0))return FileResult.failed(13);
            try{path=absolute(path);}catch(IllegalArgumentException invalid){return FileResult.failed(13);}
            if(path.isEmpty())return FileResult.failed(2);
            if(path.endsWith(".sav")||path.endsWith("SaveFile.dat")){
                StartupTrace.record("save_open","path",path,"flags",flags);
                if(appFile(path)){
                    Path file=mutableFile(path);
                    if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && (flags&3)==0){
                        String name=path;
                        return FileResult.success(new SimpleFileIO(flags,file.toFile(),path){
                            @Override public int read(com.github.unidbg.arm.backend.Backend backend,com.sun.jna.Pointer ptr,int count){
                                int result=super.read(backend,ptr,count);
                                StartupTrace.record("save_read","path",name,"bytes",result);
                                return result;
                            }
                        });
                    }
                }
            }
            if(path.equals(OBB)){
                if((flags&3)!=0||(flags&(0x40|0x200|0x400))!=0)return FileResult.failed(13);
                if(!Files.isDirectory(payload))return FileResult.failed(2);
                return FileResult.success(directoryStream(flags,path,payload));
            }
            if(path.startsWith(obb)){
                if((flags&3)!=0 || (flags&(0x40|0x200|0x400))!=0)return FileResult.failed(13);
                String name=path.substring(obb.length());
                if(name.contains("/")||name.contains("\\")||name.contains(".."))return FileResult.failed(13);
                Path file=payload.resolve(name);
                if(!Files.isRegularFile(file))return FileResult.failed(2);
                StartupTrace.record("file_original_read","guest",path,"bytes",Files.size(file));
                return FileResult.success(new ReadOnlyArchive(flags,path,file));
            }
            if(path.equals(data)||path.startsWith(data+"/")||path.equals(SAVE_DIRECTORY)||path.startsWith(SAVE_DIRECTORY+"/")){
                boolean internal=path.equals(SAVE_DIRECTORY)||path.startsWith(SAVE_DIRECTORY+"/");
                Path base=internal?privateFiles:writable;
                String mount=internal?SAVE_DIRECTORY:data;
                Path file=base.resolve(path.substring(mount.length()).replaceFirst("^/","")).normalize();
                if(!file.startsWith(base))return FileResult.failed(13);
                if(Files.isDirectory(file)){
                    if((flags&3)!=0||(flags&(0x200|0x400))!=0)return FileResult.failed(21);
                    return FileResult.success(directoryStream(flags,path,file));
                }
                if((flags&0x200)!=0 && (flags&3)==0)return FileResult.failed(22);
                if(Files.exists(file) && (flags&0xc0)==0xc0)return FileResult.failed(17);
                if(!Files.exists(file)){
                    if((flags&0x40)==0)return FileResult.failed(2);
                    Files.createDirectories(file.getParent());Files.createFile(file);
                }
                if((flags&0x200)!=0){
                    try(var channel=java.nio.channels.FileChannel.open(file,StandardOpenOption.WRITE)){
                        channel.truncate(0);
                    }
                }
                StartupTrace.record("file_guest_data","guest",path,"flags",flags,"mount",internal?"private-files":"game-data");
                return FileResult.success(new SimpleFileIO(flags,file.toFile(),path));
            }
            return relative?FileResult.failed(2):null;
        }catch(IOException error){throw new IllegalStateException("Guest mount failed: "+path,error);}
    }
}
