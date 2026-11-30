package monsterlife;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Private-input integration checks; the published test contains no game code bytes. */
public class LibraryInputsTest {
    @TempDir Path temporary;
    @Test public void explicitBoundedCopyProfilePreservesOriginalAndEveryOtherByte()throws Exception{
        Path root=ElfRuntimeTest.root(),source=root.resolve("original/agmod/analysis/libMonsterLife.installed-original.so");
        assumeTrue(Files.exists(source),"Requires the user's pinned private input");
        byte[] before=Files.readAllBytes(source);
        var baseline=LibraryInputs.select(root,"original");assertEquals(source,baseline.loaded());assertEquals(0,baseline.repairWindowBytes());
        var repaired=LibraryInputs.select(root,"renderer-bounds");assertNotEquals(source,repaired.loaded());assertEquals(12,repaired.repairWindowBytes());
        assertEquals(LibraryInputs.RENDERER_BOUNDS,NativeHost.sha(repaired.loaded()));
        byte[] after=Files.readAllBytes(repaired.loaded());assertEquals(before.length,after.length);
        int changes=0;for(int i=0;i<before.length;i++)if(before[i]!=after[i]){assertTrue(i>=0x2e5bf0&&i<0x2e5bfc);changes++;}
        assertTrue(changes>0);assertArrayEquals(before,Files.readAllBytes(source));
        assertThrows(IllegalArgumentException.class,()->LibraryInputs.select(root,"unrecognized"));
    }
    @Test public void foreignInputsAndExistingOutputsAreRejectedWithoutReplacement()throws Exception{
        Path source=temporary.resolve("original/agmod/analysis/libMonsterLife.installed-original.so");Files.createDirectories(source.getParent());
        byte[] wrong={1,2,3,4};Files.write(source,wrong);
        assertThrows(IllegalArgumentException.class,()->LibraryInputs.select(temporary,"renderer-bounds"));assertArrayEquals(wrong,Files.readAllBytes(source));
        Path real=ElfRuntimeTest.root().resolve("original/agmod/analysis/libMonsterLife.installed-original.so");
        assumeTrue(Files.exists(real),"Requires the user's pinned private input");
        Files.copy(real,source,StandardCopyOption.REPLACE_EXISTING);
        Path output=temporary.resolve("runtime/derived/renderer/libMonsterLife.so");Files.createDirectories(output.getParent());Files.write(output,wrong);
        assertThrows(IllegalStateException.class,()->LibraryInputs.select(temporary,"renderer-bounds"));
        assertArrayEquals(wrong,Files.readAllBytes(output));assertEquals(LibraryInputs.ORIGINAL,NativeHost.sha(source));
    }
}
