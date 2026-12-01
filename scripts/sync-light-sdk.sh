#!/usr/bin/env bash
# Merge a released light-sdk tag into this tool repo (merge commit, not squash).
#
# Usage:
#   scripts/sync-light-sdk.sh              # latest GitHub release
#   scripts/sync-light-sdk.sh v0.2.13      # specific tag
#   scripts/sync-light-sdk.sh --check      # print current vs latest; exit 1 if behind
#
# Expects network access to github.com/lightphone/light-sdk.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${REPO_ROOT}"

UPSTREAM_URL="${UPSTREAM_URL:-https://github.com/lightphone/light-sdk.git}"
UPSTREAM_REMOTE="${UPSTREAM_REMOTE:-upstream}"

current_sdk_version() {
  awk -F= '/^[[:space:]]*sdkVersion[[:space:]]*=/ {
    gsub(/[[:space:]]/, "", $2)
    print $2
    exit
  }' gradle.properties
}

normalize_tag() {
  local t="$1"
  t="${t#v}"
  printf 'v%s\n' "${t}"
}

version_from_tag() {
  local t="$1"
  printf '%s\n' "${t#v}"
}

latest_release_tag() {
  python3 - <<'PY'
import json, urllib.request
req = urllib.request.Request(
    "https://api.github.com/repos/lightphone/light-sdk/releases/latest",
    headers={"Accept": "application/vnd.github+json", "User-Agent": "sync-light-sdk"},
)
with urllib.request.urlopen(req, timeout=30) as resp:
    data = json.load(resp)
tag = data.get("tag_name") or ""
if not tag:
    raise SystemExit("latest release has no tag_name")
print(tag)
PY
}

ensure_upstream() {
  if git remote get-url "${UPSTREAM_REMOTE}" >/dev/null 2>&1; then
    git remote set-url "${UPSTREAM_REMOTE}" "${UPSTREAM_URL}"
  else
    git remote add "${UPSTREAM_REMOTE}" "${UPSTREAM_URL}"
  fi
}

MODE="sync"
TAG_ARG=""
for arg in "$@"; do
  case "${arg}" in
    --check) MODE="check" ;;
    -h|--help)
      sed -n '2,12p' "$0"
      exit 0
      ;;
    *)
      if [ -n "${TAG_ARG}" ]; then
        echo "unexpected argument: ${arg}" >&2
        exit 2
      fi
      TAG_ARG="${arg}"
      ;;
  esac
done

CURRENT="$(current_sdk_version)"
if [ -z "${CURRENT}" ]; then
  echo "sdkVersion missing from gradle.properties" >&2
  exit 1
fi

if [ -n "${TAG_ARG}" ]; then
  TARGET_TAG="$(normalize_tag "${TAG_ARG}")"
else
  TARGET_TAG="$(normalize_tag "$(latest_release_tag)")"
fi
TARGET_VERSION="$(version_from_tag "${TARGET_TAG}")"

echo "current sdkVersion=${CURRENT}"
echo "target ${TARGET_TAG} (version ${TARGET_VERSION})"

if [ "${CURRENT}" = "${TARGET_VERSION}" ]; then
  echo "already on ${TARGET_TAG}"
  exit 0
fi

if [ "${MODE}" = "check" ]; then
  echo "behind: need ${TARGET_TAG}"
  exit 1
fi

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "working tree is dirty; commit or stash before syncing" >&2
  exit 1
fi

ensure_upstream
git fetch --tags "${UPSTREAM_REMOTE}"
if ! git rev-parse -q --verify "refs/tags/${TARGET_TAG}" >/dev/null; then
  echo "tag ${TARGET_TAG} not found after fetch" >&2
  exit 1
fi

TARGET_SHA="$(git rev-list -n 1 "${TARGET_TAG}")"
echo "merging ${TARGET_TAG} (${TARGET_SHA:0:7})"

# Prefer an explicit merge commit so history stays recoverable (no squash).
if ! git merge --no-ff -m "Bump light-sdk to ${TARGET_VERSION} (upstream ${TARGET_SHA:0:7})" "${TARGET_TAG}"; then
  echo >&2
  echo "Merge conflicts. Resolve them, keeping tool/ behaviour, then:" >&2
  echo "  git add -A && git commit --no-edit" >&2
  echo "Conflicted paths:" >&2
  git diff --name-only --diff-filter=U >&2 || true
  exit 1
fi

AFTER="$(current_sdk_version)"
if [ "${AFTER}" != "${TARGET_VERSION}" ]; then
  echo "warning: gradle.properties sdkVersion is '${AFTER}', expected '${TARGET_VERSION}'" >&2
  echo "Set sdkVersion=${TARGET_VERSION} to match the released tag, then amend or commit." >&2
  exit 1
fi

echo "synced to ${TARGET_TAG}"
