package monsterlife;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SocialGoalPricesTest {
    @Test void onlyChangesPositivePricesInValidatedSocialGoals() throws Exception {
        var root = ElfRuntimeTest.root();
        try (var emulator = new StrictAndroidEmulator("social.price.fixture",
                root.resolve("build/social-price-fs").toFile(), List.of(new StrictDynarmicFactory()))) {
            var block = emulator.getMemory().malloc(512, true);
            try {
                var manager = block.getPointer();
                var vector = manager.share(64);
                var goal = manager.share(96);
                var rows = manager.share(160);
                var name = manager.share(208);
                var paid = manager.share(256);
                var disabled = manager.share(288);
                manager.setPointer(0, vector);
                manager.setPointer(4, vector.share(4));
                vector.setPointer(0, goal);
                goal.setPointer(0, rows);
                goal.setPointer(4, rows.share(8));
                goal.setPointer(0x14, name);
                rows.setPointer(0, paid);
                rows.setPointer(4, disabled);
                name.setString(0, "GOAL_SOCIAL_FIXTURE");
                paid.setInt(8, 5);
                disabled.setInt(8, -1);
                goal.setInt(0x28, 3);
                SocialGoalPrices.applyToTable(manager);
                assertEquals(5, paid.getInt(8));
                goal.setInt(0x28, 2);
                name.setString(0, "GOAL_STORY_FIXTURE");
                SocialGoalPrices.applyToTable(manager);
                assertEquals(5, paid.getInt(8));
                name.setString(0, "GOAL_SOCIAL_FIXTURE");
                SocialGoalPrices.applyToTable(manager);
                SocialGoalPrices.applyToTable(manager);
                assertEquals(0, paid.getInt(8));
                assertEquals(-1, disabled.getInt(8));
            } finally {
                block.free();
            }
        }
    }
}
