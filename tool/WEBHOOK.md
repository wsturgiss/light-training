# Coach webhook

Sends each logged session to a URL of the user's choosing (a coach's server, a spreadsheet
bridge, anything that accepts a JSON POST). Configured under **Settings > Coach Webhook**: a URL
and an optional bearer token. Off whenever the URL is blank.

## When a session is sent

Decided by `CoachWebhookTrigger`, unit-tested in `CoachWebhookTriggerTest`:

- **"Complete workout"** (the tick on a strength session's bottom bar) sets `completedAt` and
  sends at once. Cardio is complete from the moment it is logged, so it goes out on save.
- **Editing a completed session** sends it again at once.
- **Idle fallback**: an in-progress session with unsent changes goes out once it has sat 45 minutes
  without an edit, so a workout is not lost when nobody taps "Complete". The sweep runs every
  15 minutes (WorkManager's minimum), so in practice this is 45-60 minutes after the last edit.
- **Only sessions edited after the URL was saved** (`webhook_active_since`) are sent
  automatically. Without this, switching the webhook on would post the whole history. Saving a
  different URL resets the cutoff.

"Unsent changes" means the session's `updated_at` differs from `sent_updated_at`, the edit time
the last successful send carried. `last_sent_at` records when that was, for display.

## Delivery

`POST <url>` with `Content-Type: application/json; charset=utf-8`, and
`Authorization: Bearer <token>` when a token is set. Redirects are not followed, so the token is
never replayed to another host.

| Response | Treated as | What happens |
| --- | --- | --- |
| 2xx | delivered | `last_sent_at` / `sent_updated_at` recorded |
| 408, 425, 429, 5xx, no connection | transient | `LightJobResult.Retry`: WorkManager backoff (30 s doubling, max 5 h) |
| anything else | rejected | not retried with backoff; the 15-minute sweep tries again |

A run stops at the first failure, since the rest would fail the same way. Runs are serialised,
so the one-off job and the sweep never post the same session twice concurrently.

The SDK's `LightWork` exposes no network constraint, so "retry when offline" is the backoff above
rather than a constraint that waits for connectivity.

## Payload

One session per request. **Receivers should upsert by `sessionId`** and keep the copy with the
greatest `lastEditedAt`: the same session is sent again after every change, and retries can
deliver a version twice or out of order. Timestamps are UTC ISO-8601 with exactly three
fractional digits, so they compare correctly as strings. `completedAt` is an explicit `null` for a
strength session sent by the idle fallback.

```json
{
  "schemaVersion": 1,
  "sessionId": "6f1c0e1a-2b3c-4d5e-8f90-1a2b3c4d5e6f",
  "lastEditedAt": "2026-10-24T14:24:05.100Z",
  "completedAt": "2026-10-24T14:24:05.100Z",
  "session": {
    "kind": "weights",
    "id": "6f1c0e1a-2b3c-4d5e-8f90-1a2b3c4d5e6f",
    "name": "Workout 2026-10-24",
    "date": "2026-10-24",
    "createdAt": "2026-10-24T13:20:00.000Z",
    "exercises": [
      {
        "exerciseId": "bench-press",
        "name": "Bench Press",
        "muscleGroup": "Chest",
        "secondaryMuscleGroups": ["Triceps", "Shoulders"],
        "sets": [
          { "reps": 8, "weightKg": 80.0, "status": "LOGGED" },
          { "reps": 6, "weightKg": 85.0, "status": "SUGGESTED" }
        ]
      }
    ]
  }
}
```

A cardio session has `"kind": "cardio"` and `exerciseId`, `exercise` (name), `date`,
`createdAt`, `durationSeconds`, `distanceKm` and `pace` in place of `name`/`exercises`. Weights
are always kilograms and distances kilometres. Unlike the backup export, `SUGGESTED` sets (copied
templates not yet done) are included and labelled.

`schemaVersion` is bumped on any breaking change; new optional fields don't bump it.

## The token

Never logged, never in the payload, never in a status message, never in backups:

- Encrypted with AES-GCM under a non-exportable Android Keystore key (`CoachWebhookTokenStore`),
  stored as `files/coach-webhook/token.bin` -- outside `files/shared/`, which is all LightOS backs
  up.
- Android's own app backup can't be turned off from a tool (`allowBackup` is set by the generated
  manifest), but it could only ever copy ciphertext; the Keystore key never leaves the device.
- The settings screen never reads it back. The SDK's text editor has no masked mode, so it is
  visible while being typed.

## Setting it up from a QR code

**Settings > Coach Webhook > camera button** opens the SDK's own `LightQrCodeScanner` (from
`sdk/client`, which asks for the camera permission through the SDK server; it is CameraX + ML Kit
inside the SDK, so the tool adds no camera dependency of its own, only the `CAMERA` permission in
`lighttool.toml`). `CoachWebhookQr` reads either:

- `{"url": "https://...", "token": "..."}` -- `token` optional, other keys ignored; or
- a bare `https://...` URL.

Anything that isn't an http(s) URL is rejected as "not a webhook code". The scanned URL and a
masked token are shown for confirmation before anything is saved, and the URL then goes through
the same https-only check as typing it. A code without a token removes any saved token; the
confirmation screen says so.

Generate a code with `scripts/make-webhook-qr.sh https://coach.example.com/hook [out.png]`. The
token comes from `WEBHOOK_TOKEN` or `--ask-token` (hidden prompt), never argv. The PNG contains
the token in the clear, so delete it once scanned.
