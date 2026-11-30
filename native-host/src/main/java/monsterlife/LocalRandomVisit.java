package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.pointer.UnidbgPointer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import unicorn.ArmConst;

/** Routes an offline Visit Random tap to a session-owned local visitor. */
final class LocalRandomVisit {
    private static final String ACTION =
        "_ZN4game12flashNatives9community10neighbours24NativeSocialActionButtonERKN7gameswf12FunctionCallE";
    private static final String OFFLINE_DIALOG =
        "_ZN6engine3api3hud6social23TryShowSocialConnectionEv";
    private final Emulator<?> emulator;
    private final Module game;
    private boolean pending;
    private LocalRanchFriend friends;
    private UnidbgPointer activeGame;
    private LocalRanchFriend.Recipient nextFrom;

    private LocalRandomVisit(Emulator<?> emulator, Module game) {
        this.emulator = emulator;
        this.game = game;
    }

    static LocalRandomVisit install(Emulator<?> emulator, Module game) {
        var adapter = new LocalRandomVisit(emulator, game);
        long handler = game.findSymbolByName(ACTION).getAddress();
        long site = handler + 0x110;
        long popup = game.findSymbolByName(OFFLINE_DIALOG).getAddress();
        var backend = emulator.getBackend();
        var code = ByteBuffer.wrap(backend.mem_read(site, 8)).order(ByteOrder.LITTLE_ENDIAN);
        if (!branchesTo(code.getInt(0), 0xeb, site, popup)
                || !branchesTo(code.getInt(4), 0xea, site + 4, handler + 0x8c)) {
            throw new IllegalStateException("Unexpected offline Visit Random call site");
        }
        // Keep the original UI cleanup after this void call. Guest code must return
        // from the Flash callback before the game changes mode, so defer the action.
        var svc = emulator.getSvcMemory().registerSvc(new ArmSvc("local.random.visit") {
            @Override public long handle(Emulator<?> owner) {
                adapter.pending = true;
                StartupTrace.record("local_random_visit_selected");
                return 0;
            }
        });
        backend.mem_write(site, svc.getByteArray(0, Integer.BYTES));
        adapter.installNext();
        return adapter;
    }

    private void installNext() {
        long next = game.findSymbolByName("_ZN4game12flashNatives9community16NativeNextFriendERKN7gameswf12FunctionCallE").getAddress();
        long visit = game.findSymbolByName("_ZN6engine6social20SocialNetworkService15VisitANeighbourEb").getAddress();
        var entry = UnidbgPointer.pointer(emulator, visit);
        long callSite = next + 0x64;
        if (!branchesTo(UnidbgPointer.pointer(emulator,callSite).getInt(0), 0xeb, callSite, visit)
                || entry.getInt(0) != 0xe92d4070 || entry.getInt(4) != 0xe1a06001)
            throw new IllegalStateException("Unexpected Next ranch dispatch");
        var route = emulator.getSvcMemory().registerSvc(new ArmSvc("local.random.next") {
            @Override public long handle(Emulator<?> owner) {
                long service = Integer.toUnsignedLong(owner.getContext().getIntArg(0));
                long caller = Integer.toUnsignedLong(owner.getBackend().reg_read(ArmConst.UC_ARM_REG_LR).intValue());
                LocalRanchFriend.Recipient origin = null;
                if (caller == callSite + 4 && activeGame != null && activeGame.getInt(0x17758) == 2
                        && activeGame.getByte(0x1781d) == 0 && service != 0
                        && Integer.toUnsignedLong(activeGame.getInt(0x177b0)) == service)
                    origin = friends.resolve(UnidbgPointer.pointer(owner,service).getPointer(0x44));
                boolean local = origin != null && !origin.keeper().named();
                if (local) {
                    nextFrom = origin;
                    pending = true;
                    StartupTrace.record("local_random_next_selected", "from", origin.keeper().uid());
                }
                owner.getBackend().reg_write(ArmConst.UC_ARM_REG_IP, local ? 1 : 0);
                return service;
            }
        });
        // All other calls resume the original VisitANeighbour, including those for the NPCs.
        int[] code = {route.getInt(0), 0xe35c0000, 0x112fff1e,
                      entry.getInt(0), entry.getInt(4), 0xe51ff004, (int)visit + 8};
        var thunk = emulator.getSvcMemory().allocate(code.length * 4, "local-random-next");
        for (int i = 0; i < code.length; i++) thunk.setInt(i * 4L, code[i]);
        entry.setInt(0, 0xe51ff004);
        entry.setInt(4, (int)thunk.peer);
    }

    static boolean branchesTo(int word, int opcode, long from, long to) {
        int displacement = (word << 8) >> 6;
        return (word >>> 24) == opcode && from + 8 + displacement == to;
    }

    void afterFrame(LocalRanchFriend friends, LocalRanchRoster roster, boolean ranchAvailable) {
        this.friends = friends;
        if (!pending) return;
        pending = false;
        var origin = nextFrom;
        nextFrom = null;
        long address = Integer.toUnsignedLong(call("_ZN6engine4main4Game11GetInstanceEv"));
        var engine = UnidbgPointer.pointer(emulator, address);
        if (engine == null || engine.getInt(0x17758) != (origin == null ? 0 : 2)
                || engine.getByte(0x1781d) != 0) {
            unavailable("scene changed during visit request");
            return;
        }
        var service = engine.getPointer(0x177b0);
        if (service == null) {
            unavailable("social service unavailable");
            return;
        }
        if (origin != null) {
            // NativeNextFriend sets this before requesting its next recipient.
            call("_ZN6engine6social20SocialNetworkService20setWaitForNeighboardEb", service, 0);
            if (!origin.equals(friends.resolve(service.getPointer(0x44)))) {
                unavailable("previous visitor changed");
                return;
            }
        }
        if (!ranchAvailable) {
            unavailable("local ranch unavailable");
            return;
        }
        LocalRanchRoster.Keeper selected;
        try { selected = roster.next(); }
        catch (java.io.IOException failure) {
            unavailable(failure.getMessage());
            return;
        }
        long randomHandle = friends.handle(selected.uid());
        if (randomHandle == 0) {
            unavailable("local ranch unavailable");
            return;
        }
        var shared = UnidbgPointer.pointer(emulator, randomHandle);
        var visitor = shared.getPointer(0);
        if (visitor == null || shared.getPointer(4) == null
                || visitor.getInt(0x18) == 0
                || !selected.uid().equals(visitor.getPointer(0x18).getString(0))
                || call("_ZNK6engine6social12SocialFriend11IsNeighbourEv", visitor) != 0
                || call("_ZNK6engine6social12SocialFriend5IsNPCEv", visitor) != 0) {
            unavailable("visitor identity unavailable");
            return;
        }
        activeGame = engine;
        call("_ZN6engine6social20SocialNetworkService25OnNeighborsPageActivationEb", service, 0);
        // Save the real home island only when departing it. Never serialize a visitor over home.
        if (origin == null) call("_ZN6engine4main4Game14SavePlayerGameEbb", engine, 1, 0);
        call("_ZN6engine6social20SocialNetworkService16SetCurrentFriendERKN5boost10shared_ptrINS0_12SocialFriendEEE",
            service, shared);
        // The stock random-visit mode loads the selected friend's save through
        // GetSave and emits its normal visit event only after the mode starts.
        call("_ZN6engine4main4Game17RequestChangeModeEN4game5modes9GameModesEb", engine, 2, 1);
        StartupTrace.record("local_random_visit_requested", "guest_mode", 2, "uid", selected.uid());
    }

    private void unavailable(String reason) {
        StartupTrace.record("local_random_visit_unavailable", "reason", reason);
        call(OFFLINE_DIALOG);
    }

    private int call(String name, Object... args) {
        int value = game.findSymbolByName(name).call(emulator, args).intValue();
        NativeHost.ensureReturned(emulator, name);
        return value;
    }
}
