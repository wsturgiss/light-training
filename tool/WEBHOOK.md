# Coach webhook

Sends each logged session to a URL of the user's choosing (a coach's server, a spreadsheet
bridge, anything that accepts a JSON POST). Configured under **Settings > Coach Webhook**: a URL
and an optional bearer token. Off whenever the URL is blank.

## When a session is sent

Decided by `SessionWebhookTrigger`, unit-tested in `SessionWebhookTriggerTest`:

- **"Complete workout"** (the tick on a strength session's bottom bar) sets `completedAt` and
  sends at once. Cardio is complete from the moment it is logged, so it goes out on save.
- **Editing a completed session** sends it again at once.
- **Idle fallback**: an in-progress session with unsent changes goes out once it has sat 45 minutes
  without an edit, so a workout is not lost when nobody taps "Complete". The sweep runs every
  15 minutes (WorkManager's minimum), so in practice this is 45-60 minutes after the last edit.
- **Heart rate arriving** for a cardio session sends it again, as an `"update"` (see
  [Heart rate](#heart-rate)).
- **Only sessions edited after the URL was saved** (`webhook_active_since`), or already sent
  since then, are sent automatically. Without this, switching the webhook on would post the whole
  history. Saving a different URL resets the cutoff. Heart rate back-filled onto an older session
  the receiver never had doesn't post it either.

"Unsent changes" means the session's version differs from `sent_updated_at`, the version the
last successful send carried. The version is the later of the session's `updated_at` and its
heart rate's last change (`session_heart_rate.updated_at`); strength sessions have no heart
rate, so theirs is just `updated_at`. `last_sent_at` records when that send was.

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
greatest `lastEditedAt`: the same session is sent again after every change (heart rate arriving
included, which moves `lastEditedAt` to that time), and retries can deliver a version twice or
out of order. Timestamps are UTC ISO-8601 with exactly three fractional digits, so they compare
correctly as strings. `completedAt` is an explicit `null` for a strength session sent by the
idle fallback.

| Field | Meaning |
| --- | --- |
| `deliveryType` | `"new"` the first time this receiver gets the session; `"update"` once it has accepted an earlier version (same `sessionId`). A retried send whose response was lost repeats its value, so upsert either way. |
| `previouslySentAt` | When the receiver last accepted this session; `null` for `"new"`. |
| `heartRate` | Cardio: the object below. Strength: an explicit `null` (no heart rate for strength yet). |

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
  },
  "deliveryType": "new",
  "previouslySentAt": null,
  "heartRate": null
}
```

A cardio session has `"kind": "cardio"` and `exerciseId`, `exercise` (name), `date`,
`createdAt`, `durationSeconds`, `distanceKm` and `pace` in place of `name`/`exercises`. Weights
are always kilograms and distances kilometres. Unlike the backup export, `SUGGESTED` sets (copied
templates not yet done) are included and labelled.

`schemaVersion` is bumped on any breaking change; new optional fields don't bump it
(`deliveryType`, `previouslySentAt` and `heartRate` were added without a bump).

## Heart rate

Every cardio payload carries a `heartRate` object with every field present; fields that don't
apply to its `status` are `null`. It is independent of what measured it: `source` names the
source (`"whoop-poc"` today; a direct Bluetooth strap would send its own name in the same fields).

| Field | Type | Meaning |
| --- | --- | --- |
| `status` | string | `"attached"`, `"pending"`, `"none"`, `"declined"` or `"unavailable"` (below) |
| `final` | bool | `false` only for `"pending"`: an update with the heart rate will follow |
| `covered` | bool | The source had synced past the session's end when the values were read, so a later sync can't change them. `true` for `"attached"` and `"none"` |
| `source` | string? | `"whoop-poc"`; for `"pending"`, the source being waited on |
| `sourceId` | string? | The source's id for the period: a whoop-poc workout id (`"2026-11-13-0733"`) when picked from Whoop's workouts by hand, `null` when read over the session's own window |
| `matched` | string? | `"auto"` or `"manual"` (`"attached"` only) |
| `windowStart`, `windowEnd` | timestamp? | The span the numbers cover; for `"pending"`, the span that will be read |
| `avgBpm` | int? | Mean of the worn 1-minute means |
| `maxBpm` | int? | Highest 1-minute mean |
| `peak5sBpm` | int? | Highest 5-second average of the per-second readings |
| `zoneSeconds` | object? | Seconds per zone, every key `Z0` (below Z1) to `Z5` present |
| `updatedAt` | timestamp? | When the heart rate was last attached, changed or decided |

| `status` | When | Final |
| --- | --- | --- |
| `attached` | The source covered the session and recorded readings | yes |
| `pending` | No heart rate yet, a source is set up (Settings > Heart Rate), and the session has a start time and a non-zero duration, so the app keeps trying | no |
| `none` | The source covered the session but recorded nothing worn (strap off, or before whoop-poc had data) | yes |
| `declined` | The user marked the session as having no heart rate | yes |
| `unavailable` | No heart-rate source is set up, or the session can't be read (no start time, zero duration) | yes |

"Final" means the app won't change it by itself. A user can still pick or remove heart rate by
hand on the session's Heart rate screen, which sends an `"update"` like any edit.

### Where it comes from

The session's window is `[createdAt - durationSeconds, createdAt]` (a cardio session is saved when
its timer stops). Auto-match (`HeartRateAutoMatch`) reads exactly that window from whoop-poc's
`GET /v1/hr?since=…&until=…`, which returns the stats over the window's worn 1-minute means, the
5-second peak, seconds per zone, and `covered` (`newest_unix >= until`). Nothing is recorded until
`covered` is true; then the session gets the summary, or `"none"` if `stats` is null.

### Pending, retry and update

1. A cardio session is saved and sent at once. Whoop usually hasn't synced yet, so `heartRate`
   is `"pending"` and `deliveryType` is `"new"`.
2. Auto-match tries again, at most every 5 minutes, whenever:
   - the home screen is shown;
   - a webhook run starts (every one-off send and the 15-minute sweep run it first);
   - Settings > Heart Rate > Check connection is used.
   Off home Wi-Fi it fails quietly and the session stays pending. Opening the session's Heart rate
   screen also reads its window.
3. Once Whoop has synced past the session, auto-match records the heart rate. That moves the
   session's version, so the webhook sends it again with `deliveryType: "update"`,
   `previouslySentAt` set, a later `lastEditedAt`, and `heartRate.status` `"attached"` (or
   `"none"`). The session's own fields are unchanged.

### Back-fill

Auto-match covers every cardio session with no heart-rate row, not just new ones, newest first and
at most 20 per run, so older sessions fill in over a few runs. A session from before whoop-poc had
data comes back covered with no readings and is recorded as `"none"`, so it isn't asked again.
Back-filled heart rate goes to the webhook only for sessions the receiver already has (sent since
the URL was saved); older sessions get it in the app and the backup export only.

### Example: a cardio update with heart rate

```json
{
  "schemaVersion": 1,
  "sessionId": "811cf34b-0000-4000-8000-000000000000",
  "lastEditedAt": "2026-11-22T20:30:00.000Z",
  "completedAt": "2026-11-22T19:30:00.000Z",
  "session": {
    "kind": "cardio",
    "id": "811cf34b-0000-4000-8000-000000000000",
    "exerciseId": "elliptical",
    "exercise": "Elliptical",
    "date": "2026-11-22",
    "createdAt": "2026-11-22T19:30:00.000Z",
    "durationSeconds": 1800,
    "distanceKm": 4.1,
    "pace": "7:19 /km"
  },
  "deliveryType": "update",
  "previouslySentAt": "2026-11-22T19:30:02.000Z",
  "heartRate": {
    "status": "attached",
    "final": true,
    "covered": true,
    "source": "whoop-poc",
    "sourceId": null,
    "matched": "auto",
    "windowStart": "2026-11-22T19:00:00.000Z",
    "windowEnd": "2026-11-22T19:30:00.000Z",
    "avgBpm": 132,
    "maxBpm": 151,
    "peak5sBpm": 158,
    "zoneSeconds": { "Z0": 120, "Z1": 180, "Z2": 900, "Z3": 600, "Z4": 0, "Z5": 0 },
    "updatedAt": "2026-11-22T20:30:00.000Z"
  }
}
```

The first send of the same session had `"deliveryType": "new"`, `"previouslySentAt": null`,
`"lastEditedAt": "2026-11-22T19:30:00.000Z"` and:

```json
"heartRate": {
  "status": "pending", "final": false, "covered": false, "source": "whoop-poc",
  "sourceId": null, "matched": null,
  "windowStart": "2026-11-22T19:00:00.000Z", "windowEnd": "2026-11-22T19:30:00.000Z",
  "avgBpm": null, "maxBpm": null, "peak5sBpm": null, "zoneSeconds": null, "updatedAt": null
}
```

## The token

Never logged, never in the payload, never in a status message, never in backups:

- Encrypted with AES-GCM under a non-exportable Android Keystore key (`SessionWebhookTokenStore`),
  stored as `files/session-webhook/token.bin` -- outside `files/shared/`, which is all LightOS backs
  up.
- Android's own app backup can't be turned off from a tool (`allowBackup` is set by the generated
  manifest), but it could only ever copy ciphertext; the Keystore key never leaves the device.
- The settings screen never reads it back. The SDK's text editor has no masked mode, so it is
  visible while being typed.

## Setting it up from a QR code

**Settings > Coach Webhook > camera button** opens the SDK's own `LightQrCodeScanner` (from
`sdk/client`, which asks for the camera permission through the SDK server; it is CameraX + ML Kit
inside the SDK, so the tool adds no camera dependency of its own, only the `CAMERA` permission in
`lighttool.toml`). `SessionWebhookQr` reads either:

- `{"url": "https://...", "token": "..."}` -- `token` optional, other keys ignored; or
- a bare `https://...` URL.

Anything that isn't an http(s) URL is rejected as "not a webhook code". The scanned URL and a
masked token are shown for confirmation before anything is saved, and the URL then goes through
the same https-only check as typing it. A code without a token removes any saved token; the
confirmation screen says so.

Generate a code with `scripts/make-webhook-qr.sh https://coach.example.com/hook [out.png]`. The
token comes from `WEBHOOK_TOKEN` or `--ask-token` (hidden prompt), never argv. The PNG contains
the token in the clear, so delete it once scanned.
