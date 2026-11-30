package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import java.nio.file.Path;

/** Owns the offline neighbor and its guest references for one play session. */
final class LocalRanchSession {
    private final Emulator<?> emulator;
    private final Module module;
    private final LocalRanchFriend friend = new LocalRanchFriend();
    private final LocalRanchVisit ranch;
    private final LocalRanchRoster roster;
    private final LocalRandomVisit random;
    private final LocalRanchLike likes;

    LocalRanchSession(Emulator<?> emulator, Module module, Path project, Path filesystem) {
        this.emulator = emulator;
        this.module = module;
        roster = new LocalRanchRoster(filesystem.resolve("local-ranches"));
        ranch = new LocalRanchVisit(emulator, module, project, filesystem, friend, roster);
        random = LocalRandomVisit.install(emulator, module);
        likes = new LocalRanchLike(emulator, module, friend);
    }

    void afterFrame(int frame) {
        if (frame >= 120 && frame % 30 == 0) {
            friend.update(emulator, module);
            ranch.update(friend.handyAddress());
        }
        likes.afterFrame();
        random.afterFrame(friend, roster, ranch.ready());
    }

    void finish() {
        friend.close(emulator, module);
        ranch.close();
    }
}
