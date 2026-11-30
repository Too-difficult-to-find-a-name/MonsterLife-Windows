package monsterlife;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalShareAlbumTest {
    @TempDir Path temporary;

    @Test void eachUserSharePublishesItsOwnCompleteFrame() throws IOException {
        var frame = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
        frame.setRGB(1, 0, 0xff2255aa);
        Path album = temporary.resolve("shares");
        var output = new LocalShareAlbum(album, () -> frame, message -> {});
        assertTrue(output.save());
        assertTrue(output.save());
        try (var entries = Files.list(album)) {
            var images = entries.toList();
            assertEquals(2, images.size());
            for (Path path : images) {
                assertTrue(path.toString().endsWith(".png"));
                assertEquals(frame.getRGB(1, 0), ImageIO.read(path.toFile()).getRGB(1, 0));
            }
        }
    }

    @Test void failedWriteOrMissingFrameIsReportedWithoutCredit() throws IOException {
        Path occupied = Files.createFile(temporary.resolve("shares"));
        var messages = new ArrayList<String>();
        var blocked = new LocalShareAlbum(occupied,
            () -> new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), messages::add);
        assertFalse(blocked.save());
        var missing = new LocalShareAlbum(temporary.resolve("empty"), () -> null, messages::add);
        assertFalse(missing.save());
        assertEquals(2, messages.size());
        assertFalse(Files.exists(temporary.resolve("empty")));
        assertEquals(0, Files.size(occupied));
    }
}
