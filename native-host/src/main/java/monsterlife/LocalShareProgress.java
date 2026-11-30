package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.pointer.UnidbgPointer;
import java.util.Set;

/** Reads the pinned game's active Share objective on the emulation thread. */
final class LocalShareProgress {
    private static final Set<String> SHARE_GOALS = Set.of("GOAL_SOCIAL_012", "GOAL_SOCIAL_020", "GOAL_SOCIAL_034");
    private final Emulator<?> emulator;
    private final Module game;

    record Row(String id, int quantity, int target, boolean finished) {}

    LocalShareProgress(Emulator<?> emulator, Module game) {
        this.emulator = emulator;
        this.game = game;
    }

    Row active() {
        var manager = manager();
        int count = call("_ZNK6engine4goal12GoalsManager13GetGoalsCountEv", manager);
        for (int i = 0; i < count; i++) {
            var goal = pointer(call("_ZNK6engine4goal12GoalsManager7GetGoalEi", manager, i));
            if (goal == null) continue;
            String id = goal.getPointer(0x14).getString(0);
            if (SHARE_GOALS.contains(id)) return readRow(id, goal);
        }
        return null;
    }

    String afterShare(Row before) {
        Row after = before == null ? null : active();
        if (before != null && (after == null || !before.id().equals(after.id())))
            after = registered(before.id());
        StartupTrace.record("local_share_task", "goal", before == null ? null : before.id(),
            "before", before == null ? null : before.quantity(), "after", after == null ? null : after.quantity(),
            "target", after == null ? null : after.target(), "finished", after == null ? null : after.finished());
        return status(before, after);
    }

    private Row registered(String id) {
        // A completed goal can leave the active list during event delivery.
        // Resolve it afresh in the pinned game's 45-entry social-definition vector.
        var manager = manager();
        long begin = Integer.toUnsignedLong(manager.getInt(0));
        long end = Integer.toUnsignedLong(manager.getInt(4));
        if (begin == 0 || end < begin || end - begin > 45L * Integer.BYTES ||
                ((begin | end) & 3) != 0) return null;
        for (long slot = begin; slot < end; slot += Integer.BYTES) {
            var goal = UnidbgPointer.pointer(emulator, slot).getPointer(0);
            if (goal != null && id.equals(goal.getPointer(0x14).getString(0))) return readRow(id, goal);
        }
        return null;
    }

    static String status(Row before, Row after) {
        if (before == null) return "No active share task";
        if (after == null || !before.id().equals(after.id()) || after.target() <= 0)
            return "Share task progress unavailable";
        String count = after.quantity() + "/" + after.target();
        return after.finished() ? "Share task complete (" + count + ")" : "Share task " + count;
    }

    private Row readRow(String id, UnidbgPointer goal) {
        // Each of these workbook definitions has one requirement, in slot zero.
        var requirement = pointer(call("_ZN6engine4goal4Goal14GetRequirementEi", goal, 0));
        var vtable = requirement.getPointer(0);
        int quantity = readQuantity(vtable, 0x18, requirement);
        int target = readQuantity(vtable, 0x1c, requirement);
        boolean finished = (call("_ZNK6engine4goal11Requirement10IsFinishedEv", requirement) & 255) != 0;
        return new Row(id, quantity, target, finished);
    }

    private int readQuantity(UnidbgPointer table, int slot, UnidbgPointer requirement) {
        long address = Integer.toUnsignedLong(table.getInt(slot));
        int result = game.callFunction(emulator, address - game.base, requirement).intValue();
        NativeHost.ensureReturned(emulator, "read Share objective quantity");
        return result;
    }

    private UnidbgPointer manager() {
        return pointer(call("_ZN6engine4goal12GoalsManager11GetInstanceEv"));
    }

    private UnidbgPointer pointer(int address) {
        return UnidbgPointer.pointer(emulator, Integer.toUnsignedLong(address));
    }

    private int call(String name, Object... arguments) {
        int result = game.findSymbolByName(name).call(emulator, arguments).intValue();
        NativeHost.ensureReturned(emulator, name);
        return result;
    }
}
