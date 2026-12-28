# Session-complete webhook

Sends each completed session to a URL of the user's choosing (a coaching service, a spreadsheet
bridge, anything that accepts a JSON POST). Configured under **Settings > Webhook**: an https URL,
an optional bearer token, and a **Send completed workouts** switch. Off by default: nothing is
sent until a URL is set and the switch is on, and there is no default or built-in destination.

## When a session is sent

Decided by `SessionWebhookTrigger`, unit-tested in `SessionWebhookTriggerTest`:

- **"Complete workout"** (the tick on a strength session's bottom bar) sets `completedAt` and
  sends at once. Cardio is complete from the moment it is saved, so it goes out on save.
- **In-progress, discarded or deleted sessions are never sent.**
- **Editing a completed session** sends it again, as an `"update"`.
- **Heart rate arriving** for a cardio session sends it again, as an `"update"` (see
  [Heart rate](#heart-rate)).
- **Only sessions edited after the webhook was switched on** (`webhook_active_since`), or already
  sent since then, are sent. Switching it on never posts history. Switching it on again, or
  saving a different URL, resets the cutoff, so sessions completed while it was off are not sent
  either. Heart rate back-filled onto an older session the receiver never had doesn't post it.
- **Switching it off** cancels pending runs and stops a run under way before its next post.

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
| anything else (including 3xx) | rejected | not retried with backoff; the 15-minute sweep tries again |

A run stops at the first failure, since the rest would fail the same way. Runs are serialised,
so the one-off job and the sweep never post the same session twice concurrently. Delivery state
is in Room, so a send that failed offline is still due after the app restarts. Saving a workout
never waits for, or depends on, a send.

The SDK's `LightWork` exposes no network constraint, so "retry when offline" is the backoff above
rather than a constraint that waits for connectivity.

## Payload

One session per request. **Receivers should upsert by `sessionId`** and keep the copy with the
greatest `lastEditedAt`: the same session is sent again after every change (heart rate arriving
included, which moves `lastEditedAt` to that time), and retries can deliver a version twice or
out of order. Timestamps are UTC ISO-8601 with exactly three fractional digits, so they compare
correctly as strings. `completedAt` is always set, since only completed sessions are sent.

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
          { "reps": 6, "weightKg": 85.0, "status": "LOGGED" }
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
are always kilograms and distances kilometres. Every set carries its `status`; completing a
workout drops `SUGGESTED` sets (copied templates not done), so sent sessions have `LOGGED` sets.

`schemaVersion` is bumped on any breaking change; new optional fields don't bump it
(`deliveryType`, `previouslySentAt` and `heartRate` were added without a bump).

## Heart rate

Every cardio payload carries a `heartRate` object with every field present; fields that don't
apply to its `status` are `null`. It is independent of what measured it: `source` is the name the
heart-rate source gives itself in the [light-hr contract](HEART_RATE.md) (`"whoop-poc"`, or any
other source's own name).

| Field | Type | Meaning |
| --- | --- | --- |
| `status` | string | `"attached"`, `"pending"`, `"none"`, `"declined"` or `"unavailable"` (below) |
| `final` | bool | `false` only for `"pending"`: an update with the heart rate will follow |
| `covered` | bool | The source had stored everything past the session's end when the values were read, so a later sync can't change them. `true` for `"attached"` and `"none"` |
| `source` | string? | The source's own name; for `"pending"`, the source being waited on (`null` until it has answered once) |
| `sourceId` | string? | The source's id for the period; `null` for heart rate read over the session's own window (all of it, today) |
| `matched` | string? | `"auto"` or `"manual"` (`"attached"` only; always `"auto"` today) |
| `windowStart`, `windowEnd` | timestamp? | The span the numbers cover; for `"pending"`, the span that will be read |
| `avgBpm` | int? | Mean heart rate over the window (`hr.stats.avg`) |
| `maxBpm` | int? | Highest heart rate over the window (`hr.stats.max`) |
| `peak5sBpm` | int? | Highest 5-second average, when the source reports one |
| `zoneSeconds` | object? | Seconds per zone, every key `Z0` (below Z1) to `Z5` present |
| `updatedAt` | timestamp? | When the heart rate was last attached, changed or decided |

| `status` | When | Final |
| --- | --- | --- |
| `attached` | The source covered the session and recorded readings | yes |
| `pending` | No heart rate yet, a source that serves `/v1/hr/range` is set up (Settings > Heart Rate), and the session has a start time and a non-zero duration, so the app keeps trying | no |
| `none` | The source covered the session but recorded nothing (strap off, or before the source had data) | yes |
| `declined` | The user marked the session as having no heart rate | yes |
| `unavailable` | No heart-rate source is set up, the source is live-only (`/v1/hr/range` answered 404), or the session can't be read (no start time, zero duration) | yes |

"Final" means the app won't change it by itself. A user can still remove heart rate, or check
again after declining it, on the session's Heart rate screen, which sends an `"update"` like any edit.

### Where it comes from

The session's window is `[createdAt - durationSeconds, createdAt]` (a cardio session is saved when
its timer stops). Auto-match (`HeartRateAutoMatch`) reads exactly that window from the source's
`GET /v1/hr/range?since=…&until=…` ([HEART_RATE.md](HEART_RATE.md)). Nothing is recorded until
`covered` is true; then the session gets the summary, or `"none"` if `hr.stats` is null.

### Pending, retry and update

1. A cardio session is saved and sent at once. The source usually doesn't have all of it yet
   (whoop-poc waits for the strap to sync), so `heartRate` is `"pending"` and `deliveryType` is `"new"`.
2. Auto-match tries again, at most every 5 minutes, whenever:
   - the home screen is shown;
   - a webhook run starts (every one-off send and the 15-minute sweep run it first);
   - Settings > Heart Rate > Check connection is used.
   Off the source's network it fails quietly and the session stays pending. Opening the session's
   Heart rate screen also reads its window.
3. Once the source covers the session, auto-match records the heart rate. That moves the
   session's version, so the webhook sends it again with `deliveryType: "update"`,
   `previouslySentAt` set, a later `lastEditedAt`, and `heartRate.status` `"attached"` (or
   `"none"`). The session's own fields are unchanged.

### Back-fill

Auto-match covers every cardio session with no heart-rate row, not just new ones, newest first and
at most 20 per run, so older sessions fill in over a few runs. A session from before the source had
data comes back covered with no readings and is recorded as `"none"`, so it isn't asked again.
Back-filled heart rate goes to the webhook only for sessions the receiver already has (sent since
the webhook was switched on); older sessions get it in the app only.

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
`"lastEditedAt": "2026-11-22T19:30:00.000Z"` and (`source` is the name the source last answered with):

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
