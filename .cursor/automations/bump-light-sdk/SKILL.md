---
name: bump-light-sdk
description: >-
  Weekly check: if lightphone/light-sdk has a newer GitHub release than this
  repo's sdkVersion, merge that tag, open a PR, and auto-merge it. Use for the
  bump-light-sdk Cursor Automation.
---

# Bump light-sdk

Vendored `sdk/` (and `plugin/`, `builder/`, `lint-rules/`, `examples/`) comes from
[lightphone/light-sdk](https://github.com/lightphone/light-sdk). Do not hand-edit
those trees. Sync with a **merge commit**, never a squash.

## When this automation runs

Weekly cron. Work in **both** workspace repos that have this skill:

- `light-dnd`
- `light-training`

Process each repo independently. Open (and merge) a separate PR per repo when that
repo is behind.

## Per-repo steps

1. `cd` into the repo root. Confirm `gradle.properties` has `sdkVersion`.
2. Run `bash scripts/sync-light-sdk.sh --check`.
   - Exit 0 → already current. Skip this repo (no branch, no PR, no empty commit).
   - Exit 1 → behind; continue.
3. Create a branch from the default branch, e.g. `chore/bump-light-sdk-<version>`.
4. Run `bash scripts/sync-light-sdk.sh` (no args → latest release).
5. If the merge conflicts:
   - Prefer upstream for vendored paths (`sdk/`, `plugin/`, `builder/`, `lint-rules/`, `examples/`, root Gradle/CircleCI that belong to the SDK).
   - Prefer this repo for `tool/`, top-level `README.md` / `AGENTS.md` / `CLAUDE.md` when they are tool-specific, and `.cursor/` (except do not drop this automation skill).
   - After resolving: `git add -A && git commit --no-edit` (keep the merge).
6. Ensure `sdkVersion` in `gradle.properties` equals the release version (no leading `v`).
7. Build:
   - Prefer `JAVA_HOME` pointing at JDK 21 when available (JDK 26 breaks Android jlink).
   - `./gradlew -DlightSdk.toolOnly=true :tool:testDebugUnitTest :tool:assembleDebug`
   - Fix only build breaks caused by the SDK bump inside `tool/` (never patch `sdk/`).
8. Push and open a PR to `main`.
   - Title: `Bump light-sdk to <version>`
   - Body: note the upstream tag + short SHA, summarize conflict resolutions, list what was verified.
9. Auto-merge that PR into `main`.
   - Wait for required checks / CI to go green when the repo has them.
   - Merge with a **merge commit** (`gh pr merge --merge`), not squash or rebase — the upstream sync must stay a real merge in history.
   - If merge is blocked (permissions, failing checks, review rules), leave the PR open and report why; do not force-merge.

## Do not

- Squash the upstream merge, or squash-merge the bump PR into `main`.
- Edit files under `sdk/` to paper over API gaps — change `tool/` or stop and report.
- Bump `tool/lighttool.toml` `versionCode` / `versionName` unless the human asked; that is a release submission concern, not an SDK sync.
- Open a PR when the repo is already on the latest release.
- Touch secrets, deploy, or submit a Light dashboard build.
