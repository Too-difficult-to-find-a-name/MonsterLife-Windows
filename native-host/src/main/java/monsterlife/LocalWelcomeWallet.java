package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.pointer.UnidbgPointer;
import java.nio.charset.StandardCharsets;

/** Issues an authored letter through the pinned build's own Inbox and gift acceptance flow. */
final class LocalWelcomeWallet implements LocalWelcomeClaim.Inbox {
    private static final String INBOX = "_ZN4core8services5Inbox";
    private static final String SINGLETON = "N3glf9SingletonIN4core8services5InboxEE11GetInstanceEvE4inst";
    private static final String SENDER_UID = "local:" + WelcomeLetter.ID;
    private static final int MESSAGE_BYTES = 40;
    private static final int[] STRING_FIELDS = {12, 16, 20, 24, 36};
    private final Emulator<?> emulator;
    private final Module game;
    private final UnidbgPointer guard, inbox;

    LocalWelcomeWallet(Emulator<?> emulator, Module game) {
        this.emulator = emulator;
        this.game = game;
        guard = pointer(game.findSymbolByName("_ZGVZ" + SINGLETON).getAddress());
        inbox = pointer(game.findSymbolByName("_ZZ" + SINGLETON).getAddress());
    }

    @Override public boolean ready() {
        if ((guard.getInt(0) & 1) == 0 || inbox.getByte(4) != 0) return false;
        var engine = pointer(call("_ZN6engine4main4Game11GetInstanceEv"));
        if (engine == null || engine.getInt(0x17758) != 0 || engine.getByte(0x1781d) != 0) return false;
        var home = engine.getPointer(0x17754);
        return home != null && (call("_ZN4game5modes4care12CareGameMode14IsInitFinishedEv", home) & 255) != 0;
    }

    @Override public boolean contains() {
        if (!ready()) return false;
        int count = count();
        var begin = inbox.getPointer(0x70);
        for (int i = 0; i < count; i++) {
            var sender = begin.getPointer((long)i * MESSAGE_BYTES + 12);
            if (sender != null && SENDER_UID.equals(sender.getString(0))) return true;
        }
        return false;
    }

    @Override public boolean offer() {
        if (!ready()) return false;
        if (contains()) return true;
        var manager = pointer(call("_ZN4core8services16ConstantsManager11GetInstanceEv")).getPointer(0);
        if (manager == null) return false;
        int capacity = (int)call("_ZNK4core8services8Constant3GetIiEEKT_v", manager.share(0x150c));
        // The original AddMessage evicts the oldest letter from a full inbox.
        if (count() >= capacity) return false;
        var storage = emulator.getMemory().malloc(MESSAGE_BYTES, true);
        var message = storage.getPointer();
        int constructed = 0;
        try {
            message.setMemory(0, MESSAGE_BYTES, (byte)0);
            message.setInt(4, 0);  // Accept gift.
            message.setInt(8, -1); // Remove letter after successful acceptance.
            message.setInt(28, WelcomeLetter.CRYSTALS);
            message.setInt(32, -1); // GetMessageText returns the authored string.
            makeString(message.share(12), SENDER_UID);
            constructed++;
            // ApplyGiftToUser compares this exact gift identifier before crediting crystals.
            call("_ZNK4core8services8Constant3GetISsEEKT_v", message.share(16), manager.share(0x165c));
            constructed++;
            if (message.getPointer(16).getInt(-12) == 0) return false;
            makeString(message.share(20), WelcomeLetter.SENDER);
            constructed++;
            makeString(message.share(24), "icons/goal/GOAL_GIFT.tga");
            constructed++;
            makeString(message.share(36), WelcomeLetter.TITLE + "\n" + WelcomeLetter.BODY);
            constructed++;
            call(INBOX + "10AddMessageERNS1_7MessageEb", inbox, message, 1);
            if (!contains()) throw new IllegalStateException("Original inbox did not retain welcome letter");
            StartupTrace.record("local_welcome_offered", "message_id", message.getInt(0), "amount", WelcomeLetter.CRYSTALS);
            return true;
        } finally {
            for (int i = constructed - 1; i >= 0; i--) {
                game.callFunction(emulator, 0xf13320, message.share(STRING_FIELDS[i]));
                NativeHost.ensureReturned(emulator, "release local welcome string");
            }
            storage.free();
        }
    }

    private int count() {
        return (int)call("_ZNK4core8services5Inbox13GetNbMessagesEv", inbox);
    }

    private void makeString(com.sun.jna.Pointer target, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        var temporary = emulator.getMemory().malloc(utf8.length + 2, true);
        try {
            var chars = temporary.getPointer();
            chars.write(0, utf8, 0, utf8.length);
            chars.setByte(utf8.length, (byte)0);
            game.callFunction(emulator, 0xf12fc8, target, chars, chars.share(utf8.length + 1));
            NativeHost.ensureReturned(emulator, "construct local welcome string");
        } finally {
            temporary.free();
        }
    }

    private UnidbgPointer pointer(long address) { return UnidbgPointer.pointer(emulator, address); }

    private long call(String name, Object... arguments) {
        int result = game.findSymbolByName(name).call(emulator, arguments).intValue();
        NativeHost.ensureReturned(emulator, name);
        return Integer.toUnsignedLong(result);
    }
}
