package monsterlife;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalRanchVisitTest {
    @TempDir Path temp;
    private static final String KEY = "npc02save02";
    private static final String PACKAGE = "com.gameloft.android.ANMP.GloftMKHM.obb";

    private void archive(String layer, byte[] ranch) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(temp.resolve(layer + PACKAGE)))) {
            if (ranch != null) {
                zip.putNextEntry(new ZipEntry("npc/" + KEY + ".sav"));
                zip.write(ranch);
                zip.closeEntry();
            }
        }
    }

    @Test void copiesTheSelectedPatchTemplateAndDetectsUnexpectedCacheContents() throws Exception {
        byte[] main = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(4).putInt(23).array();
        byte[] patch = main.clone();
        patch[7] = 56;
        archive("main.111.",main);
        archive("patch.1159.",patch);
        Path clover = temp.resolve("local");
        assertArrayEquals(patch,LocalRanchVisit.materialize(temp,clover,KEY));
        assertArrayEquals(patch,LocalRanchVisit.materialize(temp,clover,KEY));
        Files.write(clover.resolve(KEY+".sav"),main);
        assertThrows(IOException.class,()->LocalRanchVisit.materialize(temp,clover,KEY));
        assertArrayEquals(main,Files.readAllBytes(clover.resolve(KEY+".sav")));
    }

    @Test void rejectsUnknownVariantsAndTruncatedSourceBeforeCreatingSnapshot() throws Exception {
        archive("main.111.", new byte[10]);
        archive("patch.1159.",null);
        Path clover = temp.resolve("local");
        assertThrows(IOException.class,()->LocalRanchVisit.materialize(temp,clover,"../other"));
        assertThrows(IOException.class,()->LocalRanchVisit.materialize(temp,clover,KEY));
        assertFalse(Files.exists(clover));
    }
}
