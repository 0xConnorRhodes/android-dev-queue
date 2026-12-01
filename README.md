# Dev Queue Manager

Native Android client for the user's T3 dev session queue, the same backend
the web page at
`https://queue.example.com/` uses
(the queue server, the queue database).
The app is a client only: it never talks to the database directly and never
launches or stops a session, the queue daemon (the queue daemon) stays
the only actor that launches or stops anything.

## What it shows

- GLM token status in a slim pinned bar at the very top (always visible):
  "GLM tokens: N% used" (the API's percentage_used, never inverted) for
  the 5-hour coding-plan
  window (from Z.ai's undocumented quota monitor, fetched once per refresh
  trigger, never a timer). At 100% used it also shows the reset time in
  America/Chicago, the web app's format. Quota failures show raw in the
  token area only, keep the last cached figure, and never blank the queue.
  The key is user-entered in the app's settings, sent RAW in the Authorization header
  (not Bearer); redirects disabled. Only the slim token bar is pinned -
  the rest of the header (reset banner, target/daemon controls) scrolls
  away with the content and returns at the top.
- Token reset banner when any running session is waiting for the reset.
- Target active sessions (0..10) with Set, daemon enabled/disabled with a
  toggle, manual Refresh.
- Queued section in queue order: pause/resume, move up/down, drag-to-reorder
  (long-press; posts the full new order to api/reorder), cancel. Paused
  entries are dimmed.
- Running sessions (informational, the daemon owns them).
- Failed sessions, above Finished: "failed <ts>", the fail reason
  truncated in the row, a Park button, and a Details toggle that
  shows the full fail reason and the thread id. A failed record
  stays here until it is closed or retried (both close the record,
  which then shows as a finished round); nothing auto-hides it.
  Long-pressing the Failed header opens a confirmation dialog to
  clear the whole group: confirming loops the per-record close
  route (POST /api/sessions/<id>/close) over every failed record;
  each closes with settle semantics (the daemon settles and
  archives its thread on its next poll), so the records leave the
  list at once. A failed close does not stop the rest and its raw
  error shows in the snackbar; cancelling changes nothing.
- Finished sessions with "completed <ts>" + Mark reviewed.
- Reviewed section, dimmed, with a count in the header; hidden when
  empty; Unreview per entry.
- Every section heading (Queued, Running, Failed, Finished, Reviewed) folds
  and unfolds its section with one tap on the heading itself. The
  heading stays visible while folded, with its count, and its chevron
  points down when open and sideways when folded. Queued, Running
  and Finished start expanded on a cold start; Failed and Reviewed
  start collapsed. Fold state is kept while the process lives
  (leaving and returning to the screen keeps it) and is never
  persisted to storage. Folding is display only.

Errors are surfaced raw (HTTP code + server `error` text, or the network
exception message) in a snackbar, no friendly rewriting.

## Theming

Follows the system theme (dark when the system is dark, light when light).
No in-app toggle, no persisted override. Status/nav bar icon appearance is
switched with the theme (dark icons on light, light icons on dark) via a
SideEffect so it survives fold/unfold recreation and theme flips, never
SystemBarStyle.auto() alone (see the shared status-bar-icon-
contrast-edge-to-edge.md).

## Behaviour

- **Cache-first launch**: the last successful GET api/state response is
  persisted to private storage and rendered immediately on launch; the
  fresh fetch replaces it. A cold start with no cache shows a loading
  spinner, never a blank screen.
- **Refresh on every foregrounding**: ProcessLifecycleOwner.onStart fires
  on cold start AND on every warm foregrounding (launcher icon, Recents,
  back from another app), one refresh path, no polling timer. Manual
  Refresh and post-action reloads (every action reloads, like the web
  page) are the other triggers. The GLM quota is fetched on exactly the
  same triggers (launch, foregrounding, manual Refresh), once each; the
  last successful quota response is cached alongside the queue state and
  rendered before the network answers.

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
points BOTH backends at local test doubles on the emulator host (the queue
API under `/dev-queue/` and the quota monitor under
`/api/monitor/usage/quota/limit` on the same
`scripts/android-e2e/dev_queue_manager/backend.py`), write tests never
touch the user's real queue and the undocumented quota endpoint is never
hammered. The doubles require the configured synthetic keys, so a passing scenario
proves what the app sends. Cleartext is pinned to 10.0.2.2 only
(network_security_config.xml). Dark theme is covered by dedicated legs
(`DQ_THEME dark` in smoke + write-actions; pooled AVDs boot pristine, so
the scenario sets night mode every run).

## Building

Build with the release script, or the nix shell for a debug build. Unit tests
(Robolectric UI tests need NATIVE graphics mode + LD_LIBRARY_PATH):

```sh
cd ~/builds/android-dev-queue-manager   # build clone, flock held
./gradlew :app:testDebugUnitTest --no-daemon
```
