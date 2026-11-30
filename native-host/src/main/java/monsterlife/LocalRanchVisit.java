package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipFile;
import unicorn.ArmConst;

/** A local ranch transport. The guest still selects its visit mode and parses its own save format. */
final class LocalRanchVisit implements AutoCloseable {
    private static final String IS_NPC = "_ZNK6engine6social12SocialFriend5IsNPCEv";
    private static final String GET_SAVE = "_ZN6engine6social24SocialNetworkServiceImpl7GetSaveERKN5boost10shared_ptrINS0_12SocialFriendEEERN4core4save8SaveDataE";
    private static final String LOAD_BUFFER = "_ZN4core4save8SaveData14LoadFromBufferEPci";
    private final Emulator<?> emulator;
    private final Module module;
    private final Path payload, directory;
    private record RanchImage(String template, MemoryBlock data, int size) {}
    private record Load(LocalRanchRoster.Keeper keeper, RanchImage image, long destination) {}
    private final LocalRanchSpecies species = new LocalRanchSpecies();
    private final LocalRanchFriend friends;
    private final LocalRanchRoster roster;
    private final Map<String,RanchImage> templates = new HashMap<>();
    private final Map<LocalRanchRoster.Keeper,RanchImage> ranches = new HashMap<>();
    private final Map<Long,Load> loads = new HashMap<>();
    private final Map<LocalRanchRoster.Keeper,LocalRanchGift> mailboxes = new HashMap<>();

    LocalRanchVisit(Emulator<?> emulator, Module module, Path root, Path filesystem,
                    LocalRanchFriend friends, LocalRanchRoster roster) {
        this.emulator = emulator;
        this.module = module;
        this.friends = friends;
        this.roster = roster;
        payload = root.resolve("original/agmod/payload");
        directory = filesystem.resolve("local-ranches");
        install();
    }

    private LocalRanchRoster.Keeper keeper(UnidbgPointer object) {
        var recipient = friends.resolve(object);
        return recipient == null ? null : recipient.keeper();
    }

    private long symbol(String name) { return module.findSymbolByName(name).getAddress(); }
    private void install() {
        var backend = emulator.getBackend();
        // Only select a local carrier at the named visit and daily-gift transport boundaries.
        // The object's identity still goes through the stock IsNPC at every other call site.
        int route = svc(new ArmSvc("LocalRanchCarrier") {
            @Override public long handle(Emulator<?> e) {
                int ret = (int)(e.getBackend().reg_read(ArmConst.UC_ARM_REG_LR).longValue() - module.base);
                int object = e.getContext().getIntArg(0);
                boolean visit = ret == 0x4f19e0 || ret == 0x4f1a10 || ret == 0x4edf4c;
                if (visit || LocalRanchGift.isGiftSite(ret)) {
                    var target = keeper(UnidbgPointer.pointer(e, Integer.toUnsignedLong(object)));
                    if (target != null && ranches.containsKey(target) && (visit || mailboxes.get(target).useLocalDelivery(e, module.base, ret))) {
                        StartupTrace.record("local_ranch_dispatch", "uid", target.uid(), "return_offset", StartupTrace.hex(ret));
                        return 1;
                    }
                }
                return Integer.toUnsignedLong(object);
            }
        });
        long npc = symbol(IS_NPC);
        // SVC returns either the untouched this pointer or 1 for a local transport match.
        installThunk(npc, 0xe92d4070, 0xe24dd010, new int[]{
            route, 0xe3500001, 0x012fff1e, 0xe92d4070, 0xe24dd010, 0xe51ff004, (int)npc + 8
        });

        int start = svc(new ArmSvc("LocalRanchReadSave") {
            @Override public long handle(Emulator<?> e) {
                var args = e.getContext();
                var ref = UnidbgPointer.pointer(e, Integer.toUnsignedLong(args.getIntArg(1)));
                var target = ref == null ? null : keeper(ref.getPointer(0));
                RanchImage image = ranches.get(target);
                boolean local = image != null;
                backend.reg_write(ArmConst.UC_ARM_REG_IP, local ? 1 : 0);
                if (!local) return Integer.toUnsignedLong(args.getIntArg(0));
                long destination = Integer.toUnsignedLong(args.getIntArg(2));
                long sp = Integer.toUnsignedLong(backend.reg_read(ArmConst.UC_ARM_REG_SP).intValue());
                loads.put(sp, new Load(target, image, destination));
                backend.reg_write(ArmConst.UC_ARM_REG_R1, image.data().getPointer().peer + 4);
                backend.reg_write(ArmConst.UC_ARM_REG_R2, image.size() - 4);
                return destination;
            }
        });
        int done = svc(new ArmSvc("LocalRanchReadResult") {
            @Override public long handle(Emulator<?> e) {
                int result = e.getContext().getIntArg(0);
                // The local thunk preserves {r4,lr} around LoadFromBuffer.
                long callerSp = Integer.toUnsignedLong(backend.reg_read(ArmConst.UC_ARM_REG_SP).intValue() + 8);
                Load load = loads.remove(callerSp);
                if (load == null) throw new IllegalStateException("Missing ranch load context");
                if ((result & 255) != 0) {
                    species.apply(e, load.destination(), load.image().template(), load.keeper().index());
                    if (!load.keeper().named()) {
                        try { roster.visited(load.keeper()); }
                        catch (IOException failure) {
                            StartupTrace.record("local_visit_order_write_failed", "uid", load.keeper().uid(), "reason", failure.toString());
                        }
                    }
                }
                StartupTrace.record("local_ranch_load", "uid", load.keeper().uid(), "source", load.image().template(),
                    "bytes", load.image().size(), "native_result", result);
                return Integer.toUnsignedLong(result);
            }
        });
        long save = symbol(GET_SAVE);
        // For a local recipient the prepared arguments call LoadFromBuffer and return its actual
        // success/failure. Otherwise replay the displaced prologue and resume GetSave.
        installThunk(save, 0xe92d4070, 0xe1a06000, new int[]{
            start, 0xe35c0000, 0x0a000004, 0xe92d4010, 0xe59fc018, 0xe12fff3c,
            done, 0xe8bd8010, 0xe92d4070, 0xe1a06000, 0xe51ff004, (int)save + 8, (int)symbol(LOAD_BUFFER)
        });
    }

    private int svc(ArmSvc service) { return emulator.getSvcMemory().registerSvc(service).getInt(0); }

    private void installThunk(long site, int first, int second, int[] instructions) {
        var entry = UnidbgPointer.pointer(emulator, site);
        if (entry.getInt(0) != first || entry.getInt(4) != second)
            throw new IllegalStateException("Unexpected NPC transport prologue");
        var thunk = emulator.getSvcMemory().allocate(instructions.length * 4, "local-ranch-route");
        for (int i = 0; i < instructions.length; i++) thunk.setInt(i * 4L, instructions[i]);
        entry.setInt(0, 0xe51ff004);
        entry.setInt(4, (int)thunk.peer);
    }

    boolean ready() { return ranches.size() == LocalRanchRoster.ALL.size(); }

    @Override public void close() {
        templates.values().forEach(image -> image.data().free());
        templates.clear();
        ranches.clear();
        loads.clear();
    }

    void update(long handy) {
        if (ready() || handy == 0) return;
        var donor = UnidbgPointer.pointer(emulator, handy);
        if (!"npc:npc_2".equals(donor.getPointer(0x18).getString(0)))
            throw new IllegalStateException("Handy has unexpected NPC identity");
        int game = module.findSymbolByName("_ZN6engine4main4Game11GetInstanceEv").call(emulator).intValue();
        NativeHost.ensureReturned(emulator,"get game for local ranch");
        var key = emulator.getMemory().malloc(4,true);
        try {
            module.findSymbolByName("_ZNK6engine3npc10NpcManager16GetSaveKeyForNpcEi")
                .call(emulator, key.getPointer(), game + 0x17824, 2);
            NativeHost.ensureReturned(emulator,"select original Handy ranch");
            String selected = key.getPointer().getPointer(0).getString(0);
            // Old GNU string returned by value. Use the same destructor as GetSaveKeyForNpc.
            module.callFunction(emulator, 0xf13320, key.getPointer());
            NativeHost.ensureReturned(emulator,"destroy ranch key");
            if (selected.isEmpty()) return; // table not yet loaded
            if (!selected.matches("npc02save0[1-3]")) throw new IllegalStateException("Invalid Handy save key: " + selected);
            for (var keeper : LocalRanchRoster.ALL) {
                String template = LocalRanchSpecies.template(keeper.index(), selected);
                RanchImage image = templates.get(template);
                if (image == null) {
                    Path cache = directory.resolve(template.equals(selected) ? "Clover" : "templates");
                    byte[] bytes = materialize(payload, cache, template);
                    MemoryBlock block = emulator.getMemory().malloc(bytes.length, true);
                    block.getPointer().write(0, bytes, 0, bytes.length);
                    image = new RanchImage(template, block, bytes.length);
                    templates.put(template, image);
                    species.register(emulator, module, template, block.getPointer(), bytes.length);
                }
                ranches.put(keeper, image);
                mailboxes.put(keeper, new LocalRanchGift(directory.resolve(keeper.name()), keeper.uid()));
                StartupTrace.record("local_ranch_copy", "uid", keeper.uid(), "member", "npc/"+template+".sav", "bytes", image.size());
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot prepare local ranch",failure);
        } finally {
            key.free();
        }
    }

    static byte[] materialize(Path payload, Path directory, String key) throws IOException {
        if (!key.matches("npc0[12]save0[1-3]")) throw new IOException("Invalid local ranch template");
        String name = key + ".sav";
        String packageId = "com.gameloft.android.ANMP.GloftMKHM.obb";
        for (String layer : new String[]{"patch.1159.", "main.111."}) {
            try (var archive = new ZipFile(payload.resolve(layer + packageId).toFile())) {
                var entry = archive.getEntry("npc/" + name);
                if (entry == null) continue;
                if (entry.getSize() < 8 || entry.getSize() > 65536) throw new IOException("Unexpected NPC save length");
                byte[] bytes;
                try (var input = archive.getInputStream(entry)) { bytes = input.readNBytes((int)entry.getSize() + 1); }
                if (bytes.length != entry.getSize() || ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt() != bytes.length - 4)
                    throw new IOException("NPC save has invalid file framing");
                Files.createDirectories(directory);
                var destination = directory.resolve(name);
                if (!Files.exists(destination)) {
                    var temp = Files.createTempFile(directory, "clover-", ".tmp");
                    try {
                        Files.write(temp,bytes);
                        try { Files.move(temp,destination); } catch (FileAlreadyExistsException ignored) { }
                    } finally { Files.deleteIfExists(temp); }
                }
                byte[] copy = Files.readAllBytes(destination);
                if (!Arrays.equals(copy,bytes)) throw new IOException("Unexpected local ranch cache contents");
                return copy;
            }
        }
        throw new IOException("No original NPC ranch in the expansion files: " + key);
    }
}
