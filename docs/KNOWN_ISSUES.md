# Known Issues

## Offline social population

The social workbook totals 26 random and five neighbor likes when those objectives are played in sequence. The local population provides 30 random recipients and six named recipients. Votes used before an objective starts still consume that keeper’s original one-vote allowance. The audit covers every loaded roster; full campaign completion across all 45 social goals still needs playtesting.

## Welcome mail availability

The opening narration takes input and precedes the first durable player save. The desktop profile offers its welcome letter after the first save, while the home island is ready. A full inbox delays delivery until a slot opens. Restore the entire writable profile when restoring a backup so the delivery receipt and player progress stay together.

## Legendary Keeper display

The level-ten bronze trophy popup in the reported playtest displayed 1,000 gold. The workbook lists 500 for bronze and 1,000 for the next tier. A disposable level-ten replay awarded 500 trophy gold before the popup was shared. An individual screenshot cannot establish the wallet history of the live save.

## Offline sharing scope

The desktop action saves the current game frame as a local PNG. The game counts shares while the relevant objective is active. The quest navigation button opens the original guidance. An ordinary desktop share does not send an item to Clover or publish to a social service.

## Historical single-recipient build

The earlier local ranch profile had one additional keeper, Clover. A player who likes Clover during a named visit has already used their vote for this UID when they next visit through Visit Random. The three-random-like objective may remain pending. Earlier builds could award friendship stones without saving a recipient vote. There is no reliable recipient history to backfill those clicks.

## Local ranch playtest

The optional local profile covers Clover. Other network-dependent navigation can still show the original offline popup, including Next from a visited ranch. Use the bottom-right Home button to return. Diggster interaction credit and long-term behavior of social objectives still need playtesting. Previously skipped objectives and balances stay at their current saved values.

A session already started with the old free-price flag keeps its in-memory prices until exit. The old flag affected every priced row in the social table, including offline objectives within that table.

## Previous free-price playtest

A zero price alone hides the stock skip button. The playtest profile changes the signed display threshold at the verified HUD export site in guest memory. The game still requires a manual button press. Matchmaking and neighbor services remain offline. The profile is specific to the runner's pinned game inputs.

## It's a Keeper's World

Level-four social goal 005 requests a random visit, a like, and a Diggster tap at a random ranch. A lookup by exact goal ID across the patch workbook found only its definition. This does not establish whether the native progression system gates later goals by order. The owner observed the original no-connection dialog on the Social page. Leaving it and resuming island interaction still need end-to-end confirmation.

## Diggster interaction background

The black Diggster background was traced to applying framebuffer alpha to a second desktop composite. The owner-reported island path also reproduced in an isolated save run (bg-island-012651140, 680 of 765 colored samples with alpha zero). Numeric diagnosis and regression are complete. Visual acceptance of the updated scene belongs to the owner.


## Logo, save rotation and loading performance

2026-12-01: Low startup FPS persists. Same save and profiler settings, 960×540 readback: first 75 returned frames took 14.143 s with eager OBB reads and 14.567 s with on-demand reads. Frame 15 took 3.369 s and 3.275 s respectively. Each duration is one observation. Isolated evidence directories save-load-profile and save-load-archive include startup traces and JFR recordings. Native sampling was concentrated in Dynarmic execution. The specific expensive ARM routine remains unidentified.


## Autosave and recovery

Old sessions could leave only tempSaveFile.dat because the backend ignored rename. The existing session has a migration marker and a separately verified backup. Closing a window has not been established as a save trigger. Actions after the last original autosave may be lost.


## New playtest findings

Catalog loading, missing shake and audio starvation were reported from level 2. The previous build also stopped on `Game.showAds(I)V`. The current build addresses all four paths. Isolated execution verified callback delivery and real PCM throughput. Manual confirmation on the original quest and shop screens is pending. A filesystem backup preserves the last old-build files, including tempSaveFile.dat. Restoring tutorial progress is unverified.

## Earlier observations


## Gameplay / state

- Latest verified run reaches the original island tutorial after buying the
  Diggster egg for 100 in-game coins. The visible next prompt says the egg is
  resting in the nursery. Hatching, care, progression, combat and save/reload
  remain unverified.
- The former 1024×768 (4:3) host surface did not match the Android reference
  SurfaceView (960×540). That size mismatch made earlier touch results
  unreliable. Host EGL, native resize, capture and touch mapping now share
  960×540; controlled story/menu/shop actions succeeded at the matched extent.
- The new interactive Swing presentation loop is operational. Its sampler
  warmed from ~1.4–1.8 FPS to ~5 FPS (brief peak ~6.7 FPS) while the Java host
  used about 1.9 GB working set. Determine whether ANGLE readback, rendering,
  or the CPU ARM backend dominates before treating performance as acceptable.
- Mouse down/move/up has been wired into the Guest touch adapter. Manual input,
  resize, focus-loss release and long-duration stability still need owner
  playtesting. Long-press is naturally represented by holding the mouse button;
  multi-touch remains unsupported.
- Save-manager analysis confirms local encoded save operations go through the
  Android save-folder adapter. The latest host session still did not prove a
  game save write, and a no-input process restarts at the opening story. The
  32-byte `friendsvalues` file is not player progress.
- Main menu navigation is now partially exercised through the original menu
  and Shop. Free map navigation and a battle are not verified.

## Host / compatibility

- Only the observed IAB initialization and `O=1`, `LIST` offline path are
  adapted. Other IAB calls fail closed. No purchase entitlement, account state,
  authentication, device credential or server response is invented.
- The legacy `first_game_frame` classifier remains false on reviewed original
  scenes. Keep screenshots and manual review alongside this classifier; do not
  infer success from a nonuniform framebuffer alone.
- Original-profile startup still needs the previously documented renderer
  boundary condition. Current gameplay evidence uses the separately derived
  `renderer-bounds` profile; the source APK/OBB/library remain unchanged.
- Interactive mode does not capture frame screenshots by design. The user
  performs visual review and can report the matching timestamped run directory.
- The first interactive launch failed because `GamePanel` read the outer
  graphics field before constructor assignment. This was fixed by creating the
  panel after assigning `GraphicsHost`; the second launch entered the real
  render loop. The failing run remains logged for diagnosis.

## Repository / release

- The project root has no `.git` repository or remote. The curated local source
  worktree/checkpoint is maintained under ignored `build/` so its Git metadata
  stays outside the exporter's exact-file allowlist. It contains authored
  tools, adapters, tests and reviewed docs only; do not upload or publish.
- Third-party license review, standalone packaging and clean-machine testing
  remain required before a public release candidate.
