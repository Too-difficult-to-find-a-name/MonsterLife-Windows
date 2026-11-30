package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Owns guest shared_ptr handles for the local ranches. Only named neighbors enter the social list. */
final class LocalRanchFriend {
    static final String UID = "local_clover";
    private static final String FRIEND = "_ZN6engine6social12SocialFriend";
    private static final String LOOKUP = "_ZN6engine6social20SocialNetworkService14GetFriendByUIDERKSs";
    private static final String DESTROY = "_ZN5boost10shared_ptrIN6engine6social12SocialFriendEED1Ev";
    private static final String ADD = "_ZN6engine6social24SocialNetworkServiceImpl9AddFriendERKN5boost10shared_ptrINS0_12SocialFriendEEE";
    record Recipient(LocalRanchRoster.Keeper keeper, long handle, long address) {
        boolean matches(long object, String uid) {
            return object != 0 && object == address && keeper.uid().equals(uid);
        }
    }

    private final Map<String, Recipient> byUid = new LinkedHashMap<>();
    private final Map<Long, Recipient> byObject = new HashMap<>();
    private long handyAddress, implementation;
    private int mapSize, epoch;
    private MemoryBlock handles;

    long handyAddress() { return handyAddress; }
    int epoch() { return epoch; }
    Collection<Recipient> all() { return byUid.values(); }
    Recipient get(String uid) { return byUid.get(uid); }
    long handle(String uid) {
        var recipient = get(uid);
        return recipient == null ? 0 : recipient.handle();
    }

    Recipient resolve(UnidbgPointer object) {
        if (object == null) return null;
        var recipient = byObject.get(object.peer);
        if (recipient == null) return null;
        var identifier = object.getPointer(0x18);
        return identifier != null && recipient.matches(object.peer,identifier.getString(0)) ? recipient : null;
    }

    private static long call(Emulator<?> e, Module m, String name, Object... args) {
        long result = Integer.toUnsignedLong(m.findSymbolByName(name).call(e, args).intValue());
        NativeHost.ensureReturned(e, name);
        return result;
    }

    private static UnidbgPointer pointer(Emulator<?> e, long address) {
        return UnidbgPointer.pointer(e, address);
    }

    void update(Emulator<?> e, Module m) {
        var game = pointer(e, call(e, m, "_ZN6engine4main4Game11GetInstanceEv"));
        var service = game.getPointer(0x177b0);
        if (service == null || service.getPointer(0x188) == null || service.getInt(0x18) < 2) {
            close(e,m);
            return;
        }
        var constants = pointer(e,call(e,m,"_ZN4core8services16ConstantsManager11GetInstanceEv")).getPointer(0);
        if (constants == null) return;
        var donorSlot = pointer(e,call(e,m,LOOKUP,service,constants.share(0x1a00)));
        var donor = donorSlot.getPointer(0);
        if (donor == null) {
            close(e,m);
            return;
        }
        // Map nodes are owned by the social service. Holding our own references keeps
        // recipients alive even between a game-side list reset and our periodic check.
        var impl = service.getPointer(0x188);
        var clover = get(UID);
        if (clover != null && impl.peer == implementation && donor.peer == handyAddress && mapSize == service.getInt(0x18)) {
            var probe = pointer(e,call(e,m,LOOKUP,service,pointer(e,clover.address()).share(0x18))).getPointer(0);
            if (probe != null && probe.peer == clover.address()) return;
        }
        close(e,m);
        handles = e.getMemory().malloc(LocalRanchRoster.ALL.size() * 8, true);
        try {
            for (var keeper : LocalRanchRoster.ALL) {
                var slot = pointer(e,handles.getPointer().peer + byUid.size() * 8L);
                install(e,m,keeper,service,impl,donorSlot,donor,slot);
                var recipient = new Recipient(keeper,slot.peer,slot.getPointer(0).peer);
                byUid.put(keeper.uid(),recipient);
                byObject.put(recipient.address(),recipient);
            }
            handyAddress = donor.peer;
            implementation = impl.peer;
            mapSize = service.getInt(0x18);
            epoch++;
            StartupTrace.record("local_ranch_registry", "keepers", byUid.size(), "registered_friends", mapSize);
        } catch (RuntimeException failure) {
            close(e,m);
            throw failure;
        }
    }

    private void install(Emulator<?> e, Module m, LocalRanchRoster.Keeper keeper,
                         UnidbgPointer service, UnidbgPointer impl, UnidbgPointer donorSlot,
                         UnidbgPointer donor, UnidbgPointer slot) {
        var strings = e.getMemory().malloc(8, true);
        var uid = strings.getPointer();
        var name = pointer(e,uid.peer + 4);
        try {
            makeString(e,m,uid,keeper.uid());
            try {
                // The underlying map can survive a scene change. Adopt its current
                // guest object rather than giving one UID two independent reputations.
                if (keeper.named()) {
                    var existing = pointer(e,call(e,m,LOOKUP,service,uid));
                    if (existing.getPointer(0) != null) {
                        slot.setPointer(0,existing.getPointer(0));
                        call(e,m,"_ZN5boost6detail12shared_countC1ERKS1_",slot.share(4),existing.share(4));
                        return;
                    }
                }
                makeString(e,m,name,keeper.name());
                try {
                    construct(e,m,donor,donorSlot,uid,name,slot,keeper.named());
                    if (keeper.named()) {
                        try {
                            call(e,m,ADD,impl,slot);
                            var registered = pointer(e,call(e,m,LOOKUP,service,uid)).getPointer(0);
                            if (registered == null || registered.peer != slot.getPointer(0).peer)
                                throw new IllegalStateException("Could not register local neighbor " + keeper.uid());
                        } catch (RuntimeException failure) {
                            call(e,m,DESTROY,slot);
                            throw failure;
                        }
                    }
                } finally {
                    destroyString(e,m,name);
                }
            } finally {
                destroyString(e,m,uid);
            }
        } finally {
            strings.free();
        }
    }

    private static void makeString(Emulator<?> e, Module m, UnidbgPointer destination, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        var text = e.getMemory().malloc(bytes.length + 2, true);
        try {
            var chars = text.getPointer();
            chars.write(0,bytes,0,bytes.length);
            chars.setByte(bytes.length,(byte)0);
            m.callFunction(e,0xf12fc8,destination,chars,chars.share(bytes.length+1));
            NativeHost.ensureReturned(e,"construct local friend string");
        } finally {
            text.free();
        }
    }

    private static void destroyString(Emulator<?> e, Module m, UnidbgPointer string) {
        m.callFunction(e,0xf13320,string);
        NativeHost.ensureReturned(e,"destroy local friend string");
    }

    private static void construct(Emulator<?> e, Module m, UnidbgPointer donor, UnidbgPointer donorHandle,
                                  UnidbgPointer uid, UnidbgPointer name, UnidbgPointer handle, boolean neighbour) {
        var friend = pointer(e,call(e,m,"_Znwjcjjj",64,0,0,0,0));
        call(e,m,FRIEND+"C1ENS0_17SocialNetworkTypeERKSs",friend,16,uid);
        var control = pointer(e,call(e,m,"_Znwj",16));
        // Match the NPC provider's guest allocator, deleter and Boost ownership layout.
        control.setPointer(0, donorHandle.getPointer(4).getPointer(0));
        control.setInt(4,1);
        control.setInt(8,1);
        control.setPointer(12,friend);
        handle.setPointer(0,friend);
        handle.setPointer(4,control);
        try {
            call(e,m,FRIEND+"7SetNameERKSs",friend,name);
            call(e,m,FRIEND+"13SetAvatarPathERKSs",friend,donor.share(12));
            call(e,m,FRIEND+"8SetLevelEj",friend,donor.getInt(0x30));
            call(e,m,FRIEND+"13SetReputationEj",friend,donor.getInt(0x2c));
            call(e,m,FRIEND+"14SetIsNeighbourEb",friend,neighbour?1:0);
            call(e,m,FRIEND+"21ResetFlashFriendIndexEv",friend);
        } catch (RuntimeException failure) {
            call(e,m,DESTROY,handle);
            throw failure;
        }
    }

    void close(Emulator<?> e, Module m) {
        if (handles == null) return;
        for (var recipient : byUid.values()) call(e,m,DESTROY,pointer(e,recipient.handle()));
        handles.free();
        handles = null;
        byUid.clear();
        byObject.clear();
        handyAddress = implementation = 0;
        mapSize = 0;
        epoch++;
    }
}
