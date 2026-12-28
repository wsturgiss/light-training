# Heart rate from an external source (`light-hr`)

Training reads heart rate from any source on the user's network that serves two read-only HTTP
JSON endpoints. whoop-poc (`wsturgiss/whoop-poc`, `API.md`, "Generic heart-rate contract") is one
such source; anything else that serves the same endpoints works the same way: another strap's
bridge, a phone app, or a script over exported data.

Configured under **Settings > Heart Rate**:

- **Address**: the source's base URL, e.g. `192.168.1.20:8787` or `http://hr.local:9000`. No
  scheme means `http`; a trailing `/v1` is ignored. Blank turns heart rate off (the default).
- **Token** (optional): sent as `Authorization: Bearer <token>` when set.
- **Live heart rate during workouts**: off by default; see [Live](#live).
- **Check connection**: reads `/v1/hr/live`, then whether `/v1/hr/range` is served, and matches
  any cardio sessions waiting for heart rate.

The tool declares the `cleartext-http` capability because local sources usually serve plain
HTTP. The webhook ([WEBHOOK.md](WEBHOOK.md)) stays https-only.

## The contract

Rules for every source:

- `GET` only, JSON bodies, times in unix seconds, heart rate in bpm.
- Errors are `{"error": "<message>"}` with an HTTP status: `400` for a bad window, `401` for a
  missing or wrong token, `404` for an endpoint the source doesn't serve.
- Authentication, when the source needs it, is `Authorization: Bearer <token>`.
- Clients ignore fields they don't know. Within `@1`, sources only add optional fields.
- `source` is a stable name the source chooses. Training stores it with the heart rate and sends
  it in the webhook's `heartRate.source`.

### `GET /v1/hr/live` (`light-hr/live@1`, required)

Read-only: it never starts a live session or a sync.

```json
{"schema": "light-hr/live@1", "source": "whoop-poc", "bpm": 132, "unix": 1794573180}
```

`bpm` and `unix` are the latest live reading and its time. With no current live reading, answer
`200` with `"bpm": null, "unix": null`. Don't report old stored history as live.

### `GET /v1/hr/range?since=UNIX&until=UNIX` (`light-hr/range@1`, optional)

The window is half-open, `[since, until)`. `until` defaults to now, `since` to `until` − 1 h, the
window is at most 24 h, and an invalid window is `400`.

```json
{"schema": "light-hr/range@1", "source": "whoop-poc",
 "window": {"since_unix": 1794573180, "until_unix": 1794573780},
 "newest_unix": 1794573800, "covered": true,
 "hr": {"stats": {"min": 95, "avg": 132, "max": 160},
        "peak_hr_5s": 158,
        "zone_sec": {"Z0": 0, "Z1": 60, "Z2": 300, "Z3": 240, "Z4": 0, "Z5": 0}},
 "samples": [[1794573180, 120], [1794573240, 126]]}
```

- `hr.stats` is `null` when nothing was recorded in the window. When present it must have `avg`
  and `max`; `min`, `peak_hr_5s`, `zone_sec` and `samples` are optional.
- `covered: false` means the source hasn't stored everything up to `until` yet (for example, a
  band that buffers history until its next sync). Training keeps the session pending and asks
  again later. `covered: true` with `null` stats means there is no heart rate for that window.
- `samples` is an optional ascending list of `[unix, bpm]` pairs inside the window, drawn as the
  session's graph. bpm may be fractional.
- A source that only has live heart rate answers `404`. Sessions still complete, and the webhook
  still sends them, with `heartRate.status` `"unavailable"`.

## What Training does with it

### Live

While a strength workout is in progress, or the cardio log screen is open, Training polls
`/v1/hr/live` every 5 seconds and shows `Heart rate: 132 bpm` under the date (or "no live
reading", or why it is unavailable). It polls only while that screen is visible and live heart
rate is switched on; it stops when the screen is left, covered by another screen, or the app goes
to the background. Live readings are only shown, never stored.

`LiveHeartRatePoller` reads any `LiveHeartRateSource`, so another live source (a Bluetooth strap)
can feed the same display.

### Stored (cardio only)

A cardio session's window is `[createdAt - durationSeconds, createdAt]`. `HeartRateAutoMatch`
reads that window from `/v1/hr/range` and records the summary (`avg`, `max`, `peak_hr_5s`,
`zone_sec`) once the answer is `covered`, or "none recorded" if it is covered with no stats. It
runs at most every 5 minutes, newest sessions first and at most 20 per run, whenever the home
screen is shown, a webhook run starts, or Check connection is used; older sessions back-fill over
a few runs. A session's **Heart rate** screen shows the summary and a graph of `samples`, and
**Check again** reads the window on demand. Heart rate that arrives after a session was sent goes
to the webhook as an `"update"`.

Strength sessions have no stored heart rate.

## Writing a source

The smallest useful source serves `/v1/hr/live` only. To give cardio sessions stored heart rate,
also serve `/v1/hr/range`: return `covered: false` until you have data past `until`, then the
stats (and samples, for the graph). A test source in Python:

```python
from http.server import BaseHTTPRequestHandler, HTTPServer
import json, time

class Source(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/v1/hr/live"):
            body = {"schema": "light-hr/live@1", "source": "my-source", "bpm": 120, "unix": int(time.time())}
        else:
            self.send_response(404); self.end_headers(); self.wfile.write(b'{"error": "live only"}'); return
        data = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

HTTPServer(("0.0.0.0", 8787), Source).serve_forever()
```
