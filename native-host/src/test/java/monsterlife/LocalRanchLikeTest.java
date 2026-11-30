package monsterlife;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LocalRanchLikeTest {
    @Test void onlyLiveLocalRecipientsCanReceiveALike() {
        var clover = LocalRanchRoster.byUid("local_clover");
        var other = LocalRanchRoster.ALL.stream().filter(keeper -> !keeper.named()).findFirst().orElseThrow();
        var recipient = new LocalRanchFriend.Recipient(clover, 100, 42);
        var random = new LocalRanchFriend.Recipient(other, 108, 43);
        assertTrue(recipient.matches(42, clover.uid()));
        assertTrue(random.matches(43, other.uid()));
        assertFalse(recipient.matches(0, clover.uid()));
        assertFalse(recipient.matches(42, other.uid()));
        assertFalse(random.matches(42, clover.uid()));
        assertFalse(random.matches(43, clover.uid()));
    }
}
