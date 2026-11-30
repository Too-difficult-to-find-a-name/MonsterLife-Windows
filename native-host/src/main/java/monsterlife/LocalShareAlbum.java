package monsterlife;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

/** Publishes each requested frame to the player's local share album. */
final class LocalShareAlbum {
    private final Path directory;
    private final Supplier<BufferedImage> frame;
    private final Consumer<String> notifyPlayer;

    LocalShareAlbum(Path directory, Supplier<BufferedImage> frame, Consumer<String> notifyPlayer) {
        this.directory = directory;
        this.frame = frame;
        this.notifyPlayer = notifyPlayer;
    }

    boolean save() {
        Path destination;
        try {
            destination = write(frame.get());
        } catch (IOException | RuntimeException failure) {
            StartupTrace.record("local_share_failed", "directory", directory.toString(), "reason", failure.toString());
            notifyPlayer.accept("Share could not be saved\nSee the session log for details.");
            return false;
        }
        StartupTrace.record("local_share_saved", "path", destination.toString());
        return true;
    }

    private Path write(BufferedImage image) throws IOException {
        if (image == null) throw new IOException("No rendered frame available");
        Files.createDirectories(directory);
        Path destination = directory.resolve("Monster-Life-" + UUID.randomUUID() + ".png");
        Path temporary = Files.createTempFile(directory, ".share-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temporary)) {
                if (!ImageIO.write(image, "png", out)) throw new IOException("PNG encoder unavailable");
            }
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            return destination;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
