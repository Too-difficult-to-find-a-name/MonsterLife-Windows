package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.pointer.UnidbgPointer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Selects stable model variants from the user's own six NPC ranches. */
final class LocalRanchSpecies {
    // Element order cross-checked against the Monstres workbook. A digest covers the
    // entire expanded monster section, including its slot order and evolution records.
    private record Layout(String digest, String elements) {}
    private static final Map<String, Layout> LAYOUTS = Map.of(
        "npc01save01", new Layout("bb160f3b41ca08339a263a3988c80a1712bce6a916f921174b225a3dab653217", "EWFE"),
        "npc01save02", new Layout("9acfa061fa29f69f5a079fd859ed5a74f5bafc3be1e611005f82594a941547cf", "EWFEA"),
        "npc01save03", new Layout("83b6569305cb62921f548705c7228d90cf3130c6887eafb4cca5494541f8abd4", "WEFAFWWAEEEFEWWAA"),
        "npc02save01", new Layout("792227db4782c9bb149ded48ffe723f9b99820d8feb8f45913052a0aed2e9fe7", "EEWF"),
        "npc02save02", new Layout("04c54bf52a96e8de52f49e9fa147c5f37a58201998975c111420a807896be324", "EWFAWFEFW"),
        "npc02save03", new Layout("bbf9c0b41148b1434765829fb7cd7639d18df71624ad756d18ebdb1b458762fc", "EFAEWWAWWEEFEAAFEF"));
    private static final List<String> ROTATION = List.of("npc01save01", "npc01save02", "npc02save01",
        "npc02save02", "npc01save03", "npc02save03");
    private static final String SAVE = "_ZN4core4save8SaveData";
    private static final int MODEL_BYTES = 36;
    private static final int MONSTER_BUFFER_OFFSET = 4 + 2 * 16;
    record Model(String id, char element, int stage) {}
    record Slot(int offset, Model model) {}
    record Change(int offset, String before, String after) {}
    private final Map<String, List<Slot>> layouts = new HashMap<>();
    private final SortedSet<Model> catalog = new TreeSet<>(Comparator.comparing(Model::id).thenComparingInt(Model::stage));

    static String template(int index, String handy) {
        if (index == 0) return handy;
        if (index == 1) return "npc01save03";
        if (index == 6) return "npc02save03";
        return ROTATION.get(Math.floorMod(index - 2, ROTATION.size()));
    }

    void register(Emulator<?> emulator, Module game, String key, UnidbgPointer image, int length) {
        if (layouts.containsKey(key)) return;
        // The constructor initializes seven DataBuffers and the factory containers
        // through +0xfc. Use the stock loader and destructor at a guest-safe frame.
        var memory = emulator.getMemory().malloc(256, true);
        var save = memory.getPointer();
        try {
            game.findSymbolByName(SAVE + "C1Eb").call(emulator, save, 0);
            NativeHost.ensureReturned(emulator, "construct ranch model catalog");
            try {
                int ok = game.findSymbolByName(SAVE + "14LoadFromBufferEPci").call(emulator, save, image.share(4), length-4).intValue();
                NativeHost.ensureReturned(emulator, "read original ranch models");
                if (ok != 1) throw new IllegalStateException("Invalid ranch model source " + key);
                byte[] bytes = section(save, key);
                var slots = readSlots(bytes, LAYOUTS.get(key).elements());
                layouts.put(key, slots);
                for (Slot slot : slots) catalog.add(slot.model());
            } finally {
                game.findSymbolByName(SAVE + "D1Ev").call(emulator, save);
                NativeHost.ensureReturned(emulator, "release ranch model catalog");
            }
        } finally {
            memory.free();
        }
    }

    // Called immediately after a successful local guest load and before scene construction.
    void apply(Emulator<?> emulator, long address, String key, int index) {
        var save = UnidbgPointer.pointer(emulator, address);
        section(save, key);
        var slots = Objects.requireNonNull(layouts.get(key));
        var buffer = save.getPointer(MONSTER_BUFFER_OFFSET + 4);
        var changes = select(index, slots, catalog);
        for (Change change : changes) {
            byte[] id = change.after().getBytes(StandardCharsets.US_ASCII);
            buffer.write(change.offset(), id, 0, id.length);
        }
        StartupTrace.record("local_ranch_species", "keeper_index", index, "template", key,
            "monsters", slots.size(), "substitutions", changes.size(), "changes", changes.toString());
    }

    static List<Change> select(int index, List<Slot> slots, Collection<Model> catalog) {
        // Clover and the first diverse named and random ranch keep every stock species.
        if (index == 0 || index == 1 || index == 6) return List.of();
        Random random = new Random(0x52616e6368L + (long) index * 0x9e3779b9L);
        var order = new ArrayList<>(slots);
        Collections.shuffle(order, random);
        var originalAndAdded = new HashSet<String>();
        for (Slot slot : slots) originalAndAdded.add(slot.model().id());
        var changes = new ArrayList<Change>();
        for (Slot slot : order) {
            var choices = catalog.stream().filter(m -> m.element() == slot.model().element()
                && m.stage() == slot.model().stage() && !originalAndAdded.contains(m.id()))
                .map(Model::id).distinct().sorted().toList();
            if (choices.isEmpty()) continue;
            String replacement = choices.get(random.nextInt(choices.size()));
            changes.add(new Change(slot.offset(), slot.model().id(), replacement));
            originalAndAdded.add(replacement);
            if (changes.size() >= (slots.size() + 2) / 3) break;
        }
        return changes;
    }

    private static byte[] section(UnidbgPointer save, String key) {
        int size = save.getInt(MONSTER_BUFFER_OFFSET + 12);
        if (size < 12 || size > 65536) throw new IllegalStateException("Invalid local ranch monster section size");
        byte[] bytes = save.getPointer(MONSTER_BUFFER_OFFSET + 4).getByteArray(0, size);
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            Layout layout = LAYOUTS.get(key);
            if (layout == null || !layout.digest().equals(hash))
                throw new IllegalStateException("Unexpected model layout for " + key);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        return bytes;
    }

    private static List<Slot> readSlots(byte[] bytes, String elements) {
        var data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int count = data.getInt(0);
        if (count != elements.length()) throw new IllegalStateException("Unexpected local ranch model count");
        List<Slot> result = new ArrayList<>(count);
        for (int offset = 12; offset + 108 <= bytes.length; offset++) {
            if (data.getInt(offset - 4) != MODEL_BYTES) continue;
            String id = new String(bytes, offset, MODEL_BYTES, StandardCharsets.US_ASCII);
            if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) continue;
            int stage = data.getInt(offset + 104);
            if (result.size() >= count || stage < 0 || stage > 2) throw new IllegalStateException("Unexpected local monster record");
            result.add(new Slot(offset, new Model(id, elements.charAt(result.size()), stage)));
        }
        if (result.size() != count) throw new IllegalStateException("Incomplete local ranch monster list");
        return List.copyOf(result);
    }
}
