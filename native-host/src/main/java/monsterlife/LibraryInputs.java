package monsterlife;

import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Explicit private input profiles. Original bytes are read locally, never embedded in this source. */
public final class LibraryInputs {
    public static final String ORIGINAL="c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297";
    public static final String RENDERER_BOUNDS="8dc00b1b897218aefd6120df6d154e494aeb123b2d40ee44033b4f987fdd314c";
    public record Selection(Path original,Path loaded,String profile,String originalHash,String loadedHash,int repairWindowBytes){}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    public static Selection select(Path root,String profile)throws Exception{
        Path original=root.resolve("original/agmod/analysis/libMonsterLife.installed-original.so");
        byte[] source=Files.readAllBytes(original);
        if(!ORIGINAL.equals(sha(source)))throw new IllegalArgumentException("Pinned original input mismatch");
        if(profile.equals("original"))return new Selection(original,original,profile,ORIGINAL,ORIGINAL,0);
        if(!profile.equals("renderer-bounds"))throw new IllegalArgumentException("Unknown explicit library profile: "+profile);
        byte[] derived=source.clone();
        // Previously verified repair: bounded C string copy into a 40-byte buffer,
        // then restore the original lowercasing loop's initial index. No game state is set.
        ByteBuffer patch=ByteBuffer.wrap(derived).order(ByteOrder.LITTLE_ENDIAN);
        patch.putInt(0x2e5bf0,0xe3a02028); // mov r2,#40
        patch.putInt(0x2e5bf4,0xebfffabc); // bl existing strlcpy@plt
        patch.putInt(0x2e5bf8,0xe3a04000); // mov r4,#0
        if(!RENDERER_BOUNDS.equals(sha(derived)))throw new IllegalStateException("Bounded-copy derivative does not match verified repair");
        for(int i=0;i<source.length;i++)if((i<0x2e5bf0||i>=0x2e5bfc)&&source[i]!=derived[i])throw new IllegalStateException("Repair escaped its window");
        Path target=root.resolve("runtime/derived/renderer/libMonsterLife.so");Files.createDirectories(target.getParent());
        if(!Files.exists(target))Files.write(target,derived,StandardOpenOption.CREATE_NEW);
        if(!RENDERER_BOUNDS.equals(NativeHost.sha(target))||!ORIGINAL.equals(NativeHost.sha(original)))
            throw new IllegalStateException("Existing derivative or original input mismatch; no file replaced");
        return new Selection(original,target,profile,ORIGINAL,RENDERER_BOUNDS,12);
    }
    private LibraryInputs(){}
}
