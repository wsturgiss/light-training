# light-training

## Heart rate in the coach webhook (branch `feat/hr-webhook`, 2026-11-22)
`feat/hr-automatch` and `feature/coach-webhook` combined on the light-sdk v0.2.3 sync. Contract in
`tool/WEBHOOK.md`, "Heart rate".
- **Auto-match reads each session's own window** from whoop-poc's `GET /v1/hr` (avg/max over worn
  1-minute means, 5-second peak, seconds per zone, `covered`). Covered with readings: attached;
  covered with none: `NO_DATA` (final); not covered: left for the next run. `/v1/workouts` stays
  for the manual picker. Runs on home show, at the start of every webhook run, and from Settings,
  at most every 5 min; 20 sessions per run, newest first (back-fill).
- **Webhook payload** gains `deliveryType` ("new"/"update"), `previouslySentAt` and `heartRate`
  (status attached/pending/none/declined/unavailable, `final`, `covered`, source, avg, max,
  peak 5 s, zone seconds). A heart-rate change moves the session's version
  (`sessionVersion` = max of `updated_at` and `session_heart_rate.updated_at`), so the session
  goes out again as an update; the session row itself isn't touched.
- **Room 13**: `session_heart_rate` (with `peak_5s_bpm`), auto-migration 12 -> 13. Room 12 is the
  webhook's delivery columns, which the phone already has. versionCode 7.
- [x] Code, JVM tests, `:tool:assembleDebug`
- [ ] On-device: not installed anywhere yet (see ~/Projects/briefs/light-training-hr-webhook-RESULTS.md).

## Heart rate auto-match from whoop-poc (STU-43 option 1, branch `feat/hr-automatch`)
Superseded in part by `feat/hr-webhook` above (auto-match now reads `/v1/hr`; table is Room 13).
Plan:
- **Source:** whoop-poc's API in LAN mode (`GET /v1/workouts`, bearer token; whoop-poc `API.md`).
  Its detected workouts (high-HR periods) have an id like `2026-11-13-0733`, start/end, avg, max
  and seconds per zone.
- **Cardio sessions only.** Strength sessions get no heart rate for now (no reliable end time).
  The stored fields are source- and session-agnostic, so strength can be added later.
- **Session windows** (`SessionWindow`): cardio = `[createdAt - durationSeconds, createdAt]`
  (saved when the timer stops). Rows with `createdAt = 0` (logged before that column existed)
  have no window and are never auto-matched.
- **Matching** (`HeartRateMatcher`, pure): a period fits when it overlaps the window widened by
  5 min each side, and no other session already holds it. Exactly one fit: attach it. More than
  one: ambiguous. None: no match. Until whoop.db is drained past the window's end (`newest_unix`),
  wait (a later sync may extend or add the period).
- **Auto-match** (`HeartRateAutoMatch`): on home-screen show, if a URL and token are set, at most
  every 5 min: fetch the periods from the oldest unmatched cardio session of the last 30 days to now,
  attach every single fit. Any network failure (off home Wi-Fi) is silent; it tries again later.
- **Manual fallback** (`HeartRateScreen`): from a cardio session's "Heart rate" row. Shows the match
  state and the recent periods (overlapping ones first) to pick from, plus "No heart rate for
  this session" (stops auto-match for it). An attached period can be changed or removed.
- **Storage:** table `session_heart_rate` (Room 12, auto-migration), one row per session id,
  source-agnostic: `source` (`whoop-poc`), `source_id`, start/end, avg, max, seconds per zone,
  matched AUTO/MANUAL, or DECLINED. A future Bluetooth source writes the same fields. Attaching
  bumps the session's `updatedAt` and its backup export includes the heart rate. versionCode 6.
- **Read-only over the LAN:** the phone never starts a whoop-poc sync. Plain HTTP on home Wi-Fi
  and the token in app-private DataStore are accepted for now; TLS later.
- **Settings → Heart Rate:** API URL, token (never shown back), test connection.
- [x] Plan
- [x] Matcher, windows, API parsing, auto-match orchestration + JVM tests
- [x] Room table + repository + export
- [x] UI: heart-rate row on the cardio session screen, HeartRateScreen, settings
- [x] Builds; `:tool:testDebugUnitTest` passes
- [ ] On-device: nothing here has run on a phone or emulator yet (see the branch report).

## First-launch crash: `ensureSeeded()` raced itself (branch `fix/seed-race`, 2026-10-11)
- **Bug:** on a fresh install (or after Clear data) the tool crashed on first launch with
  `SQLiteConstraintException: UNIQUE constraint failed: muscle_groups.id`. `ensureSeeded()` is
  check-then-insert ("table empty? insert the defaults"), and screens call it concurrently:
  `HomeScreen.reloadSessions()` runs from both `init` and `onScreenShow`. Both callers counted 0
  rows, both inserted, and the defaults' fixed ids (`tabata`, ...) failed the second insert.
- **Worse than a crash:** it left the defaults half seeded (6–11 muscle groups, no exercises),
  and since seeding only fills *empty* tables, they'd never be completed.
- **How it was found:** running the tool in light-web (the browser build) on Room 3, where the
  old hand-written database had been hiding it.
- [x] Fix: `ensureSeeded()` runs under a `Mutex` (`seedLock`), like `syncExports()` already did
      (`8105fd0`). Compiles; unit tests pass.
- [x] Verified on the LP3: 5 fresh starts from cleared data. Without the fix, 5 of 5 crashed;
      with it, 0 of 5, and the defaults came out complete (12 muscle groups, 8 exercises,
      3 interval presets, no duplicates). Real data afterwards was restored byte-identical.
- [ ] Merge `fix/seed-race` into `main`.
- Phone data backups taken for the test (`adb exec-out run-as com.thelightphone.training tar cf - .`),
  in `~/Projects/light-training-backups/`. To restore one:
  `adb shell am force-stop com.thelightphone.training && adb shell pm clear com.thelightphone.training && adb exec-in run-as com.thelightphone.training tar xf - < <file>.tar`
- Related: light-web's `room3` branch builds from this checkout, so until this is merged keep
  `~/Projects/light-training` on `fix/seed-race`, or Training crashes in the browser again (see
  light-web's `docs/HANDOFF.md`, "Found in tools").

## Suggested vs logged strength sets
- [x] `SetStatus` (LOGGED | SUGGESTED) on `WeightSet` + Room `exercise_sets.status` column;
      `MIGRATION_9_10` (default existing rows to LOGGED); version 10; all `buildDatabase` call
      sites updated.
- [x] `TrainingRepository.copySession`: copied sets always land as SUGGESTED (templates).
- [x] Manual add-set mid-workout creates LOGGED sets; editing a suggested set preserves SUGGESTED
      (no auto-promote); accept/confirm promotes SUGGESTED → LOGGED.
- [x] Session overview UI: **Logged** section (full contrast) then **Suggested** (muted/faded);
      section headers hidden when empty; suggested rows have ACCEPT + TRASH; tap row opens wheel
      editor (no separate edit button).
- [x] UX polish: mute label only (ACCEPT/TRASH full opacity); "Add set" → "Log set" when
      Suggested present; continuous set numbering across Logged+Suggested; empty copy "No sets yet".
- [x] Compiles clean (`./gradlew :tool:compileDebugKotlin`).
- [ ] Manual on-device verification: copy previous workout → sets appear under Suggested (muted)
      with accept+trash; accept moves set into Logged; edit a suggested set (tap row) and confirm
      it stays Suggested; add a set mid-workout → appears under Logged; trash works in both
      sections; empty sections hide their headers; existing (pre-migration) sessions still show
      sets as Logged.

## Copy a previous workout when starting a strength session
- [x] `TrainingRepository.copySession(sourceId, date)`: duplicates a session's exercises (same
      order) and sets (reps *and* weights) into a new session dated today; returns null if the
      source is gone.
- [x] New `StrengthStartScreen` (+ `StrengthStartChoice` result): shown after picking Strength on
      `WorkoutStyleScreen`. Offers "Start empty workout" plus a list of past strength sessions
      (muscle groups, date, exercise/set counts). Sessions with no exercises are filtered out.
      Reports the choice back via `goBack` so it pops before `SessionDetailScreen` goes on.
- [x] `HomeScreen`: STRENGTH now routes through `StrengthStartScreen`;
      `HomeScreenViewModel.createAndInsertCopyOf` falls back to an empty session if the source
      was deleted underneath the picker.
- [x] Compiles clean (`./gradlew :tool:compileDebugKotlin`).
- [ ] Manual on-device verification: pick Strength → start empty still works;
      copy a session and confirm exercises/sets/weights/order match; back out of the new workout
      and land on home (not the picker); copy shows as a separate session dated today, and
      editing it leaves the original untouched; picker with zero logged sessions shows the hint.

## Unify new-workout creation with editing + reordering + delete workout (option B)
- [x] Add `suspend fun deleteSession(id: String)` to `TrainingRepository` (uses existing dao `deleteSetsForSession`/`deleteExercisesForSession`/`deleteSessionById`).
- [x] Add workout-level delete support + confirmation in `SessionDetailViewModel` (plus new modes + mutators).
- [x] Add exercise reordering + per-exercise delete:
  - `moveExerciseUp(index)`, `moveExerciseDown(index)`, `deleteExercise(index)` in the ViewModel.
  - Persist via existing `updateSession` (order from list position).
- [x] Add `ManageExercises` and `ConfirmDeleteWorkout` to `SessionDetailMode`.
- [x] Implement `ManageExercisesContent` (gear destination): list of exercises with per-row UP (↑) DOWN (↓) TRASH (🗑) for reordering/deleting that exercise. Bottom bar has TRASH for whole-workout delete.
- [x] Implement `ConfirmDeleteWorkoutContent`: confirmation screen with DENY/ACCEPT icons on bottom bar.
- [x] Update `SessionOverviewContent` bottom bar to **ADD + SETTINGS** (exactly 2; gear opens manage). Enhance empty state for 0 exercises.
- [x] Unify flows:
  - Changed `HomeScreen.startWorkout()`: create minimal `WorkoutSession` (uuid, name, today's date, empty exercises), `insertSession`, `navigateTo(SessionDetailScreen(id))` directly. No result callback.
  - Removed `onWorkoutFinished` + result path entirely.
  - Deleted `WorkoutInProgressScreen.kt` (whole file) and all duplicated wizard code.
- [x] Graceful empty-session handling (no auto-prune):
  - Updated `SessionRow` to label empties nicely ("Empty workout" on left + date).
  - Enhanced empty state in unified overview (0 exercises: "No exercises added yet" + "Tap the add button...").
  - Empty sessions persist in list until explicit TRASH (in manage).
- [x] Updated navigation / onScreenShow reload paths (home list stays fresh after create/edit/delete).
- [x] Clean up: dead code, any now-unused imports, possible light renaming of "Session*" composables.
- [x] Manual verification (you build in Android Studio): start workout (goes straight to edit view), add/reorder/delete exercises, delete whole workout, empty sessions in home list, persistence across restarts.

# existing / lower priority
- [x] NOTE: filed as an upstream issue against the SDK.  on the workout edit page, it seems like we are wasting space in the bottom toolbar.  I think it might be taller than the toolbar is in other places.  Also, it seems like there is blank space on the right and maybe the left that we could use.  Maybe there is padding there? Can we make the edit page have more space?  It feels a bit cramped
- [x] pace could be calculated if we have duration and distance...maybe users don't need to edit it 
- [ ] notes on exercises?

# on hold
#WAIT TO DO THIS STUFF BELOW
- [ ] Muscle group volume/frequency rollups (e.g. "chest trained 2x this
      week") once enough session data exists.
- [ ] play with picker wheel selected size...it currently snaps up to the selected size.  Try out a smoother transition to the selected size

