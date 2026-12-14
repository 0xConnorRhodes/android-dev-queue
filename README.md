# Dev Queue Manager

A native Android client for a dev session queue server: watch the
queue, drive its controls from a phone, and get session-event
notifications. The app talks to the queue's HTTP API (the same API its
web page uses); it never touches the database and never launches or
stops a session, the queue daemon is the only actor that does.

## What it does

- **Queue view, cache-first.** The last successful `GET api/state`
  response is persisted and rendered before the network answers, so
  the queue is visible instantly on cold start. State refreshes on
  every foregrounding, on manual Refresh, and after every action;
  there is no polling timer. Raw API and network errors surface
  unchanged in a snackbar, and a failed refresh keeps the cached
  content on screen.
- **Queue controls.** Park, resume, cancel, review/unreview, move
  up/down, long-press drag-to-reorder (posts the full new order to
  `api/reorder`), per-session model set, manual Start now, needs-input
  questions with answers, failed-record close, and bulk clear of the
  Failed group from its header.
- **Queue config.** Target (max active sessions), native concurrency
  target, daemon enabled/disabled toggle, and the default model, all
  set through `api/config` and rendered from the read-back value.
- **Session detail.** Full record view: badges, branch as delivered,
  scopes, brief, needs-input exchange with its history, latest
  activity feed, review log, and run log.
- **Session-event notifications** over UnifiedPush: the app registers
  its endpoint with the queue API (`api/push/register`) and the server
  pushes session events to it through any UnifiedPush distributor
  (ntfy is the common one). No foreground service and no persistent
  notification. Notification taps deep-link to that session's detail.
- **GLM coding-plan quota gauge** (optional). A slim pinned bar with
  the 5-hour window's used percentage from Z.ai's quota monitor, plus
  the reset time at 100% used. Fetched once per queue refresh trigger,
  never a timer; failures stay in the token area and never blank the
  queue. Hidden entirely until a quota key is set.

The backend/engine/branch fields on session records render exactly as
the server delivers them; the app adds no prefix of its own.

## Setup

The app ships with nothing configured: no server, no keys, no hosts.
On first launch it shows a setup card; open Settings (the gear in the
top bar) and enter:

| Setting | Required | What it is |
|---|---|---|
| Queue server URL | yes | Base URL of your dev session queue server, e.g. `https://queue.example.com` |
| Viewer key | yes | The `x-api-key` value your server requires |
| Z.ai API key | no | Enables the GLM quota gauge; sent raw in the Authorization header (not Bearer) |
| Quota endpoint URL | no | Defaults to `https://api.z.ai/api/monitor/usage/quota/limit` |

Values are stored in app-private SharedPreferences and survive app
updates. Cleartext HTTP is allowed only to `10.0.2.2` (the emulator's
host alias, used by the e2e test doubles); a real server should be
HTTPS.

## Server API surface used

`GET api/state`, `GET api/models`, `POST api/config`, `POST
api/reorder`, `POST api/sessions/<id>/{park,resume,cancel,review,
unreview,close,start,move,model,answer}`, `POST api/push/register`,
`POST api/push/unregister`. Every request carries `x-api-key`.

## Building

```sh
nix-shell --run './gradlew :app:assembleDebug'
nix-shell --run './gradlew :app:testDebugUnitTest'
```

The shell pins JDK 17 and a composed Android SDK (platform 35,
build-tools 35.0.0). Version numbers live in the gitignored
`version.properties`, bumped by the release tooling; a fresh checkout
builds as version 1. Unit tests are Robolectric (JVM, no device).

## E2E

`scripts/android-e2e/dev_queue_manager/` holds the scenario suite,
run against local API doubles (`backend.py`, in-memory) so write
tests never touch a real queue. Each scenario is a standalone script
(see `env.sh` for the shared setup):

```sh
scripts/android-e2e/dev_queue_manager/settings.sh
```

The scenarios configure the app through the same settings file a real
user's Settings entries produce (one scenario drives the Settings
screen itself by hand). `lib.sh` is the shared e2e helper library,
vendored.

## Licence

MIT. See `LICENSE`.
