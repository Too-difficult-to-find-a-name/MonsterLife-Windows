package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.pointer.UnidbgPointer;
import com.google.gson.Gson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.UUID;
import unicorn.ArmConst;

/** The local recipient mailbox for items selected by the original daily-gift routine. */
final class LocalRanchGift {
    private static final int DAILY_CHECK = 0x41ccf0;
    private static final int INBOX_CHECK = 0x7689cc;
    private static final int PICKED_DAILY_ITEM = 0x41aacc;
    private final Path inbox;
    private final String uid;

    LocalRanchGift(Path ranchDirectory) {
        this(ranchDirectory, "local_clover");
    }

    LocalRanchGift(Path ranchDirectory, String uid) {
        this.uid = uid;
        inbox = ranchDirectory.resolve("inbox");
    }

    static boolean isGiftSite(int caller) {
        return caller == DAILY_CHECK || caller == INBOX_CHECK;
    }

    /** Called only for the verified local recipient by the existing transport dispatch. */
    boolean useLocalDelivery(Emulator<?> emulator, long moduleBase, int caller) {
        if (caller == DAILY_CHECK) return true;
        if (caller != INBOX_CHECK) return false;
        var regs = emulator.getBackend();
        var stack = UnidbgPointer.pointer(emulator, Integer.toUnsignedLong(regs.reg_read(ArmConst.UC_ARM_REG_SP).intValue()));
        // SendGift saved its caller LR before reserving the stack frame. Other
        // senders (e.g. the Like reward) use this inbox function with different items.
        long originalCaller = Integer.toUnsignedLong(stack.getInt(0xd4)) - moduleBase;
        if (originalCaller != PICKED_DAILY_ITEM) return false;
        var descriptor = UnidbgPointer.pointer(emulator, Integer.toUnsignedLong(regs.reg_read(ArmConst.UC_ARM_REG_R6).intValue()));
        var chars = descriptor.getPointer(0);
        int length = chars.getInt(-12);
        if (length <= 0 || length > 512) throw new IllegalStateException("Invalid daily gift item name");
        String item = new String(chars.getByteArray(0, length), StandardCharsets.UTF_8);
        int amount = regs.reg_read(ArmConst.UC_ARM_REG_R11).intValue();
        int location = regs.reg_read(ArmConst.UC_ARM_REG_R10).intValue();
        try {
            Path receipt = receive(item, amount, location);
            StartupTrace.record("local_ranch_gift_received", "recipient", uid,
                "item", item, "amount", amount, "location", location, "receipt", receipt.getFileName().toString());
            return true;
        } catch (IOException failure) {
            throw new UncheckedIOException(uid + " could not receive the selected gift", failure);
        }
    }

    record Receipt(String recipient, String item, int amount, int location, String receivedUtc) {}

    Path receive(String item, int amount, int location) throws IOException {
        if (item == null || item.isBlank() || amount <= 0) throw new IOException("Invalid original gift");
        var contents = new Receipt(uid, item, amount, location, Instant.now().toString());
        Files.createDirectories(inbox);
        Path staged = Files.createTempFile(inbox, ".gift-", ".tmp");
        Path delivered = inbox.resolve(UUID.randomUUID() + ".json");
        try {
            Files.writeString(staged, new Gson().toJson(contents) + "\n", StandardCharsets.UTF_8);
            Files.move(staged, delivered, StandardCopyOption.ATOMIC_MOVE);
            return delivered;
        } finally {
            Files.deleteIfExists(staged);
        }
    }
}
