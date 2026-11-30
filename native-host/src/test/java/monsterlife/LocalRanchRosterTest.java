package monsterlife;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalRanchRosterTest {
    @TempDir Path profile;

    @Test void randomTourSurvivesRestartAndVisitsEveryUidBeforeRepeating() throws Exception {
        var seen = new HashSet<String>();
        var roster = new LocalRanchRoster(profile);
        var first = roster.next();
        int count = (int) LocalRanchRoster.ALL.stream().filter(k -> !k.named()).count();
        assertTrue(count >= 26);
        for (int i = 0; i < count; i++) {
            var keeper = roster.next();
            assertFalse(keeper.named());
            assertTrue(seen.add(keeper.uid()));
            assertEquals(keeper, roster.next());
            roster.visited(keeper);
            roster = new LocalRanchRoster(profile);
        }
        assertEquals(first, roster.next());
    }

    @Test void namedVisitsDoNotUseUpRandomIdentities() throws Exception {
        var roster = new LocalRanchRoster(profile);
        var next = roster.next();
        assertTrue(LocalRanchRoster.ALL.stream().filter(LocalRanchRoster.Keeper::named).count() >= 5);
        var clover = LocalRanchRoster.byUid("local_clover");
        assertEquals("Clover", clover.name());
        roster.visited(clover);
        assertEquals(next, roster.next());
        assertFalse(Files.exists(profile.resolve("visit-order.txt")));
    }

    @Test void anObsoleteTourIsReplacedAfterTheNextSuccessfulVisit() throws Exception {
        Path file = profile.resolve("visit-order.txt");
        Files.writeString(file, "unrecognized");
        var roster = new LocalRanchRoster(profile);
        var first = roster.next();
        assertFalse(first.named());
        assertEquals("unrecognized", Files.readString(file));
        roster.visited(first);
        assertEquals(roster.next(), new LocalRanchRoster(profile).next());
    }

    @Test void giftsAreDeliveredOnlyToTheSelectedKeeper() throws IOException {
        var fern = LocalRanchRoster.byUid("local_fern");
        var mail = new LocalRanchGift(profile.resolve(fern.name()), fern.uid());
        var receipt = mail.receive("fruit", 3, 2);
        assertEquals(fern.uid(), new com.google.gson.Gson().fromJson(Files.readString(receipt), LocalRanchGift.Receipt.class).recipient());
        assertFalse(Files.exists(profile.resolve("Clover/inbox")));
    }
}
