# Dev Queue Manager

Native Android client for the user's T3 dev session queue, the same backend
the web page at
`https://queue.example.com/` uses
(the queue server, the queue database).
The app is a client only: it never talks to the database directly and never
launches or stops a session, the queue daemon (the queue daemon) stays
the only actor that launches or stops anything.

## What it shows

- Token reset banner when any running session is waiting for the reset.
- Target active sessions (0..10) with Set, daemon enabled/disabled with a
  toggle, manual Refresh.
- Queued section in queue order: pause/resume, move up/down, drag-to-reorder
  (long-press; posts the full new order to api/reorder), cancel. Paused
  entries are dimmed.
- Running sessions (informational, the daemon owns them).
- Finished sessions with "completed <ts>" + Mark reviewed.
- Reviewed section, collapsed by default and dimmed, with a count in the
  header; hidden when empty; Unreview per entry.

Errors are surfaced raw (HTTP code + server `error` text, or the network
exception message) in a snackbar, no friendly rewriting.

## Behaviour

- **Cache-first launch**: the last successful GET api/state response is
  persisted to private storage and rendered immediately on launch; the
  fresh fetch replaces it. A cold start with no cache shows a loading
  spinner, never a blank screen.
- **Refresh on every foregrounding**: ProcessLifecycleOwner.onStart fires
  on cold start AND on every warm foregrounding (launcher icon, Recents,
  back from another app), one refresh path, no polling timer. Manual
  Refresh and post-action reloads (every action reloads, like the web
  page) are the other triggers.

## Backend / auth

Base URL and the viewer key are baked at build time by
The viewer key is user-entered in the app's settings and kept out of
the repo. Every route is called with `x-api-key: <key>`. The API is exempt
from the SSO layer on the public vhost (the reverse proxy
`the reverse-proxy config`) because a native client has
no browser session; the x-api-key check in app.py is the gate, and the HTML
page itself stays behind SSO.

## E2E builds

`the e2e runner dev_queue_manager` passes `-Papp.e2e=true`, which
points BuildConfig.DEV_QUEUE_BASE_URL at a local test backend on the
emulator host (`http://10.0.2.2:8791/dev-queue/`) served
by `scripts/android-e2e/dev_queue_manager/backend.py`, write tests never
touch the user's real queue. Cleartext is pinned to 10.0.2.2 only
(network_security_config.xml).

## Building

Build with the release script, or the nix shell for a debug build. Unit tests
(Robolectric UI tests need NATIVE graphics mode + LD_LIBRARY_PATH):

```sh
cd ~/builds/android-dev-queue-manager   # build clone, flock held
./gradlew :app:testDebugUnitTest --no-daemon
```
