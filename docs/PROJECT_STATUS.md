# Monster Life Windows Port — Project Status

## Windows player

The x64 launcher embeds the compiled host and a checksum manifest. It imports the three locally supplied game packages, extracts the ARM library and prepares a private runtime. The native relocation verifier reads the loaded ELF directly. The external classification report is optional for the packaged player.

On Windows x64 a fresh profile fetched its dependencies and imported the three matching user files. The isolated player returned 340 frames with 11,880 draw calls. A relocated installation with a copied save opened the original desktop game window and returned 520 frames with 23,621 draw calls. The second launch used its local runtime and opened the original save.

## Source distribution

The public source archive provides the desktop host and tools. See the repository README for setup using locally supplied game packages. In the full gameplay replay, all three steps of social goal 005 completed in one visit to Alder and the game unlocked goal 006.

## Offline ranch population

The local profile adds six named neighbors including the original local Clover UID, and thirty separate keepers accessible through Visit Random. Handy and Sally keep their original entries. Each completed random load advances a shuffled tour persisted with the profile. The same keeper always loads the same variant for its template. Gift delivery, vote markers and reputation are keyed by recipient.

In `logs/native-host/ranch-audit/all-a`, all 36 original guest GetSave calls succeeded. For each result the audit read the expanded monster section and compared model IDs with the same original template and the installed workbook. It found 21 species and 85 changed slots across 33 ranches on the tested save. Every changed slot kept its original element. Clover kept its original roster. Fern and Alder each contained all four elements and the seven species mentioned by name in the social task table. The audit checked data from every ranch. Scene and mission checks use separate input replays.

The original random-like goal 013 reached 2/3 after Reed and Vale. A cold process restored 2/3. Liking Juniper finished the goal and the next original social goal appeared. The two traces are `ranch-population-qa/random-c` and `cold-three`. On Alder’s ranch a real tap on Diggster followed by touch input in the close-up gave the Diggster requirement in goal 005 its 1/1 credit (`diggster-b`). The named Clover visit sent a gift to her mailbox while the random-like objective stayed at 0/3. To repeat the private 36-ranch model check, run `python logs/native-host/ranch-audit/run.py <fresh-tag>` followed by `python logs/native-host/ranch-audit/report.py <fresh-tag>`.

The six named cards and thirty random visits also loaded 36 playable original scenes in four independent input replays under `logs/native-host/ranch-population-qa` (`named-six`, `sweep-alder`, `sweep-kai` and `sweep-uma`). The original Next handler switched directly from Alder to Birch. Both loaded 18 monsters. The Home button returned to the player's island. The home save had the same SHA-256 before and after Next, after returning home and in a cold process. The comparison is in `logs/native-host/roster-qa/verify_next.py`.

A second named visit on a cold continuation delivered a gift to Fern. Clover and Fern had distinct gift receipts on the same day (`second-named-gift`). On Birch, the stock guest scene instantiated the three substituted models. Touch interaction with the water Diplodoster advanced goal 024 from 0/3 to 1/3 on a copy with the original listener enabled. All 105 native-host regression tests passed.

## Welcome gift in the original inbox

The desktop launcher enables `-WelcomeLetter`. When home initialization finishes and the profile has its first nonempty save, the host inserts the Windows Port Team letter into the original inbox. The stock Accept action applies the gift of 100 crystals, removes the letter and requests a save. Delivery also requires a free inbox slot. A receipt beside the guest data tracks issuance across restarts. The original APK and OBB supply the inbox screen and stock gift icon.

The fresh-game control started at 30 crystals. The original mail getters read the authored sender and text, and the native Accept action raised a disposable player's balance from 30 to 130. A separate established profile went from 4,239 to 4,339 and reopened with 4,339, an empty inbox and no reissue in `logs/native-host/share-lab/wallet-production-{claim,reopen}`. The fresh-game build defers the offer during the unsaved opening narration.

On a disposable copy of the original level-two checkpoint, a touch at (794,201) on the stock Accept button removed the letter and raised the balance by exactly 100. Repeat touches gave no further change. A separate level-eight physical-claim run reopened with its credited balance and an empty inbox. All 98 native-host tests passed. Restoring old progress requires the whole archived `fs` directory, including friend values and mail receipts.

## Share feedback and trophy rewards

The reported session `20261201-022847-617` contains two accepted achievement clicks, two local PNGs and two original Share events. Read-only replays of the latest primary and backup both returned a level-ten player with social gift goal 016 at 1/3. The local status now appears over the game image and reports the original active Share objective. A disposable active-goal replay in `share-lab/progress-reader-a` showed 1/3, 2/3 and completion at 3/3. The Legendary Keeper replay in `share-lab/keeper-payout` observed the game award 800 gold upon reaching level ten (300 for the level and 500 for bronze). The balance stayed constant on subsequent Share and Continue taps.

## Offline sharing

The desktop test launcher enables `-LocalShare`. Share actions in the original player level-up, monster level-up and achievement dialogs can now export a PNG of the game framebuffer to `runtime/native-host/shares`. Atomic publication must succeed before the host dispatches the same guest requirement event used by the original game. The local album sits outside the player's save directory.

In `logs/native-host/share-lab`, the `dialog-c` control left the original three-share requirement at 0/3. The test harness activated that requirement and opened the stock level-up dialog on a copied save. In `touch-ok` a guest touch at (710,466) created one 960 by 540 PNG and advanced the requirement to 1/3. The same touch with a file obstructing the destination directory in `touch-fail` left the requirement at 0/3. Both touch runs returned 460 frames. To replay a case, use `python logs/native-host/share-lab/run.py <new-tag> success 460 '380:710:466'` or use `failure` for the blocked destination. The desktop build passed all 88 native-host tests.

The `three-handlers` replay invoked the original Share button handler three times and recorded three PNGs plus original requirement values 0, 1, 2 and 3. Reopening the same level-up at the same player level and tapping repeatedly only yielded a single share. A separate offline Monster Farmer achievement button tap reached the adapter with event type 2. Its deliberately declined export issued no requirement event. The monster level-up binding passed the runtime call-site checks but still needs a player click test.

## Offline Clover gifts and votes

In the earlier one-keeper build, both local visit routes used Clover’s recipient ID. Eligible gifts from Clover’s card and named ranch arrived in the local inbox. Repeated clicks produced a single receipt, and a new process retained the original 24-hour cooldown. The three gift replays are under `logs/native-host/clover-lab/clover-gift-{card-a,ranch-b,reload}`.

Two 880-frame input replays on separate copies of the playtest save exercised social goal `GOAL_SOCIAL_013`. In `clover-fixed-random`, three Like taps changed the original task counter from 0/3 to 1/3 and added one friendship stone. In `clover-fixed-named`, two Like taps gave one stone and one received vote while the random objective stayed at 0/3. Both sessions returned with zero missing interfaces. In `clover-like-reopen-random` a fresh process retained the named visit’s vote and reputation of 1 when revisiting the same UID through Visit Random. All 86 native-host tests passed.

The `clover-like-hud2-named` trace recorded the original Flash HUD receiving `hearts` values of 0 on entry and 1 after the vote. The acceptance check covers HUD data, with visual playtesting reserved for the owner.

## Local ranch playtest

The desktop shortcut now includes a local neighbor named Clover. The game registers an independent friend, selects Handy's NPC save for the player's level and parses a private copy. In clover-lab/clover-home the original Social card, Visit and Home touches switched from the home island to Clover and back. In clover-lab/random-home the original random-visit and like requirements both became complete after the corresponding taps. Original prices are in effect. All 83 automated tests passed.

The standard desktop playtest no longer enables free skips. In the isolated clover-lab/baseline run the game returned its own skip prices for all 181 goal definitions. The four categories contained 83, 57, 113 and 91 positive prices respectively. All 2 disabled social objectives remained disabled. This rollback only changes how the next game process starts.

## Previous free-price playtest

The manual test launcher enables free skips for priced social objectives. In the isolated hud-zero run of offline-qa-20261201-014510, a real tap at frame 630 finished the last active row in social goal 006. The original balance was 9,999 crystals both before and after. A separate fresh process read the requested test balances from the independently backed-up save. The manual runner makes ordinary balance changes after that one-time edit.

## Random Keeper quest playtest

The three objectives and their displayed rewards match the patch workbook's social goal `GOAL_SOCIAL_005`. Run `20261201-012748-533` recorded two offline network queries shortly after touch input (220.671 s and 223.215 s). Rendering continued past both queries. The owner screenshot shows the original Social screen with an offline dialog and an OK button over Visit Random. The trace has two pairs of touches in the Visit Random and OK regions. Return to the island after OK is still unverified.

## Diggster interaction background

The owner reported a black background after tapping Diggster on the island. In interactive run 20261201-012748-533, a tap at guest (348,358) preceded a complete GLES framebuffer (0x8CD5). At 22,595 ms, 672 of 765 central samples had nonblack RGB with alpha zero. The old Swing panel blended them over black. Desktop output now presents opaque RGB from the default surface and restores the game's framebuffer binding.


## Logo, save rotation and loading performance

Owner confirmed that progress survives restart and the map runs around 30 FPS. The Gameloft logo triggered a missing social-activity query. Subsequent runs isolated a runtime class load race and the unlink syscall used to rotate backupSaveFile.dat. Those paths are now adapted. See the dated load comparison in KNOWN_ISSUES.


## Autosave and recovery

The original game wrote tempSaveFile.dat during the owner's playtest. The previous ARM rename handler returned success without performing the move. The Windows adapter now atomically replaces regular files on the writable mounts. A fresh process read all 1,784 bytes of the owner's snapshot from monsterkeeper.sav and ran 1,340 frames after handling the offline returning-player welcome page (save-resume-2). The live session was left running. A one-time launcher migration is armed for that old session. The save-field contents and on-screen level were not checked.


## December 1 playtest update

The owner reached level 2, touched and petted Diggster, and reported a stalled currency shop, choppy audio and a missing shake control. Space now sends six accelerometer deltas to the original game over six render updates. Escape sends Android BACK. The desktop shortcut launches the updated test build.

The old interactive run ended after 4,054 frames on an unsupported banner request. Offline banner requests and dismissals are handled. The offline catalog worker now notifies the native consumer of an empty catalog and answers its item-count query. The isolated run `bench-catalog-c` recorded three returned completions, six shake samples, 948 returned frames and 34,271 draws. Owner confirmation of shake quest credit and leaving the currency shop is pending.

Across samples after frame 250 the old manual session averaged 5.8 FPS and 28 kB/s of PCM. The isolated presentation benchmark averaged 30.4 FPS and 192 kB/s of PCM. It included real framebuffer readback. Scene and window presentation differ. The latest interactive build uses these changes and all 74 tests pass. Local backup `private-backup/pre-playtest-20261201-010709` contains the prior writable filesystem. Restore of a complete player save remains unverified.

### Earlier measurements


Last updated: 2026-12-01 (Australia/Sydney).

## Current milestone

The original game now runs under Dynarmic and ANGLE at the Android reference
SurfaceView extent of **960×540**. Frame-indexed touch events can advance the
original opening story, open the original menu and Shop, and purchase the
Diggster egg using the game's own 100-coin confirmation flow. The latest run
shows the egg resting in the nursery and the next original tutorial prompt.

The Java/ANGLE development runner now has a visible resizable desktop window
with live mouse-to-touch input. It is a repeatable manual test build, not a
standalone Windows release. The current interactive smoke run is open for user
playtesting. Hatching, care, combat, stable save/reload, and clean-machine
packaging still need work.

## Latest runtime evidence

- Latest completed run: `logs/native-host/20261201-005134-681` (caught and
  fixed a desktop panel initialization-order NullPointerException before the
  game loop; its diagnostics are retained).
- Current interactive run: `logs/native-host/20261201-005257-381` (running;
  final summary is written when its window closes).
- Stage: `game`; profile: `renderer-bounds` (separately derived library).
- The interactive run loaded the original library, returned all 680
  initializers, and entered `nativeRender()`. Later live samples reached 769
  returned frames and 44,204 original draw calls. This is runtime evidence,
  not a visual acceptance result.
- The sampler began around 1.4–1.8 FPS and later stabilized near 5 FPS, with a
  short 6.7 FPS sample. PCM output remained active and the unimplemented
  interface count stayed at zero. Performance still needs profiling.
- A controlled event sequence advanced the opening story, opened the menu and
  Shop, opened the Diggster egg confirmation, then confirmed its 100-coin
  purchase. The displayed balance changed from 700 to 600 and the original egg
  appeared in the nursery. No real-money purchase, entitlement, account,
  credential, or server response was fabricated.
- Full Maven suite: 71 tests passed (0 failures/errors) on the latest build.
- The Android 7.1 reference display reports a 960×540 landscape game surface.
  The host, `nativeResize`, capture framebuffer and touch adapter now use this
  same extent. Desktop coordinate mapping preserves aspect ratio and rejects
  clicks in letterboxed margins. This resolved the prior 4:3 input mismatch for
  the tested story/menu/shop actions.
- The original library hash remained unchanged in the latest run. APK, OBB and
  original library inputs remain read-only.

## Implemented in this development phase

- Added a 960×540 reference surface profile to startup, ANGLE and frame capture.
- `GameInput.map` now fits the game viewport without stretching and maps host
  client coordinates through centered letterboxing; 75 ms Guest-safe-point
  DOWN/UP delivery remains covered by tests.
- The original tutorial was exercised through dialogue, menu navigation, the
  Diggster product listing, purchase confirmation and nursery placement using
  real original-game events and in-game currency.
- Ghidra Headless tracing of `Gamepad::RaiseTouchEvent`, `TouchPad` conversion,
  event queueing and input updates is stored only under ignored `runtime/`.
  APK-side `GameGLSurfaceView.onTouchEvent` was also inspected with the pinned
  local JADX tool. No proprietary code or game data is exported.
- A prior no-input run restarted at the opening story; host save/reload is
  still unverified and the host `private-files` directory has not shown a game
  save write.

## Manual Windows test build

- Start with `Start Monster Life Test.cmd` or run
  `scripts/run-native-host.ps1 -Stage game -LibraryProfile renderer-bounds -Interactive`.
- The live window shows sampled FPS, original draw count, audio status, and
  unimplemented-interface count. Mouse press, drag, and release are forwarded
  through the existing 960×540 touch adapter; letterbox clicks are rejected.
- Each invocation creates a timestamped directory under
  `logs/native-host/` and updates `latest-run.txt`. It continuously writes
  `performance.jsonl` and `compat-trace.jsonl`; `summary.json`,
  `unimplemented-interfaces.json`, `stdout.log`, `stderr.log`, and
  `process-result.json` are finalized when the window closes.
- Interactive mode intentionally does not save frame screenshots. The owner
  performs visual and interaction acceptance and can share the run directory
  with any reported issue.

## Current blockers

1. Continue the tutorial from the visible nursery egg prompt; verify hatching,
   care, free map controls and one core activity.
2. Trigger a genuine game save and verify restart/reload without treating
   `friendsvalues` as player state.
3. Profile the interactive loop's ~5 FPS after warm-up; test mouse input, resize,
   focus loss and window-close lifecycle with user playtesting.
4. Produce and test a standalone Windows x64 package on a clean environment.
5. Review third-party licenses and the curated source allowlist before any
   binary release. These items describe the earlier tutorial-stage build.

See [COMPATIBILITY_MATRIX.md](COMPATIBILITY_MATRIX.md),
[KNOWN_ISSUES.md](KNOWN_ISSUES.md), and [NEXT_ACTION.md](NEXT_ACTION.md).
