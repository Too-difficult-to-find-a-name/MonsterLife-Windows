package monsterlife;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalWelcomeClaimTest {
    @TempDir Path fs;
    private Path primary;
    private final Mailbox box = new Mailbox();

    private static final class Mailbox implements LocalWelcomeClaim.Inbox {
        boolean contains, full;
        int deliveries;
        public boolean ready() { return true; }
        public boolean contains() { return contains; }
        public boolean offer() {
            if (full) return false;
            deliveries++;
            contains = true;
            return true;
        }
    }

    @BeforeEach void setUp() throws IOException {
        primary = fs.resolve("data/data/com.gameloft.android.ANMP.GloftMKHM/monsterkeeper.sav");
        Files.createDirectories(primary.getParent());
        Files.writeString(primary, "before");
    }

    @Test void committedMailIsOfferedOnlyOnceAndFreshProfileGetsItsOwn() throws IOException {
        var claim = new LocalWelcomeClaim(fs, box);
        claim.afterFrame(120);
        Files.writeString(primary, "with mail");
        claim.afterFrame(150);
        box.contains = false;
        Files.writeString(primary, "credit and consumed message");
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        assertEquals(1, box.deliveries);
        Files.delete(primary);
        var fresh = new LocalWelcomeClaim(fs, box);
        fresh.afterFrame(120);
        assertEquals(1, box.deliveries);
        Files.writeString(primary, "first tutorial checkpoint");
        fresh.afterFrame(150);
        assertEquals(2, box.deliveries);
    }

    @Test void crashBeforeFirstGuestSaveAllowsSafeRetry() {
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        box.contains = false; // In-memory mail was lost, the primary still has its exact original bytes.
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        assertEquals(2, box.deliveries);
    }

    @Test void persistedPendingLetterIsAdoptedAfterRestart() throws IOException {
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        Files.writeString(primary, "with mail persisted before receipt");
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        box.contains = false;
        Files.writeString(primary, "consumed");
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        assertEquals(1, box.deliveries);
    }

    @Test void changedSaveWithoutPendingMessageCannotCreditTwice() throws IOException {
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        box.contains = false;
        Files.writeString(primary, "claimed before receipt");
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        assertEquals(1, box.deliveries);
    }

    @Test void interruptedRotationWithBackupDoesNotResetIssuedReceipt() throws IOException {
        var claim = new LocalWelcomeClaim(fs, box);
        claim.afterFrame(120);
        Files.writeString(primary, "committed");
        claim.afterFrame(150);
        box.contains = false;
        Files.move(primary, primary.resolveSibling("backupSaveFile.dat"));
        new LocalWelcomeClaim(fs, box).afterFrame(120);
        assertEquals(1, box.deliveries);
    }

    @Test void fullInboxCanRetryAfterSpaceBecomesAvailable() {
        box.full = true;
        var claim = new LocalWelcomeClaim(fs, box);
        claim.afterFrame(120);
        assertEquals(0, box.deliveries);
        box.full = false;
        claim.afterFrame(150);
        assertEquals(1, box.deliveries);
    }
}
