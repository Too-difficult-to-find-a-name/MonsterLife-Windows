package monsterlife;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LocalShareProgressTest {
    private final LocalShareProgress.Row before = new LocalShareProgress.Row("GOAL_SOCIAL_034", 2, 3, false);

    @Test void reportsOnlyGuestConfirmedCompletion() {
        assertEquals("Share task 2/3", LocalShareProgress.status(before, before));
        assertEquals("Share task 3/3", LocalShareProgress.status(before, new LocalShareProgress.Row(before.id(), 3, 3, false)));
        assertEquals("Share task complete (3/3)", LocalShareProgress.status(before, new LocalShareProgress.Row(before.id(), 3, 3, true)));
    }

    @Test void aMissingOrReplacedGoalDoesNotImplyCompletion() {
        assertEquals("No active share task", LocalShareProgress.status(null, null));
        assertEquals("Share task progress unavailable", LocalShareProgress.status(before, null));
        assertEquals("Share task progress unavailable", LocalShareProgress.status(before, new LocalShareProgress.Row("GOAL_SOCIAL_012", 1, 1, true)));
    }
}
