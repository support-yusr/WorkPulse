# WorkPulse — setup on a Samsung (SM-A075F / One UI)

Samsung's battery management is the main reason collection stops overnight. After
installing WorkPulse 1.0.4, do **all** of the steps below on the phone. Steps 3–5
are the Samsung-specific ones that actually keep it alive.

## 1. Install / update the app
- Install `WorkPulse-1.0.4.apk` (updates in place over 1.0.3 — data is kept).
- If a sideload warning appears, allow installs from this source.

## 2. Open the app and grant Usage Access (required)
- Open WorkPulse and complete onboarding.
- When prompted, grant **Usage Access**:
  Settings → Apps → (⋮ or "Special access") → **Usage access** → **WorkPulse** → **Allow**.
- Onboarding will not finish until this is granted. If the app ever shows a red
  **"Monitoring is off"** banner, tap it and grant Usage Access again.

## 3. Allow unrestricted battery
On the onboarding **"Keep it recording"** card tap **Allow unrestricted battery**,
or set it manually:
- Settings → Apps → **WorkPulse** → **Battery** → **Unrestricted**.

## 4. Stop Samsung from putting it to sleep
This is the step that most often fixes the "stops after a few hours" problem.
- Settings → **Battery** (or "Battery and device care" → **Battery**) → **Background usage limits**.
- Turn **off** "Put unused apps to sleep" if you can, OR:
  - Open **Deep sleeping apps** → make sure **WorkPulse is NOT listed** (remove it if it is).
  - Open **Sleeping apps** → make sure **WorkPulse is NOT listed** (remove it if it is).
  - Open **Never sleeping apps** → **Add** → select **WorkPulse**.

## 5. Allow auto-start / background activity
- On the "Keep it recording" card tap **Open auto-start settings**, or:
  - Settings → Apps → **WorkPulse** → **Battery** → make sure background activity is allowed.
- If the phone has an "Auto start" / "Autostart" toggle for the app, turn it **on**.

## 6. Keep notifications on
- Leave the **"WorkPulse monitoring is on"** notification enabled. It is the running
  foreground service — if you block its notification channel, Android can stop the service.
- Settings → Apps → WorkPulse → **Notifications** → keep **Reports/Monitoring** channel **on**.

## 7. Confirm it's working
- The persistent **"WorkPulse monitoring is on"** notification should be visible.
- No red banner in the app.
- Data should appear on the server within ~15 minutes.

## Why these steps
WorkPulse 1.0.4 runs a foreground service and requests a battery-optimization
exemption, which handles most phones. Samsung adds extra layers ("sleeping apps",
"deep sleeping apps", background usage limits) that the app cannot change on its own,
so steps 3–5 must be set once by hand. A reboot keeps these settings; the app
re-starts its service automatically after a reboot.
