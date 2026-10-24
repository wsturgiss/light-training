#!/usr/bin/env bash
# Generates a QR code that Training's Settings > Coach Webhook > Scan QR code can read.
#
#   scripts/make-webhook-qr.sh https://coach.example.com/hooks/training [out.png]
#
# The bearer token is optional and deliberately not a command-line argument, which would leave it
# in shell history and visible in `ps`. Either set WEBHOOK_TOKEN, or pass --ask-token to be
# prompted for it (input hidden):
#
#   WEBHOOK_TOKEN=... scripts/make-webhook-qr.sh https://coach.example.com/hook
#   scripts/make-webhook-qr.sh --ask-token https://coach.example.com/hook coach.png
#
# Encodes {"url": "...", "token": "..."} (token omitted when there isn't one). The PNG holds the
# token in the clear: treat it like the token itself, and delete it once scanned.
#
# Needs qrencode (pacman -S qrencode) and python3 (for JSON escaping).
set -euo pipefail

usage() {
    sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
    exit "${1:-0}"
}

ask_token=false
args=()
for arg in "$@"; do
    case "$arg" in
        --ask-token) ask_token=true ;;
        -h | --help) usage 0 ;;
        -*) echo "Unknown option: $arg" >&2; usage 2 ;;
        *) args+=("$arg") ;;
    esac
done
[[ ${#args[@]} -ge 1 && ${#args[@]} -le 2 ]] || usage 2

url=${args[0]}
out=${args[1]:-webhook-qr.png}

# The app only saves https URLs (it refuses cleartext HTTP), so catch that here rather than
# after a scan.
if [[ ! $url =~ ^[Hh][Tt][Tt][Pp][Ss]://[^/[:space:]]+ ]]; then
    echo "URL must start with https:// and include a host: $url" >&2
    exit 2
fi

command -v qrencode >/dev/null || { echo "qrencode not found (pacman -S qrencode)" >&2; exit 1; }

token=${WEBHOOK_TOKEN:-}
if $ask_token; then
    read -r -s -p "Bearer token (blank for none): " token
    echo >&2
fi

# json.dumps does the escaping; the token travels through the environment, never argv.
payload=$(URL="$url" TOKEN="$token" python3 -c '
import json, os
config = {"url": os.environ["URL"]}
if os.environ["TOKEN"].strip():
    config["token"] = os.environ["TOKEN"].strip()
print(json.dumps(config, separators=(",", ":")))
')

# Error correction M and a generous module size: the LP3's camera is small and the code is
# usually scanned off a laptop screen.
printf '%s' "$payload" | qrencode --level=M --size=10 --margin=4 --output="$out"

if [[ -n ${token// /} ]]; then
    echo "Wrote $out (URL + token). It contains the token in the clear: delete it after scanning." >&2
else
    echo "Wrote $out (URL only, no token)." >&2
fi
