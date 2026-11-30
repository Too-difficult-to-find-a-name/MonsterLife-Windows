package monsterlife;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LocalRandomVisitTest {
    @Test void matchesOnlyTheExpectedBranchKindAndTarget() {
        assertTrue(LocalRandomVisit.branchesTo(0xeb000002, 0xeb, 0x1000, 0x1010));
        assertTrue(LocalRandomVisit.branchesTo(0xeafffffa, 0xea, 0x1010, 0x1000));
        assertFalse(LocalRandomVisit.branchesTo(0xeafffffa, 0xeb, 0x1010, 0x1000));
        assertFalse(LocalRandomVisit.branchesTo(0xeafffffa, 0xea, 0x1010, 0x1004));
    }
}
