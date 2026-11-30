package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.pointer.UnidbgPointer;
import java.util.ArrayList;

/** In-memory playtest override for the social goal table of the pinned ARM build. */
final class SocialGoalPrices {
    static void enableZeroPriceButtons(Emulator<?> emulator, Module game) {
        // NativeGetGoals exports the formatted price and a separate visibility flag.
        // The pinned goal tables use -1 for a disabled skip; every enabled stock price is positive.
        long address = game.findSymbolByName("_ZN4game12flashNatives5goals14NativeGetGoalsERKN7gameswf12FunctionCallE").getAddress() + 0x1064;
        var backend = emulator.getBackend();
        var code = java.nio.ByteBuffer.wrap(backend.mem_read(address, 4)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if (code.getInt(0) != 0xe35b0000) throw new IllegalStateException("Unexpected goal HUD comparison");
        // Compare the signed price against -1 instead of 0 before the HUD tests GT.
        code.putInt(0, 0xe37b0001);
        backend.mem_write(address, code.array());
        StartupTrace.record("playtest_social_hud", "minimum_visible_price", 0);
    }

    static void apply(Emulator<?> emulator, Module game) {
        long managerAddress = Integer.toUnsignedLong(game.findSymbolByName(
            "_ZN6engine4goal12GoalsManager11GetInstanceEv").call(emulator).intValue());
        NativeHost.ensureReturned(emulator, "locate social goals");
        UnidbgPointer manager = UnidbgPointer.pointer(emulator, managerAddress);
        applyToTable(manager);
    }

    static void applyToTable(UnidbgPointer manager) {
        if (manager == null) return;
        // FindGoal searches four vectors. The first holds the social definitions.
        int count = pointerCount(manager, 128);
        if (count == 0) return;
        UnidbgPointer goals = manager.getPointer(0);
        var priced = new ArrayList<UnidbgPointer>();
        for (int index = 0; index < count; index++) {
            UnidbgPointer goal = goals.getPointer(index * 4L);
            if (goal == null || goal.getInt(0x28) != 2) return;
            var id = goal.getPointer(0x14);
            if (id == null || !id.getString(0).startsWith("GOAL_SOCIAL_")) return;
            int requirements = pointerCount(goal, 3);
            var entries = goal.getPointer(0);
            for (int row = 0; row < requirements; row++) {
                UnidbgPointer requirement = entries.getPointer(row * 4L);
                if (requirement == null) return;
                // Both GetHardCurrencySkipCost and the native skip handler read this field.
                if (requirement.getInt(8) > 0) priced.add(requirement);
            }
        }
        for (var requirement : priced) requirement.setInt(8, 0);
        if (!priced.isEmpty()) StartupTrace.record("playtest_social_prices", "goals", count, "prices_changed", priced.size());
    }

    private static int pointerCount(UnidbgPointer vector, int maximum) {
        long begin = Integer.toUnsignedLong(vector.getInt(0));
        long end = Integer.toUnsignedLong(vector.getInt(4));
        long bytes = end - begin;
        if (bytes < 0 || bytes > maximum * 4L || bytes % 4 != 0 || (begin == 0 && bytes != 0))
            throw new IllegalStateException("Invalid goal vector in playtest profile");
        return (int)(bytes / 4);
    }

    private SocialGoalPrices() {}
}
