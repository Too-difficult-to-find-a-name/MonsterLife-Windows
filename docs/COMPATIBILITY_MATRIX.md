# Compatibility Matrix

## Offline ranches and social goals

| Route | Local keepers | Relevant objectives |
| --- | --- | --- |
| Social friend cards | Clover, Fern, Hazel, Jasper, Maple and Wren | Five neighbor likes across two goals. Fern has Jagster and Crocster. |
| Social → Visit Random | Thirty separate ranches in a shuffled tour | Twenty-six random likes across seven goals. The random keeper Alder has Diggster, Whipster, Crabster, Rockster and Vacuumster, plus the other two named species and all four elements. |

Each UID can receive one like. A player who wants task credit needs to perform the action after the corresponding goal starts. Small and large ranches use six NPC templates from the installed OBBs. The host substitutes a subset of monsters using compatible models from those same templates; changes take effect only in a visitor’s loaded scene.

Birch loaded three substituted monster models in its live scene, including a water Diplodoster. In a copied test profile with the original goal 024 listener active, selecting that monster and sending touch input in the care view advanced the water requirement from 0/3 to 1/3. The frame trace is in `logs/native-host/species-lab/birch-water-interact2`.

## Local welcome mail

The original inventory inbox displays a letter from the Windows Port Team. It describes the port, Space for shake and Clover’s offline social actions. The gift uses the original crystal identifier and stock inbox acceptance path. A profile receipt prevents another delivery after claiming. For mounted directories, byte reads and seeks now return guest errors while directory listing remains available.

## Share notifications

The desktop paints success or failure in the viewport. Successful exports report the guest’s Share task count or the absence of an active Share objective. A trophy Share also explains reward timing. Original trophy and level rewards are applied when earned. Readback and exported PNGs contain game pixels.

## Offline sharing

The desktop launcher enables local PNG export for the original player level-up, monster level-up and achievement Share actions. A completed export dispatches the guest event used by `GoalStart_Share`. Social goals 012, 020 and 034 require one, two and three such events respectively. Social login, remote publication and shop promotions use separate paths.

## Historical Clover-only gift and like tests

| Offline action | Verified behavior |
| --- | --- |
| Gift on Clover’s card or inside the ranch | The game selects the item and amount. The local inbox stores one receipt. The guest enforces its daily cooldown across restart. |
| Like from the Clover card visit | The guest awards friendship stones. Clover receives one vote. The random-like requirement does not advance. |
| Like from Visit Random | The same Clover UID can receive its first vote here. Both guest friend objects share the resulting reputation and saved vote. |

## Local ranch playtest

The optional local ranch profile preserves both original NPCs and the original prices. The third named card uses its own UID and loads a 1,816-byte Handy ranch copy in the tested level-five save. Random visits use the original random-visitor mode. Isolated input replays verified visit, like and return, with no missing interfaces in the completed named run. Multiplayer, matchmaking and sharing with other players are outside this local feature.

Current desktop behavior uses original prices for social, story, monster and building objectives. The isolated baseline found zero zero-price rows in all four categories. The optional free-pricing experiment below is historical.

## Previous free-price playtest

The optional FreeSocialGoals switch changes 83 positive costs across 45 social goals after their tables load. Two originally disabled skips retain their sentinel. The in-memory HUD change displays zero-priced skips. A sample of each other goal category returned its original price. The Maven suite passed 80 tests, including an isolated ARM memory test of scope and disabled rows.

## Neighbor visits and goals

| Path | Offline evidence |
| --- | --- |
| Random Keeper visit, like, and Diggster interaction | All three criteria in social goal 005 require the random-ranch context. The offline host has no remote ranch provider. |
| Named NPC visits | The main OBB contains six NPC ranch saves. The patch workbook lists distinct named-NPC and random-visit criteria. Credit for the random goal from a named visit is unverified. |

## Diggster interaction background

Desktop presentation of the creature interaction scene now preserves RGB independently of display alpha. A Windows ANGLE regression verified opaque display, top-level framebuffer selection and restoration of the offscreen binding. 79 tests passed. Raw RGBA remains available for diagnostics.


## Logo, save rotation and loading performance

Player-confirmed resume. Original save rotation traced both renames succeeding before an unsupported unlink on a later rotation. ARM regression covers unlink, missing backup, primary replacement, and read-only mount rejection. Test runner now gives each play process its own compiled classes.


## Autosave and recovery

Save and reload: real player bytes read by a fresh process. A Bionic rename regression verified replacement and preservation on missing source. The blank-profile scripted run save-commit-1 did not trigger an original save action. A complete save/quit/level comparison from the updated interactive build is still due.


## Latest playtest changes

Space maps to the original acceleration-delta JNI entry. Escape maps to Android BACK. Empty catalog completion reached native code three times in the isolated benchmark. Offline banner handling is covered by regression tests. Owner visual and audio acceptance is pending. The earlier measurements below describe the previous build.


Status is based on observed behavior in the current Dynarmic host. A bound
symbol or passing unit test alone does not imply complete Android compatibility.

| Area | Status | Evidence / limits |
|---|---|---|
| ARMv7 library load and initialization | Verified | ELF load, 49,964 relocations, 332 imports, 680 initializers, and JNI_OnLoad. Current gameplay run requires the separately derived `renderer-bounds` profile. |
| ANGLE / GLES | Verified for current scenes | Real original draw calls at 960×540; 49,443 calls in the latest run. Long-session/device feature coverage still needed. |
| Audio | Host output exercised | PCM reached the host adapter in earlier/current native runs; fidelity and full lifecycle need review. |
| OBB and game data | Read path verified | Original OBB mount is read-only; guest external data is writable under `runtime/native-host/fs/game-data`. |
| Twitter/Facebook JNI initialization | Startup compatible | Original native initialization routines execute; live social services and credentials are not simulated. |
| Push services | Offline failure modeled | Async Guest callbacks, retry/backoff and failure statuses are traced; no device token is created. |
| IAB initialization/list path | Partial/offline | `nativeInit` and observed `O=1`, `LIST` path work; offline failure is truthful. No catalog or entitlement is fabricated. Other shapes fail closed. |
| Bundle / Intent | Partial | Observed Bundle operations and default `Intent()` are modeled; more Android methods may be needed. |
| Guest threads and priority | Verified for current startup | Guest thread pump, JNI attachment/local-reference lifecycle and Android priority mapping remain active. |
| Surface sizing | Reference matched | Host EGL pbuffer, game `nativeResize` and capture extent use the observed Android landscape surface 960×540. |
| Desktop window / rendering | Partial, smoke-tested | Resizable Swing window presents live ANGLE framebuffer output with aspect-preserving letterboxing. Interactive run entered `nativeRender`; sampled performance warmed from ~1.4–1.8 FPS to ~5 FPS (short peak ~6.7 FPS). Performance needs profiling. User visual acceptance is pending. |
| Desktop coordinate adapter | Partial | Aspect-preserving viewport fit and letterbox rejection are unit-tested. Frame-scripted 75 ms DOWN/UP events advanced original dialogue, menu, Shop and purchase flow. Live mouse down/move/up is wired to Guest touch; manual usability verification and resize/focus testing are pending. |
| Test diagnostics | Implemented / smoke-tested | Per-run `performance.jsonl` samples FPS, original draws/GLES calls, audio diagnostics and unimplemented-interface count. `compat-trace.jsonl`, exception stack text, stdout/stderr, final summary and unimplemented interface manifest are persisted. Interactive mode skips screenshot generation. |
| Main menu / map interaction | Partial | Opening story reaches island and original tutorial/menu. Free map navigation, creature care and combat are not yet verified. |
| In-game purchase path | Verified for one tutorial item | The original Diggster egg listing and confirm dialog charged 100 in-game coins (700→600) and placed the egg in the nursery. This does not establish IAB or real-money purchase compatibility. |
| Save / restart | Failing / unverified | A no-input host restart returns to opening story. `friendsvalues` is not proof of player state; no native game save write has yet appeared under host private files. |
| Standalone Windows x64 EXE | Not implemented | Current runner is Java/unidbg and relies on local toolchains and private original game files. |
