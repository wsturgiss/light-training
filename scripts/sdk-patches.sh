#!/usr/bin/env bash
#
# Manage the patches in light-sdk-patch/ against the vendored Light SDK (sdk/ and plugin/).
#
#   scripts/sdk-patches.sh apply          apply every patch; sdk/ and plugin/ must be pristine
#   scripts/sdk-patches.sh revert         take every patch back out; stops if a patched file was edited
#   scripts/sdk-patches.sh check          say whether sdk/ and plugin/ are pristine or patched;
#                                         exits 1 if they are neither
#   scripts/sdk-patches.sh regen <name>   rewrite one patch from all current changes in sdk/ and plugin/
#
# Pristine means identical to HEAD. Never commit the patched files themselves.

set -euo pipefail
cd "$(dirname "$0")/.."

PATCH_DIR=light-sdk-patch
PATCHED_DIRS=(sdk plugin)
shopt -s nullglob
PATCHES=("$PATCH_DIR"/*.patch)

is_pristine() {
    [ -z "$(git status --porcelain --untracked-files=all -- "${PATCHED_DIRS[@]}")" ]
}

# The diff of sdk/ and plugin/ against HEAD, new files included, without touching the real index.
current_diff() {
    local index
    index="$(mktemp)"
    GIT_INDEX_FILE="$index" git read-tree HEAD
    GIT_INDEX_FILE="$index" git add -A -- "${PATCHED_DIRS[@]}"
    GIT_INDEX_FILE="$index" git diff --cached --no-color --no-ext-diff --src-prefix=a/ --dst-prefix=b/ HEAD -- "${PATCHED_DIRS[@]}"
    rm -f "$index"
}

# The same diff if every patch were applied to HEAD.
expected_diff() {
    local index
    index="$(mktemp)"
    GIT_INDEX_FILE="$index" git read-tree HEAD
    GIT_INDEX_FILE="$index" git apply --cached "${PATCHES[@]}"
    GIT_INDEX_FILE="$index" git diff --cached --no-color --no-ext-diff --src-prefix=a/ --dst-prefix=b/ HEAD -- "${PATCHED_DIRS[@]}"
    rm -f "$index"
}

is_patched() {
    [ "$(current_diff)" = "$(expected_diff)" ]
}

case "${1:-}" in
apply)
    if ! is_pristine; then
        is_patched && { echo "already applied"; exit 0; }
        echo "sdk/ or plugin/ has other changes; restore them first" >&2
        exit 1
    fi
    git apply "${PATCHES[@]}"
    printf 'applied %s\n' "${PATCHES[@]##*/}"
    ;;
revert)
    is_pristine && { echo "already pristine"; exit 0; }
    if ! is_patched; then
        echo "sdk/ or plugin/ has changes that are not in a patch; run regen to keep them, or restore them" >&2
        exit 1
    fi
    git apply --reverse "${PATCHES[@]}"
    echo "sdk/ and plugin/ are pristine"
    ;;
check)
    if is_pristine; then
        expected_diff >/dev/null   # fails if a patch no longer applies
        echo "pristine (patches apply cleanly)"
    elif is_patched; then
        echo "patched"
    else
        echo "DIVERGED: sdk/ or plugin/ is neither pristine nor exactly patched" >&2
        exit 1
    fi
    ;;
regen)
    name="${2:?usage: sdk-patches.sh regen <patch-file-name>}"
    if [ "${#PATCHES[@]}" -gt 1 ]; then
        echo "regen writes every change into one patch, so it only supports a single patch file" >&2
        exit 1
    fi
    patch="$PATCH_DIR/${name%.patch}.patch"
    diff="$(current_diff)"
    [ -n "$diff" ] || { echo "sdk/ and plugin/ have no changes; $patch left alone" >&2; exit 1; }
    printf '%s\n' "$diff" > "$patch"
    echo "regenerated ${patch##*/} ($(grep -c '^diff --git' "$patch") files)"
    ;;
*)
    sed -n '3,11p' "$0"
    exit 1
    ;;
esac
