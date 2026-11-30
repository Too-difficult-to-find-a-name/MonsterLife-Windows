package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Issues at most one welcome letter for the writable profile. The stock inbox owns acceptance. */
final class LocalWelcomeClaim {
    interface Inbox {
        boolean ready();
        boolean contains();
        boolean offer();
    }

    private final Inbox inbox;
    private final Path journal;
    private final Path app;
    private boolean offered;
    private boolean done;
    private String lastIssue;

    LocalWelcomeClaim(Emulator<?> emulator, Module game, Path filesystem) {
        this(filesystem, new LocalWelcomeWallet(emulator, game));
    }

    LocalWelcomeClaim(Path filesystem, Inbox inbox) {
        this.inbox = inbox;
        app = filesystem.resolve("data/data/com.gameloft.android.ANMP.GloftMKHM");
        journal = filesystem.resolve(WelcomeLetter.ID + ".receipt");
        // Called before GameStartup: the primary can also be absent briefly during recovery.
        try {
            if (Files.notExists(app.resolve("monsterkeeper.sav")) && Files.notExists(app.resolve("backupSaveFile.dat"))
                    && Files.notExists(app.resolve("tempSaveFile.dat"))) Files.deleteIfExists(journal);
        } catch (IOException failure) {
            done = true;
            issue("Could not initialize welcome receipt: " + failure);
        }
    }

    void afterFrame(int frame) {
        if (done || frame < 120 || frame % 30 != 0 || !inbox.ready()) return;
        try {
            update();
        } catch (IOException failure) {
            issue("Could not persist welcome receipt: " + failure);
        }
    }

    private void update() throws IOException {
        boolean exists = !Files.notExists(journal);
        String entry = exists ? Files.readString(journal, StandardCharsets.US_ASCII) : "";
        if (entry.equals("issued\n")) {
            done = true;
            return;
        }
        if (exists && !entry.matches("pending (none|[a-f0-9]{64})\n")) {
            done = true;
            issue("Unreadable welcome receipt");
            return;
        }
        String current = saveFingerprint();
        // The opening narration creates a wallet before the first playable save.
        // A credit taken in that interval would disappear on a cold restart.
        if (current.equals("none")) return;
        if (inbox.contains() && !offered) {
            // A letter loaded from the stock save is proof of delivery, including a
            // crash between AddMessage's save and publication of the issued receipt.
            finish("pending letter restored");
            return;
        }
        String previous = exists ? entry.substring(8).stripTrailing() : current;
        if (offered) {
            if (!current.equals(previous) && !current.equals("none")) finish("stock save committed");
            return;
        }
        if (exists && !previous.equals(current)) {
            done = true;
            issue("Save changed before welcome delivery could be confirmed; holding receipt");
            return;
        }
        if (!exists) write("pending " + previous + "\n");
        offered = inbox.offer();
        if (!offered) {
            // The stock inbox rejected this attempt, e.g. because every slot was full.
            Files.deleteIfExists(journal);
            return;
        }
        String saved = saveFingerprint();
        if (!saved.equals(previous) && !saved.equals("none")) finish("stock save committed");
    }

    private String saveFingerprint() throws IOException {
        Path save = app.resolve("monsterkeeper.sav");
        if (Files.notExists(save)) save = app.resolve("backupSaveFile.dat");
        if (Files.notExists(save)) return "none";
        if (!Files.isRegularFile(save, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid save file");
        if (Files.size(save) == 0) return "none";
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(save)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private void finish(String reason) throws IOException {
        write("issued\n");
        done = true;
        StartupTrace.record("local_welcome_receipt", "state", "issued", "reason", reason);
    }

    private void write(String value) throws IOException {
        Files.createDirectories(journal.getParent());
        Path temp = Files.createTempFile(journal.getParent(), ".welcome-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.US_ASCII.encode(value);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            Files.move(temp, journal, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void issue(String reason) {
        if (!reason.equals(lastIssue)) StartupTrace.record("local_welcome_receipt", "state", "held", "reason", reason);
        lastIssue = reason;
    }
}
