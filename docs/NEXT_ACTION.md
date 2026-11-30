# Next Action

## Offline ranch playtest

Use the standard desktop shortcut. In Social, scroll the original friend list for additional neighbors. For a neighbor monster objective try Fern. For a random objective use Visit Random. Use Next to move from one random keeper to the next, or use Home to return to your island. The tour resumes on the next launch. The run trace records the selected UID, template, substitutions and original load result. Every QA replay and the all-ranch audit used isolated player data.

## New-player welcome playtest

Start the desktop shortcut and play through the first autosave. On the home island open Inventory > Inbox (or the mail icon), select the letter from Windows Port Team and click Accept. Each private run records `local_welcome_offered` and the receipt state in `compat-trace.jsonl`. The user's backup and exported album are outside the writable game profile.

## Share feedback check

Restart the desktop shortcut to see Share confirmation over the viewport. For subsequent reward reports, correlate the earned level or trophy with the wallet before opening its popup, and inspect `local_share_task` plus `local_share_feedback` for the Share action itself.

## Offline sharing playtest

Use the desktop shortcut. At the next level-up or achievement, click the original Share button. The window status reports the local result. Open `runtime/native-host/shares` for the exported image. For a missed action, correlate the session trace events `local_share_requested`, `local_share_saved` and `local_share_event`. A failed write produces `local_share_failed` and `local_share_not_delivered`.

## Clover gift and like playtest

Restart the existing desktop test shortcut to load the updated adapters. Open Clover’s ranch and check the Gift and Like controls. A new session trace records `local_ranch_gift_received` for a local delivery and `local_ranch_like` for a received vote. `local_ranch_like_loaded` records the vote restored at startup. This replay used the earlier single-keeper build.

## Local ranch playtest

Use Social > Clover > Visit for a named visit. Use Social > Visit Random for a local random ranch visit, then Like or Home. The owner can leave social goals pending. For new reports use the latest interactive trace; named and random reference logs are clover-lab/clover-home and clover-lab/random-home.

## Previous free-price playtest

The existing desktop test shortcut now enables the social pricing profile. For standard prices use the game runner without -FreeSocialGoals. The one-time balance edit is already installed. Continue manual testing from the preserved player progress. The successful button replay is in logs/native-host/offline-qa-20261201-014510/hud-zero; its test progress was confined to a copy.

## Random Keeper playtest

Correlate the reported button and Back behavior with the two offline queries in `20261201-012748-533`. If Back is trapped, replay the same navigation against a copy of the save and verify return input and a subsequent island action. If navigation works, track the unavailable social progression separately. Any alternative local objective needs a gameplay decision.

## Diggster interaction background

For any further interaction-view issue, correlate desktop_touch_down with framebuffer_status and desktop_surface_sample in the same run. Check the owner's visual result on the island-to-Diggster transition. A black_rgb count and a colored_zero_alpha count distinguish genuinely black surface pixels from alpha lost during desktop presentation.


## Logo, save rotation and loading performance

Profile the ARM work within startup render calls 9, 10, 15 and 43. Verify the updated logo path manually, including return to gameplay, and observe a second autosave rotation in the latest interactive session. Preserve the last known-good player save.


## Autosave and recovery

On next manual launch check the restored level and monster. Perform another progress action, inspect guest_rename and the timestamp of monsterkeeper.sav, then exit and compare after restart. Evidence and cases from the previous build follow below.


## Active playtest

Use the desktop shortcut. Release Space in Diggster's interaction view. Open a currency tab and use the back arrow or Escape. Check actual shop navigation, audio and tutorial credit in the current visible session. Correlate user observations with the timestamped run in latest-run.txt. The isolated regression run is bench-catalog-c. Use the pre-playtest backup for any save-path investigation. The prior milestone notes below are historical.

## Previous plan


Resume from the project root.

1. Owner playtests the currently open interactive build. Start it again with
   `Start Monster Life Test.cmd` or the command below; inspect the live game and
   report the timestamped run directory plus any visual/input symptom.
2. Profile why interactive mode currently samples only ~5 FPS after warm-up. Keep live
   diagnostics and avoid frame screenshot generation during manual sessions.
3. Use owner feedback and matching `compat-trace.jsonl` / `performance.jsonl`
   to fix input/render bugs; test resize, focus loss, long holds and closing.
4. Continue the original tutorial from the nursery egg prompt. Verify hatching,
   care, map navigation and one battle using original in-game actions.
5. Trace a real save path and flags, then test quit/restart/reload. Do not treat
   `friendsvalues` or AGMOD seed data as player-save success.
6. Package a standalone x64 candidate and test a clean Windows environment.
   Continue source allowlist and license review; never include APK/OBB/native
   game code/assets or publish without explicit authorization.

Latest build: 71 Maven tests passed. Current interactive run:
`logs/native-host/20261201-005257-381` (open; 960×540, 680 initializers,
entered original render loop; 769 frames, 44,204 draws, ~5 FPS after warm-up,
active PCM, and diagnostics appended live). The immediately preceding smoke run
`logs/native-host/20261201-005134-681` captured and fixed the panel
initialization-order exception. Curated source candidates are kept as clean
local checkpoints under ignored `build/`; no remote is configured.
