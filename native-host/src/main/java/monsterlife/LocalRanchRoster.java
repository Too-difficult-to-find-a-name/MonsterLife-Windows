package monsterlife;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Stable local identities and the draw order for Visit Random on one game profile. */
final class LocalRanchRoster {
    record Keeper(int index, String uid, String name, boolean named) {}
    private static final List<String> NEIGHBORS = List.of("Clover", "Fern", "Hazel", "Jasper", "Maple", "Wren");
    private static final List<String> VISITORS = List.of(
        "Alder", "Birch", "Coral", "Dawn", "Ember", "Flint", "Gale", "Heath", "Iris", "Juniper",
        "Kai", "Lark", "Moss", "Nora", "Olive", "Pebble", "Quill", "Reed", "Sage", "Terra",
        "Uma", "Vale", "Willow", "Yarrow", "Zinnia", "Atlas", "Briar", "Cedar", "Delta", "Echo");
    static final List<Keeper> ALL;
    private static final Map<String,Keeper> BY_UID;
    private static final List<String> RANDOM_UIDS;
    static {
        var keepers = new ArrayList<Keeper>();
        var names = new ArrayList<>(NEIGHBORS);
        names.addAll(VISITORS);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            String uid = "local_" + name.toLowerCase(Locale.ROOT);
            keepers.add(new Keeper(i, uid, name, i < NEIGHBORS.size()));
        }
        ALL = List.copyOf(keepers);
        BY_UID = ALL.stream().collect(Collectors.toUnmodifiableMap(Keeper::uid, Function.identity()));
        RANDOM_UIDS = ALL.stream().filter(k -> !k.named()).map(Keeper::uid).toList();
    }
    static Keeper byUid(String uid) { return BY_UID.get(uid); }

    private final Path orderFile;
    private List<String> order;

    LocalRanchRoster(Path directory) {
        orderFile = directory.resolve("visit-order.txt");
    }

    Keeper next() throws IOException {
        if (order == null) {
            try {
                var stored = Files.readAllLines(orderFile, StandardCharsets.UTF_8);
                if (stored.size() == RANDOM_UIDS.size() && new HashSet<>(stored).containsAll(RANDOM_UIDS)) {
                    order = stored;
                } else {
                    StartupTrace.record("local_visit_order_reset", "reason", "obsolete or invalid keeper list");
                }
            } catch (NoSuchFileException firstVisit) {
                // The initial tour becomes persistent after the first successful visit.
            }
            if (order == null) {
                order = new ArrayList<>(RANDOM_UIDS);
                Collections.shuffle(order);
            }
        }
        return byUid(order.get(0));
    }

    void visited(Keeper keeper) throws IOException {
        if (keeper.named() || !keeper.equals(next())) return;
        var rotated = new ArrayList<>(order);
        Collections.rotate(rotated, -1);
        order = rotated;
        Files.createDirectories(orderFile.getParent());
        Path staging = Files.createTempFile(orderFile.getParent(), ".visit-", ".tmp");
        try {
            Files.write(staging, rotated, StandardCharsets.UTF_8);
            Files.move(staging, orderFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staging);
        }
    }
}
