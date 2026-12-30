#!/usr/bin/env bash
# Release the Training tool: bump the version, then tag and publish what was merged.
#
# Usage:
#   scripts/release.sh bump <x.y.z>                  # PR that sets versionName and versionCode+1
#   scripts/release.sh publish [--notes <file>]      # dry run: build and check origin/main
#   scripts/release.sh publish [--notes <file>] --yes  # also tag, push the tag, create the GitHub release
#
# Light builds the release itself (developer dashboard, Submit Build, from a full commit SHA);
# `publish` prints that SHA. The GitHub release holds a sideloadable APK signed with the
# light-sdk dev key. Neither command touches the current checkout: both work in a temporary
# worktree of origin/main. RELEASE_REF=<commit> publishes another commit (for testing a dry run).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

ANDROID_HOME=${ANDROID_HOME:-/home/will/Projects/Android}
export ANDROID_HOME
TOML=tool/lighttool.toml

die() { echo "release: $*" >&2; exit 1; }

# The temporary worktree in use, removed on exit.
WT=
trap '[ -z "$WT" ] || git worktree remove --force "$WT"' EXIT

# owner/name of the origin remote. gh defaults to the upstream light-sdk repo here, so every gh
# call names the repo.
GH_REPO=$(git remote get-url origin | sed -E 's#^(git@github\.com:|https://github\.com/)##; s#\.git$##')

# Value of a key in lighttool.toml at commit $1.
toml_at() { git show "$1:$TOML" | sed -n "s/^$2 *= *\"\{0,1\}\([^\"]*\)\"\{0,1\}.*/\1/p" | head -1; }

# A temporary worktree of commit $1 with the untracked build inputs copied in; prints its path.
build_worktree() {
  local dir; dir=$(mktemp -d "${TMPDIR:-/tmp}/light-training-release.XXXXXX")
  git worktree add -q --detach "$dir" "$1"
  cp local.properties "$dir/"
  mkdir -p "$dir/sdk/keys" && cp sdk/keys/lightsdk-dev.jks "$dir/sdk/keys/"
  echo "$dir"
}

cmd_bump() {
  local v=${1:-} base code dir branch
  [[ $v =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] || die "version must be x.y.z, got '$v'"
  git fetch -q origin
  base=$(git rev-parse origin/main)
  [ "$(toml_at "$base" versionName)" != "$v" ] || die "origin/main is already $v"
  git rev-parse -q --verify "refs/tags/$v" >/dev/null && die "tag $v already exists"
  code=$(( $(toml_at "$base" versionCode) + 1 ))
  branch=release/$v
  dir=$(mktemp -d "${TMPDIR:-/tmp}/light-training-bump.XXXXXX")
  git worktree add -q -b "$branch" "$dir" "$base"
  WT=$dir
  sed -i -E "s/^versionCode *= *[0-9]+/versionCode = $code/; s/^versionName *= *\"[^\"]*\"/versionName = \"$v\"/" "$dir/$TOML"
  git -C "$dir" diff --stat
  git -C "$dir" commit -q -am "Version $v ($code)"
  git -C "$dir" push -q -u origin "$branch"
  local changes; changes=$(git log --first-parent --format='- %s' "$(git describe --tags --abbrev=0 --match '[0-9]*' "$base")..$base")
  gh pr create --repo "$GH_REPO" --base main --head "$branch" --title "Version $v ($code)" \
    --body "Sets \`versionName\` to $v and \`versionCode\` to $code in \`$TOML\`. Nothing else changes.

Merged since the last release:
$changes"
}

cmd_publish() {
  local notes= yes=0
  while [ $# -gt 0 ]; do
    case $1 in
      --notes) notes=$(realpath "${2:?--notes needs a file}"); [ -f "$notes" ] || die "no file $2"; shift 2 ;;
      --yes) yes=1; shift ;;
      *) die "publish [--notes <file>] [--yes]" ;;
    esac
  done
  git fetch -q origin --tags
  local sha v code id prev
  sha=$(git rev-parse "${RELEASE_REF:-origin/main}")
  v=$(toml_at "$sha" versionName); code=$(toml_at "$sha" versionCode); id=$(toml_at "$sha" id)
  prev=$(git describe --tags --abbrev=0 --match '[0-9]*' "$sha" 2>/dev/null || true)
  git rev-parse -q --verify "refs/tags/$v" >/dev/null && die "tag $v already exists; bump the version first (scripts/release.sh bump <x.y.z>)"
  if [ -n "$prev" ]; then
    [ "$code" -gt "$(toml_at "$prev" versionCode)" ] || die "versionCode $code is not above $prev's $(toml_at "$prev" versionCode)"
  fi
  [ "$(toml_at "$sha" serverPackage)" = com.lightos ] || die "serverPackage is not com.lightos"
  [ "$(toml_at "$sha" orientation)" = portrait ] || die "orientation is not portrait"
  echo "== $id $v ($code) at $sha (previous release: ${prev:-none})"

  local dir; dir=$(build_worktree "$sha")
  WT=$dir
  echo "== tests and release build"
  (cd "$dir" && ./gradlew -q -DlightSdk.toolOnly=true :tool:testDebugUnitTest :tool:assembleRelease) ||
    die "build or tests failed"

  local apk=$dir/tool/build/outputs/apk/release/tool-release.apk bt badging signer
  bt=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
  badging=$("$bt/aapt2" dump badging "$apk")
  grep -q "^package: name='$id' versionCode='$code' versionName='$v'" <<<"$badging" ||
    die "APK says: $(grep '^package:' <<<"$badging")"
  grep -q "android.hardware.screen.portrait" <<<"$badging" || die "APK is not locked to portrait"
  signer=$("$bt/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate DN: //p')
  local tests; tests=$(cat "$dir"/tool/build/test-results/testDebugUnitTest/*.xml |
    grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' |
    awk -F'"' '{t+=$2; f+=$6+$8} END {print t " tests, " f " failures"}')
  echo "APK: $id $v ($code), portrait, signed by $signer; $tests"

  local out; out=$(mktemp -d "${TMPDIR:-/tmp}/light-training-$v.XXXXXX")
  cp "$apk" "$out/light-training-$v.apk"
  (cd "$out" && sha256sum "light-training-$v.apk" >"light-training-$v.apk.sha256")
  if [ -z "$notes" ]; then
    notes=$out/notes.md
    {
      echo "Training $v, built on light-sdk $(git show "$sha:gradle.properties" | sed -n 's/^sdkVersion=//p')."
      echo
      git log --first-parent --format='- %s' "${prev:+$prev..}$sha" | { grep -v "^- Version $v " || true; } | sed -E 's/ \(#[0-9]+\)$//'
      echo
      echo "The APK is signed with the light-sdk dev key, for sideloading. Its SHA-256 is in \`light-training-$v.apk.sha256\`."
    } >"$notes"
  fi
  echo "== release notes ($notes)"; cat "$notes"

  if [ "$yes" != 1 ]; then
    echo
    echo "Dry run: nothing tagged or published. APK and notes are in $out"
    echo "Run again with --yes to tag $v at $sha and publish the release on $GH_REPO."
    return
  fi
  git tag "$v" "$sha"
  git push -q origin "refs/tags/$v"
  gh release create "$v" --repo "$GH_REPO" --verify-tag --title "Training $v" --notes-file "$notes" \
    "$out/light-training-$v.apk" "$out/light-training-$v.apk.sha256"
  echo
  echo "Submit Build on the Light developer dashboard with the full SHA:"
  echo "  $sha"
}

case ${1:-} in
  bump) shift; cmd_bump "$@" ;;
  publish) shift; cmd_publish "$@" ;;
  *) awk 'NR>1 && !/^#/ {exit} NR>1 {sub(/^# ?/, ""); print}' "$0"; exit 1 ;;
esac
