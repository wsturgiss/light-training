# Persistence, migrations, and backup

Why this tool stores data the way it does. Written 2026-10-08, while adding backup support; migrations section updated 2026-12-04 for 0.3.0.

Short version: logged sessions live in Room **and** as one JSON file per session on disk. The
files exist because that is the only shape LightOS's backup system can work with, and because
Light's sandbox makes Room migrations unusually risky to get wrong.

## Sessions are exported as files, not backed up as a database

LightOS's backup system ([light-backup](https://github.com/lightphone/light-backup)) runs
inside the OS, not in a tool. It is not a sync engine — one-way, append-only, no delete
propagation, no conflict resolution, no restore. The flow is a WorkManager job that asks
*"which of this tool's files changed between these two instants?"* and uploads whatever comes
back into a per-window folder in the user's cloud storage, alongside a `checksums.sha256`
manifest.

The tool does not answer that question in code. LightOS answers it itself
(`LightSdkToolsBackupDataSource` in light-sdk's `sdk/server`, from light-sdk#285/#291): it reads the tool's Tool Manager
manifest, takes every leaf marked `canBeBackedUp`, and lists those folders through the tool's
`LightFileProvider`, sorted by each file's modification time and skipping hidden files. So all
a tool controls is which folders it declares and the files and timestamps inside them.
Everything the tool needs for that (`getToolManagerManifest()`, `ClientLeafNode.canBeBackedUp`,
`LightFileProvider.SHARED_DIR`) is already in SDK 0.2.0 and Tool Manager 0.0.13.

Third-party tools are skipped until the user switches them on under **Settings > Backups >
Sources**. Once they are, each run lands in the cloud as
`backup/com.wsturgiss.training.lightfileprovider::sessions/<window end, UTC>/`, one folder
per day that has changes, next to a `_meta/` folder that marks windows complete.

A Room database is the worst possible answer to that question. `training.db` changes whenever
anything changes, so it would answer "all of it" to every window and re-upload the entire
history forever. It would also land in the user's Drive as an opaque blob, which contradicts
Light's stated goal that a backup be readable on arrival without the app that wrote it.

So `SessionExportStore` mirrors every session write to `filesDir/shared/sessions/` (Tool
Manager's shared directory) as a small standalone JSON file, and `ToolEntryPoint` declares that
folder as a backed-up leaf. The tool's `lighttool.toml` carries the `tool-manager-provider`
capability that makes the provider exist at all. Three properties make the window query work,
and all three are deliberate:

- **A file's modification time is set to its session's `updatedAt`**, not to the moment it was
  written. Re-exporting an unchanged session is therefore invisible to the backup: the file
  stays in the window it already belongs to and is not uploaded twice.
- **Filenames are stable and unique per session.** Everything in one window is uploaded into a
  single remote folder, so two sessions must never collide. The full session id is in the name
  for that reason — an abbreviated one collides roughly never, and "roughly never" silently
  loses a workout when it happens.
- **Parts of the filename are separated by `__`, not `-`.** Session ids are UUIDs and dates are
  hyphenated, so a single hyphen leaves no way to recover the id from the name — and reading the
  id back out is how `removeAllExcept` decides what to keep. With `-` it kept nothing: the
  startup reconciliation pass deleted every export it had just written, on every launch.

Exercise names are resolved and embedded at export time rather than referenced by id, so a file
stands on its own in cloud storage. A consequence: renaming an exercise does **not** rewrite
past exports, so cloud copies keep the name as logged while the UI resolves names live. That is
arguably correct for an archive, but it is a choice, not an accident.

Deleting a session deletes its local export and nothing in the cloud. The remote copy is an
archive, not a mirror.

The weekly plan (rotation and sessions-per-week target) is stored in DataStore and mirrored to the
same `filesDir/shared/sessions/` directory as `training-plan.json`, with the plan's `updatedAt` as
its modification time. Its filename has no `__`, so `removeAllExcept` never treats it as a session
export. Plan progress (next slot and weekly session counts) is never stored; `PlanProgress` derives
it from logged sessions on every load.

Files are written to `filesDir/export-scratch/` and moved into place. The OS lists the shared
folder whenever it likes and doesn't filter by name, so a half-written scratch file inside it
could be backed up as-is.

Exports used to live in `filesDir/backup/sessions/`, before the backup API existed upstream.
`SessionExportStore.inSharedFiles` deletes that folder. Nothing is lost: exports are derived
from the database, and `syncExports()` rewrites missing ones with their original timestamps on
the next launch.

## `updated_at` exists for backup windowing, not for display

`created_at` is creation time, not modification time: correcting a session logged last March
would never change which backup window it falls in, so the fix would never be backed up.
`updated_at` is stamped on every write (including "Complete workout").

`syncExports()` reconciles files against the database on launch. It self-heals after a write
that failed partway, which is why it runs every launch rather than once behind a "migrated" flag.
Sessions already up to date are skipped, so the cost is a directory listing and a timestamp
comparison per session.

## Migrations

From 0.3.0 the tool ID is `com.wsturgiss.training`, a fresh install, so `TrainingDatabase`
restarted at version 1. (The `com.thelightphone.training` builds reached Room 13; that history is
on `feat/hr-webhook`.)

- **1 -> 2** (`AutoMigration(from = 1, to = 2)`, STU-176): `last_sent_at` and `sent_updated_at` on
  `workout_sessions` and `cardio_sessions` (the webhook's delivery state, see `tool/WEBHOOK.md`),
  and the `session_heart_rate` table (one stored heart rate per cardio session, see
  `tool/HEART_RATE.md`). Additive only: the new columns are nullable with no default, so existing
  sessions read as "never sent", and nothing else changes. Session export files are unchanged.

Two limits shape every future schema change:

- **Only Room auto-migrations.** The SDK's `buildDatabase()` takes no `Migration` objects
  ([light-sdk#227](https://github.com/lightphone/light-sdk/issues/227)), and tool code can't
  reach the `Context` that `Room.databaseBuilder` needs. Declare
  `AutoMigration(from = 1, to = 2, spec = ...)` on `TrainingDatabase`; arbitrary SQL can run in
  the spec's `onPostMigrate()`.
- **Migrations can't be tested on the JVM here.** Unit tests run against `android.jar` stubs, and
  instrumented tests, Robolectric and the bundled-SQLite `MigrationTestHelper` all need
  dependencies the plugin's allowlist rejects.

`exportSchema = true` writes a JSON snapshot of each version to
`tool/src/main/assets/schemas/` (under `assets` because Light's builder only copies
`src/main/{kotlin,java,res,assets}`, and auto-migrations read the snapshots at compile time).
Commit the new snapshot with every version bump; its diff shows exactly what the migration must
produce.

## Testing

`SessionExportStore` is deliberately plain `java.io.File` work with no Android or Room surface,
so the component that decides what LightOS uploads is testable on the JVM with nothing but
`kotlin.test` — which is all Light's examples use, and all the allowlist permits. Most of
`SessionExportStoreTest` is about timestamps, because the backup runner never asks "what
changed?" but "what changed between these two instants?", and the whole answer comes from the
modification times this class sets.

Run with `./gradlew :tool:assembleDebug :tool:testDebugUnitTest`.

Gradle itself must launch on a JDK that AGP 8.12.3 supports; JDK 26 fails in
`JdkImageTransform`. On this machine that means prefixing with
`JAVA_HOME=~/.local/share/mise/installs/java/temurin-17`, or setting `org.gradle.java.home`
in `~/.gradle/gradle.properties`.

## Open questions

- Should renaming an exercise or muscle group cascade a re-export of past sessions? Currently no.
- There is no restore path. light-backup has none either, but the exports are half of one: the
  JSON files survive a destructive Room wipe untouched, and `syncExports()` currently only
  pushes database → files. Adding the inverse would make a wipe recoverable and would also be
  the groundwork for restore. It would additionally require exporting the exercise library,
  muscle groups, and interval presets, which currently exist only in Room.
