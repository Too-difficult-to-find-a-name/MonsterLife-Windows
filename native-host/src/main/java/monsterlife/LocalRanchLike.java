package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.pointer.UnidbgPointer;
import unicorn.ArmConst;
import java.util.LinkedHashSet;

/** Records an actual Like against the visited local keeper's original per-UID marker. */
final class LocalRanchLike {
    private static final String LIKE = "_ZN6engine3api8gameplay17LikeCurrentFriendEv";
    private static final String UPDATE = "_ZN6engine3api8gameplay25UpdateFriendToLeaderboardERKN5boost10shared_ptrINS_6social12SocialFriendEEE";
    private static final String LIKED = "_ZN6engine3api8gameplay13IsFriendLikedERKN5boost10shared_ptrINS_6social12SocialFriendEEE";
    private static final String REFRESH = "_ZN6engine3api3hud6social14FillFriendDataERKN5boost10shared_ptrINS_6social12SocialFriendEEEb";
    private static final String SET_REPUTATION = "_ZN6engine6social12SocialFriend13SetReputationEj";
    private static final String GET_REPUTATION = "_ZNK6engine6social12SocialFriend13GetReputationEv";
    private final Emulator<?> emulator;
    private final Module game;
    private final LocalRanchFriend registry;
    private final LinkedHashSet<LocalRanchFriend.Recipient> pending = new LinkedHashSet<>();
    private int observedEpoch = -1;

    LocalRanchLike(Emulator<?> emulator, Module game, LocalRanchFriend registry) {
        this.emulator = emulator;
        this.game = game;
        this.registry = registry;
        // Only the LikeCurrentFriend call can redirect an update to this local recipient.
        long update = game.findSymbolByName(UPDATE).getAddress();
        long likeSite = game.findSymbolByName(LIKE).getAddress() + 0x27c;
        var entry = pointer(update);
        if (!LocalRandomVisit.branchesTo(pointer(likeSite).getInt(0), 0xeb, likeSite, update)
                || entry.getInt(0) != 0xe92d4030 || entry.getInt(4) != 0xe24dd014) {
            throw new IllegalStateException("Unexpected local ranch Like dispatch");
        }
        var svc = emulator.getSvcMemory().registerSvc(new ArmSvc("local.ranch.receiveLike") {
            @Override public long handle(Emulator<?> owner) {
                long handle = Integer.toUnsignedLong(owner.getContext().getIntArg(0));
                long caller = Integer.toUnsignedLong(owner.getBackend().reg_read(ArmConst.UC_ARM_REG_LR).intValue());
                var friend = handle == 0 || caller != likeSite + 4 ? null : pointer(handle).getPointer(0);
                var recipient = registry.resolve(friend);
                if (recipient != null) pending.add(recipient);
                owner.getBackend().reg_write(ArmConst.UC_ARM_REG_IP, recipient == null ? 0 : 1);
                return handle;
            }
        });
        // Return on local delivery, otherwise replay the stock leaderboard prologue.
        var code = new int[]{svc.getInt(0), 0xe35c0000, 0x112fff1e,
            entry.getInt(0), entry.getInt(4), 0xe51ff004, (int)update + 8};
        var thunk = emulator.getSvcMemory().allocate(code.length * 4, "local-ranch-like");
        for (int i = 0; i < code.length; i++) thunk.setInt(i * 4L, code[i]);
        entry.setInt(0, 0xe51ff004);
        entry.setInt(4, (int)thunk.peer);
    }

    void afterFrame() {
        if (pending.isEmpty() && observedEpoch == registry.epoch()) return;
        if (registry.handyAddress() != 0) {
            int baseReputation = (int)call(GET_REPUTATION, pointer(registry.handyAddress()));
            if (observedEpoch != registry.epoch()) {
                for (var local : registry.all()) update(local, baseReputation, false);
            }
            for (var local : pending) {
                if (local.equals(registry.get(local.keeper().uid()))) update(local, baseReputation, true);
            }
        }
        pending.clear();
        observedEpoch = registry.epoch();
    }

    private void update(LocalRanchFriend.Recipient local, int baseReputation, boolean delivered) {
        var recipient = pointer(local.handle());
        boolean liked = (call(LIKED, recipient) & 255) != 0;
        if (delivered && !liked) {
            var manager = pointer(call("_ZN4core9keyvalues23FriendsKeyValuesManager11GetInstanceEv"));
            var constants = pointer(call("_ZN4core8services16ConstantsManager11GetInstanceEv")).getPointer(0);
            // The stock leaderboard completion uses UID -> the game's Liked string.
            // AddValue also invokes the manager's persistence method.
            call("_ZN4core9keyvalues16KeyValuesManager8AddValueERKSsS3_", manager,
                recipient.getPointer(0).share(0x18), constants.share(0x63c + 8));
            liked = (call(LIKED, recipient) & 255) != 0;
            if (!liked) throw new IllegalStateException("Local vote missing from guest friend values");
        }
        int reputation = baseReputation + (liked ? 1 : 0);
        call(SET_REPUTATION, recipient.getPointer(0), reputation);
        if (delivered) call(REFRESH, recipient, 1);
        StartupTrace.record(delivered ? "local_ranch_like" : "local_ranch_like_loaded", "uid", local.keeper().uid(),
            "reputation", reputation, "liked", liked, "recipient", local.keeper().named() ? "named" : "random");
    }

    private UnidbgPointer pointer(long address) { return UnidbgPointer.pointer(emulator, address); }
    private long call(String name, Object... args) {
        int value = game.findSymbolByName(name).call(emulator, args).intValue();
        NativeHost.ensureReturned(emulator, name);
        return Integer.toUnsignedLong(value);
    }
}
