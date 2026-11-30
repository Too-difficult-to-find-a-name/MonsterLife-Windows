package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.pointer.UnidbgPointer;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Handles explicit achievement and level-up Share actions in the desktop profile. */
final class LocalGameShare {
    private static final String FLASH = "_ZN4game12flashNatives";
    private static final String ARGUMENT = "ERKN7gameswf12FunctionCallE";
    private static final String SHARE = "_ZN6engine3api3hud6social15TryShowShareGuiENS_6social26SocialNetworkSharableEventE";
    private static final String EVENT = "_ZN6engine4goal16RequirementEvent";
    private static final int SHARE_REQUIREMENT_EVENT = 0x4b;

    private final Emulator<?> emulator;
    private final Module game;
    private final BooleanSupplier saveShare;
    private final Consumer<String> showNotice;
    private final LocalShareProgress progress;
    private final ArrayDeque<Integer> requests = new ArrayDeque<>();

    LocalGameShare(Emulator<?> emulator, Module game, BooleanSupplier saveShare) {
        this(emulator, game, saveShare, notice -> {});
    }

    LocalGameShare(Emulator<?> emulator, Module game, BooleanSupplier saveShare, Consumer<String> showNotice) {
        this.emulator = emulator;
        this.game = game;
        this.saveShare = Objects.requireNonNull(saveShare);
        this.showNotice = Objects.requireNonNull(showNotice);
        this.progress = new LocalShareProgress(emulator, game);
        long monster = address(FLASH + "10hudManager34NativeLevelUpMonsterDialogShareBtn" + ARGUMENT);
        long player = address(FLASH + "10hudManager33NativeLevelUpPlayerDialogShareBtn" + ARGUMENT);
        long achievement = address(FLASH + "11achievement31NativeAchievementDialogShareBtn" + ARGUMENT);
        long[] sites = { monster + 0x78, monster + 0x8c, player + 0x78, player + 0x90,
                         achievement + 0x140, achievement + 0x184 };
        long[] targets = { address(SHARE + "NS3_17SocialNetworkTypeEPNS_4goal11AchievementE"),
                           address(SHARE + "PNS_4goal11AchievementE") };
        // Validate the whole profile before modifying guest memory. The free-currency
        // shop has its own sharing path; the three dialog handlers are the only callers here.
        for (int i = 0; i < sites.length; i++) {
            int word = UnidbgPointer.pointer(emulator, sites[i]).getInt(0);
            if (!LocalRandomVisit.branchesTo(word, 0xeb, sites[i], targets[i % 2])) {
                throw new IllegalStateException("Unexpected Share dialog dispatch at " + Long.toHexString(sites[i]));
            }
        }
        var route = emulator.getSvcMemory().registerSvc(new ArmSvc("local.share.dialog") {
            @Override public long handle(Emulator<?> owner) {
                int type = owner.getContext().getIntArg(0);
                requests.addLast(type);
                StartupTrace.record("local_share_requested", "share_type", type);
                return 0; // The original call is void. The Flash callback continues normally.
            }
        });
        for (long site : sites) emulator.getBackend().mem_write(site, route.getByteArray(0, Integer.BYTES));
    }

    void afterFrame() {
        while (!requests.isEmpty()) {
            int type = requests.removeFirst();
            if (!saveShare.getAsBoolean()) {
                StartupTrace.record("local_share_not_delivered", "share_type", type);
                continue;
            }
            // PostToWall and GoalStart_Share use this same eight-byte RequirementEvent.
            var event = emulator.getMemory().malloc(8, true);
            try {
                game.findSymbolByName(EVENT + "C1ENS1_9eventTypeE")
                    .call(emulator, event.getPointer(), SHARE_REQUIREMENT_EVENT);
                NativeHost.ensureReturned(emulator, "construct local Share event");
                var before = progress.active();
                game.findSymbolByName(EVENT + "4FireEv").call(emulator, event.getPointer());
                NativeHost.ensureReturned(emulator, "deliver local Share event");
                String status = progress.afterShare(before);
                // All three retail posting callbacks play this same audio event after dispatch.
                var cue = UnidbgPointer.pointer(emulator, game.base + 0x114f208);
                var name = cue.getPointer(0);
                if (name != null && "EVT_LEVELUP_SPLASH_SHARE".equals(name.getString(0))) {
                    game.findSymbolByName("_ZN6engine3api5sound9PlaySoundERKSs").call(emulator, cue);
                    NativeHost.ensureReturned(emulator, "play original Share confirmation");
                    StartupTrace.record("local_share_sound", "cue", "EVT_LEVELUP_SPLASH_SHARE");
                }
                String message = "Share saved locally\n" + status;
                if (type == 2) message += "\nTrophy rewards are granted when earned.";
                StartupTrace.record("local_share_event", "share_type", type, "status", status);
                showNotice.accept(message);
            } finally {
                event.free();
            }
        }
    }

    private long address(String name) {
        var symbol = game.findSymbolByName(name);
        if (symbol == null) throw new IllegalStateException("Missing Share dialog symbol " + name);
        return symbol.getAddress();
    }
}
