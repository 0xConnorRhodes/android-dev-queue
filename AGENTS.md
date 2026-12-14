# android-dev-queue-manager (Android, Kotlin + Compose)

The Dev Session Queue's native phone client: cache-first queue view,
every control surface the queue API offers, UnifiedPush session-event
notifications, and the optional GLM quota gauge. `applicationId
com.connor.devqueuemanager` (the on-device install identity; it must
never change, or installs stop being updates).

## Layout

```
app/src/main/java/com/connor/devqueuemanager/
  MainActivity.kt          # single activity, edge-to-edge, theme-following
                           # status bars, notification-tap deep links
  QueueApp.kt              # Application: repository + settings store,
                           # foregrounding refresh via ProcessLifecycleOwner,
                           # debug StrictMode
  data/
    SettingsStore.kt       # user-entered server URL/keys, app-private prefs,
                           # survives updates; nothing is baked into the build
    QueueApi.kt            # the queue HTTP client (x-api-key), raw errors
    QuotaApi.kt            # the Z.ai quota monitor client (raw Authorization)
    QueueRepository.kt     # state owner: cache-first render, refresh
                           # triggers, write actions, quota + models flows
    QueueState.kt          # api/state parse, badges, labels, needs-input
    GlmQuota.kt            # quota response parse + reset-time format
    SessionEvents.kt       # push payload parse + notification mapping
  notify/
    QueuePushService.kt    # UnifiedPush endpoint service + PushRegistrar
    SessionNotifier.kt     # the three notification kinds + deep link
  ui/
    QueueScreen.kt         # everything on screen: pinned token bar, setup
                           # card, list, sections, cards, detail
    SettingsScreen.kt      # the settings form
    QueueViewModel.kt      # thin AndroidViewModel over the repository
scripts/android-e2e/dev_queue_manager/   # e2e scenarios + local API doubles
```

## Rules that keep it healthy

- Nothing personal is baked into the build: no hosts, no keys. The
  settings store is the only source of server values, and the app
  refuses to fetch until it is configured (the setup card shows).
- Raw errors everywhere: API failures show the server's own text.
  No friendly rewording, no bundled fallback data.
- The push seam: `PUSH_TEST` debug broadcast delivers payloads through
  the same handler UnifiedPush uses (used by the e2e push scenario).
- The gate: `scripts/bin/run-checks` runs the push checks; it is a
  thin pointer to the central suite and fails closed when that
  checkout is missing.
- Version lives in gitignored `version.properties`; the release script
  bumps it and stamps the changelog. Never put a version number in a
  tracked file.

## Checks

```sh
scripts/bin/run-checks          # full check suite (what pre-push runs)
./gradlew :app:testDebugUnitTest   # JVM unit tests
```
