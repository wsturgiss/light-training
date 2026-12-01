# Cursor Automation prompt (paste into the automation editor)

Read and follow `.cursor/automations/bump-light-sdk/SKILL.md` in each of these repos in the workspace:

- light-dnd
- light-training

Goal: if [lightphone/light-sdk](https://github.com/lightphone/light-sdk) has a newer GitHub release than `sdkVersion` in that repo's `gradle.properties`, merge the release tag with `bash scripts/sync-light-sdk.sh`, fix conflicts per the skill, build the tool, open one PR per repo that needed a bump, then **auto-merge** each PR into `main` with a merge commit (not squash) after CI is green. If a repo is already current, leave it alone. If merge is blocked, leave the PR open and say why.

Do not squash the upstream merge. Do not edit `sdk/`. Do not bump `tool/lighttool.toml` version fields unless asked. Do not submit a Light dashboard build.
