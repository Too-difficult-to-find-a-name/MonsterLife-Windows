package monsterlife;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalRanchSpeciesTest {
    private static LocalRanchSpecies.Model model(String name, char element, int stage) {
        return new LocalRanchSpecies.Model(name, element, stage);
    }
    @Test void substitutesOnlySameElementAndStageAndIsIndependentOfLoadOrder() {
        var earth = model("original", 'E', 2);
        var slots = List.of(new LocalRanchSpecies.Slot(12, earth));
        var pool = new ArrayList<>(List.of(earth, model("different-element", 'W', 2),
            model("different-stage", 'E', 1), model("option-a", 'E', 2), model("option-b", 'E', 2)));
        var first = LocalRanchSpecies.select(7, slots, pool);
        assertEquals(1, first.size());
        assertEquals("original", first.get(0).before());
        assertTrue(Set.of("option-a","option-b").contains(first.get(0).after()));
        Collections.reverse(pool);
        assertEquals(first, LocalRanchSpecies.select(7, slots, pool));
        assertTrue(LocalRanchSpecies.select(7, slots, List.of(earth)).isEmpty());
    }
    @Test void stockAnchorRanchesAndCloverRemainIntact() {
        String stock = "npc02save02";
        assertEquals(stock, LocalRanchSpecies.template(0, stock));
        assertEquals("npc01save03", LocalRanchSpecies.template(1, stock));
        assertEquals("npc02save03", LocalRanchSpecies.template(6, stock));
        for (int index : List.of(0, 1, 6)) {
            var slots = List.of(new LocalRanchSpecies.Slot(12, model("original", 'E', 2)));
            assertTrue(LocalRanchSpecies.select(index, slots, List.of(model("other", 'E', 2))).isEmpty());
        }
        var types = new HashSet<String>();
        for (int index = 1; index < 36; index++) types.add(LocalRanchSpecies.template(index, stock));
        assertEquals(6, types.size());
    }
    @Test void preservesMostInstancesAndDoesNotDuplicateExistingOrNewSpecies() {
        var slots = new ArrayList<LocalRanchSpecies.Slot>();
        var catalog = new ArrayList<LocalRanchSpecies.Model>();
        for (int i = 0; i < 9; i++) {
            var original = model("resident-" + i, 'F', 1);
            slots.add(new LocalRanchSpecies.Slot(32 + 160 * i, original));
            catalog.add(original);
            catalog.add(model("visitor-" + i, 'F', 1));
        }
        var changes = LocalRanchSpecies.select(10, slots, catalog);
        assertEquals(3, changes.size());
        var added = new HashSet<String>();
        var offsets = new HashSet<Integer>();
        for (var change : changes) {
            assertTrue(change.after().startsWith("visitor-"));
            assertTrue(added.add(change.after()));
            assertTrue(offsets.add(change.offset()));
        }
    }
}
