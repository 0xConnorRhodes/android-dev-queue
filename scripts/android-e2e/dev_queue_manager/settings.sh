#!/usr/bin/env bash
# dev_queue_manager settings: the Settings screen is the app's only
# configuration surface, so it gets its own scenario. Three legs:
#   1. cold start with NO settings: the setup card shows and no queue
#      fetch runs (no error surfaces from the unseeded double), the
#      gear opens the settings form;
#   2. the form: a wrong viewer key, Test connection probes the FORM
#      values (before any save) and shows the raw 401, Save persists
#      and the state fetch 401s raw too; reopen the form (values
#      persisted), correct the key, point the quota fields at the
#      double, Test connection shows OK for both services, save, the
#      queue loads;
#   3. quota key off: with only queue settings, the gauge shows the
#      empty readout and no quota request hits the double (the double
#      500s on an unseeded quota, so its absence is the proof).
# Every leg starts from cleared app data: settings are the thing under
# test, nothing may survive from a previous leg.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"

PKG="${E2E_PKG:?}"
RUN_ID=$(date +%s)

# The double must be up and SEEDED for the 401 legs: an unseeded double
# answers 500 ("backend not seeded") before any key check, which would
# make the wrong-key legs pass for the wrong reason. Seed a DECOY key so
# the form's typed key is genuinely wrong against a real seeded backend.
dq_start_backend
DQ_SEED '{"key": "decoy-viewer-key", "sessions": [], "target": 3, "enabled": true}'

settings_launch_fresh() { # [seed], clear app data + (optionally) seed + relaunch
    adb_e shell am force-stop "$PKG" >/dev/null 2>&1 || true
    adb_e shell pm clear "$PKG" >/dev/null
    if [ "${1:-}" = "seed" ]; then
        dq_seed_settings
    fi
    adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
    e2e_launch "$PKG/.MainActivity"
}

# Type into the FOCUSED field and verify the text landed: pooled-AVD
# IMEs drop characters under host load (v88 learning), so the field
# contents are checked from the dump and wiped + retyped on
# truncation, giving up loudly after three attempts.
settings_type_into_focused() { # TEXT
    local text="$1" i
    for i in 1 2 3; do
        adb_e shell "input text '$text'"
        sleep 1
        if e2e_dump | grep -q "text=\"$text\""; then return 0; fi
        adb_e shell input keyevent 123   # MOVE_END
        for _ in $(seq 1 60); do adb_e shell input keyevent 67; done  # DEL
    done
    echo "e2e: FAIL, IME kept dropping characters typing $text" >&2
    exit 1
}

# Replace a compose text field's value: tap the current value, move
# the cursor to the END (the tap lands mid-string, and bare DELs would
# only clear backward from there, leaving a suffix), delete it with
# DEL key events, type the replacement, and verify the field carries
# exactly the new text (retrying the whole replace when the IME ate
# characters).
settings_replace_field() { # CURRENT-VALUE NEW-TEXT
    local i
    for i in 1 2 3; do
        e2e_tap_text "$1"
        sleep 1
        adb_e shell input keyevent 123   # MOVE_END
        local len="${#1}"
        for _ in $(seq 1 $((len + 2))); do adb_e shell input keyevent 67; done
        adb_e shell "input text '$2'"
        sleep 1
        if e2e_dump | grep -q "text=\"$2\""; then return 0; fi
    done
    echo "e2e: FAIL, could not replace the field with $2" >&2
    exit 1
}

# The pooled AVD's IME turns swipes near the bottom half into glide
# typing or swallowed events (agent-messenger tablet e2e learning),
# so the IME is closed with ESC before any scroll or button tap that
# follows typing. The field keeps its text; only the keyboard hides.
settings_close_ime() {
    adb_e shell input keyevent 111
    sleep 1
}

# Tap Test connection and wait for the result line, retrying the tap
# when the result does not land: a dump-to-tap race under host load
# (another session's e2e run on the same pool) can send the tap
# somewhere inert, and a lost probe must not read as an app failure.
settings_test_and_wait() { # EXPECTED-SUBSTRING
    local want="$1" i
    for i in 1 2 3; do
        e2e_tap_text "Test connection"
        local waited=0
        while [ "$waited" -lt 12 ]; do
            if e2e_text_on_screen "$want"; then return 0; fi
            sleep 1; waited=$((waited + 1))
        done
        echo "e2e: test-connection attempt $i did not render '$want'; re-tapping" >&2
    done
    echo "e2e: the Test connection result never showed: $want" >&2
    return 1
}

# ---- Leg 1: no settings at all -----------------------------------------
settings_launch_fresh
e2e_wait_text "No queue server configured" 15
e2e_screenshot "01-setup-card"
# The queue never loaded: the app sends no request while unconfigured,
# so the unseeded double's error text is absent (a fetch would surface
# it through the Failed screen).
if e2e_text_on_screen "Failed to load queue"; then
    echo "e2e: the app fetched the queue while unconfigured" >&2
    exit 1
fi
# The gear opens the settings form.
e2e_tap_desc "Settings"
e2e_wait_text "Queue server URL" 10
e2e_screenshot "02-settings-form-empty"
echo "e2e: settings: setup card and empty form leg PASS"

# ---- Leg 2: wrong key: Test connection raw error, then Save ------------
settings_launch_fresh
# Type the double's URL but a WRONG key; the form requires both fields,
# so type a placeholder URL too (the setup card leg proved the empty
# form's Save is disabled).
e2e_tap_desc "Settings"
e2e_wait_text "Queue server URL" 10
e2e_tap_text "Queue server URL"
sleep 1
settings_type_into_focused "http://10.0.2.2:8791/dev-queue/"
e2e_tap_text "Viewer key (x-api-key)"
sleep 1
settings_type_into_focused "wrong-key-on-purpose"
settings_close_ime
# Test connection probes the form's CURRENT values, no save: the raw
# 401 from the double must render under the button (the "Queue: "
# prefix is the button's result line, not the main screen's Failed
# state, which nothing can have triggered yet). The button sits right
# below Save, on screen once the IME is closed; no scroll needed.
settings_test_and_wait "Queue: HTTP 401"
e2e_screenshot "03-test-connection-raw-error"
echo "e2e: settings: test-connection wrong-key raw-error leg PASS"
# Save persists the wrong values; the state fetch 401s and the raw
# error shows; nothing friendly-reworded. (The result line above pushed
# Save down; scroll it back into view first.)
e2e_scroll_to_text "Save" 12
e2e_tap_text "Save"
e2e_wait_text "HTTP 401" 15
e2e_screenshot "03-wrong-key-raw-error"
echo "e2e: settings: wrong-key raw-error leg PASS"

# Seed the double with its expected key NOW, then reopen the form (the
# values persisted app-private), correct the key, save; the save
# triggers a refetch that now succeeds. The quota probe is NOT part of
# this leg: its key field is empty here, so Test connection reports
# the queue line only.
DQ_SEED '{"sessions": [{"id": "s1", "title": "Settings loaded me", "env": "host-a", "state": "queued", "position": 0, "branch": "t3/settings", "scopes": [], "external": false, "display_section": "queued"}], "target": 3, "enabled": true}'
e2e_tap_desc "Settings"
e2e_wait_text "Queue server URL" 10
settings_replace_field "wrong-key-on-purpose" "e2e-viewer-key"
e2e_tap_text "Save"
e2e_wait_text "Settings loaded me" 20
e2e_screenshot "04-corrected-values-load"
echo "e2e: settings: corrected-values load leg PASS"

# ---- Leg 2c: Test connection OK, both services, via seeded settings -----
# The quota URL field's default is the real api.z.ai endpoint, never
# called from e2e, so this leg seeds the settings FILE with the double's
# quota URL and key (the same SharedPreferences path the form writes)
# and probes the form's values: queue OK and quota OK (35% seeded).
DQ_SEED_QUOTA '{"data": {"level": "max", "limits": [{"type": "TOKENS_LIMIT", "unit": 3, "number": 5, "percentage": 35, "usage": 35, "currentValue": 35, "remaining": 65}]}}'
settings_launch_fresh seed
e2e_wait_text "Settings loaded me" 15
e2e_tap_desc "Settings"
e2e_wait_text "Queue server URL" 10
e2e_scroll_to_text "Test connection" 12
settings_test_and_wait "Queue: OK (1 session)"
settings_test_and_wait "Quota: OK (35% used)"
e2e_screenshot "04b-test-connection-ok"
echo "e2e: settings: test-connection ok leg PASS"

# ---- Leg 3: no quota key, gauge off -------------------------------------
# Seed before the launch: the configured app fetches api/state on cold
# start, and nothing else triggers a refetch in this leg.
DQ_SEED '{"sessions": [{"id": "q1", "title": "Gauge off probe", "env": "host-b", "state": "queued", "position": 0, "branch": "t3/gauge-off", "scopes": [], "external": false, "display_section": "queued"}], "target": 3, "enabled": true}'
DQ_APP_QUOTA_KEY="" settings_launch_fresh seed
e2e_wait_text "Gauge off probe" 15
e2e_wait_text "GLM tokens: -" 10
# No quota request: the unseeded double 500s every quota request and
# the raw error would render in the token bar. Its absence is the proof
# the missing key gates the fetch.
sleep 2
if e2e_text_on_screen "quota not seeded"; then
    echo "e2e: the app fetched the quota without a key" >&2
    exit 1
fi
e2e_screenshot "06-gauge-off"
echo "e2e: settings: gauge-off leg PASS"

echo "e2e: PASS - settings (setup card with no fetch, test-connection raw 401, save raw 401, test-connection ok both services, corrected values load, gauge off without a key)"
