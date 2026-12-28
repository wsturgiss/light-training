# light-training
a tool for tracking lifting and cardio workouts built with the light-sdk for the lightOS

## Screenshots

| | | |
|---|---|---|
| ![Training sessions list](./docs/images/home.png) | ![Choosing a workout type](./docs/images/new-session.png) | ![Starting a strength workout, or copying a previous one](./docs/images/strength-start.png) |
| ![A strength session: logged sets, and sets from last time](./docs/images/strength-session.png) | ![Cardio session with duration, distance and pace](./docs/images/cardio-session.png) | ![Duration timer](./docs/images/duration.png) |
| ![Settings: muscle groups, exercises, units](./docs/images/settings.png) | | |

## What it does

- **Strength**: log exercises, sets, reps and weights; start from a copy of a previous workout; mark a workout complete.
- **Cardio**: duration (with a timer), distance and pace for steady-state sessions.
- **Library**: your own muscle groups and exercises; kg/lb and km/mi.
- **Backup**: each session is also saved as a small JSON file that LightOS backups can pick up (see Privacy).

Tool ID `com.wsturgiss.training`.

## Privacy

Everything stays on the phone. The tool's own code makes no network requests and asks for no
permissions. (The built APK still lists INTERNET, CAMERA and a few others, which come in through the
Light SDK's libraries, such as its QR scanner and WorkManager. Training never uses them.)
If you switch Training on under LightOS **Settings > Backups > Sources**, LightOS copies the per-session
JSON files to wherever you configured LightOS backups (for example your own cloud storage or WebDAV server).
That copy is made by LightOS, not by this tool. Details in [`tool/PERSISTENCE.md`](tool/PERSISTENCE.md).

## Roadmap

- Interval training (work/rest scheme, rounds): built, hidden until it's ready to ship
- Weight training: RPE; previous reps/sets/weights of an exercise
- Trends: sets per muscle group or exercise over time; cardio distance/time over time
- Restore from the backup files

## Building and releasing

The tool lives in `tool/`; `sdk/` is vendored from [light-sdk](https://github.com/lightphone/light-sdk) and is never edited here.

```bash
./gradlew -DlightSdk.toolOnly=true :tool:testDebugUnitTest :tool:assembleDebug   # JVM tests, signed debug APK
./gradlew -DlightSdk.toolOnly=true :tool:assembleRelease                         # release APK, LightSDK dev key
```

CI (`.github/workflows/pr-check.yml`) runs `./gradlew check` on every PR to `main` and every push to `main`: debug and release unit tests and lint for every module, and the 500-line check on `tool/` Kotlin files. Run the same command before opening a PR.

Releases are built by Light, via **Submit Build** on the developer dashboard, from a commit SHA. Their builder copies only `tool/lighttool.toml`, `tool/build.gradle.kts` and `tool/src/main/{kotlin,java,res,assets}`, and compiles them against its own copy of the SDK. So:

- `sdkVersion` in `gradle.properties` must be a released light-sdk tag. Sync `sdk/` to that tag with `scripts/sync-light-sdk.sh <tag>` (a merge commit, not a squash).
- `tool/` must build against an unmodified `sdk/`. Anything it needs that the SDK doesn't expose belongs in `tool/`.
- Bump `versionCode` and `versionName` in `tool/lighttool.toml` for every submission.
- Database schema changes use Room auto-migrations. The SDK's `buildDatabase()` can't take hand-written migrations ([light-sdk#227](https://github.com/lightphone/light-sdk/issues/227)), and the schema snapshots live in `tool/src/main/assets/schemas/` so the builder can read them. See the note on `TrainingDatabase`.

`scripts/release.sh` does the release steps:

```bash
scripts/release.sh bump 0.3.2           # opens a PR: versionName 0.3.2, versionCode +1
# merge the PR, then:
scripts/release.sh publish              # dry run: tests, release build, checks the APK, drafts notes
scripts/release.sh publish --notes notes.md --yes   # tags origin/main, publishes the GitHub release
```

`publish` prints the full 40-character commit SHA for **Submit Build**; the dashboard doesn't accept a short SHA. The GitHub release carries a sideloadable APK signed with the LightSDK dev key.

To check a release build locally the way the builder runs it:

```bash
./gradlew -DlightSdk.toolOnly=true -DlightSdk.unsigned=true :tool:assembleRelease
```
