<p align="center">
  <img src="https://raw.githubusercontent.com/ceejvfx/wake/main/banner.png" alt="Wake by CJVFX — Wake up at your stop" width="100%">
</p>

<h1 align="center">Wake by CJVFX</h1>

<p align="center"><b>Wake up at your stop.</b></p>

Save your stop once, start a trip, and sleep. Wake by CJVFX watches
GPS quietly in the background and wakes you when you are close —
perfect for jeepney, bus, and train rides, and for anyone who has
ever slept past their stop.

## Download

**[Download Wake.apk](https://github.com/ceejvfx/ceejvfx-apps/releases/download/wake-v0.27/Wake.apk)** · v0.27 · Android 8.0+

Or get it free in the **CJ Hub** — the home of every CJVFX
app: https://github.com/ceejvfx/ceejvfx-apps

Lightweight, English, made for everyone — no root needed, works
on low-end phones.

## What's new in 0.27

In-app **Report a problem** (Settings → About): write what happened, optionally attach a screenshot, and your own email app opens addressed to the developer with the app/version/device/Android details filled in — you review everything and only you press Send. No account, no server. Offline is fine: drafts auto-save and a queued copy stays on your phone until you clear it; Share works as a fallback.

## What's new in 0.26

Help, guide and what's-new dialogs scroll inside the dialog
(capped at 60% of the screen) with the Close button always
visible, so long text can no longer push it off-screen. Back
or a tap outside closes dialogs; the Save place form scrolls
on small screens too.

## What's new in 0.25

Back stays inside Wake: from Trip, History or Settings, Back
returns to Places; the full-screen map and dialogs close
first and Back never cancels a running trip; only on Places
does Back leave, after a second press ("Press back again to
exit"). The wake alarm screen ignores Back, so a half-asleep
press cannot dismiss it. Predictive back on Android 13+.

## What's new in 0.24

Less scrolling, help in one place: compact Places / Trip /
History, place and route actions side by side, Saved routes
and Weather as expandable sections, and Settings grouped into
expandable Wake alert / Trip / Map / Offline maps /
Appearance / About. All instructions now live inside the
**Help button** (Places and Settings) instead of spread
across the main screens; the first-run guide still shows once.

## Features

- **Save your stop three ways** — your current GPS location, a pin
  dropped on the map, or search by name (OpenStreetMap)
- **Wake radius per place** — 300 m / 500 m / 1 km presets, or any
  radius from 100 m to 5 km
- **C2 standing on the road at your stop**, holding a flag, marks
  your destination on the trip map
- **Navigation view + floating window** — heading-up
  (road ahead always up, rider in the lower third, zoom
  adapts to speed and the next turn) with a big violet
  turn banner (arrow, distance, street, "then" chip),
  bottom ETA bar, thick route line with the traveled part
  dimmed, speed chip, compass and voice toggle — in the
  square picture-in-picture floating window, full-screen
  map and trip map. Settings can switch back to North-up;
  everything works offline from the cached route
- **Trip map + full-screen tappable map** — live position, speed,
  ETA, distance and a "Getting close" progress bar
- **Real road route** — a violet line follows the actual roads
  (OSRM routing) when online, with a **turn-by-turn next-turn
  banner, a steps list, and optional voice guidance** (off by
  default), plus automatic reroute if you leave the route. Honest
  note: it is a *driving-profile* guide, so a jeepney or bus may
  take a slightly different road
- **Offline maps** — download map tiles around a saved place or
  your current area (zooms 13–17, up to 3 km), or a whole
  **Philippine region pack** in Settings (NCR, CAR, Regions
  I–XIII, BARMM; NCR to street-level zoom 17, other regions to
  zoom 13–14). Tile count, size, and time estimates are shown
  before you confirm, with progress, cancel/resume, and storage
  management. Packs download on demand — they are never bundled
  in the APK. Offline, a trip reuses the *cached*
  route for that stop (labelled cached) or honestly falls back
  to a dashed "straight guide (offline)"
- **Your GPS update interval** — Auto (adaptive, default) or
  fixed 1 / 3 / 5 / 10 / 30 seconds in Settings, with a battery
  note per choice; offline navigation follows the cached route
  at your chosen interval, and near your stop the app always
  checks often so you never sleep through it
- **Battery-friendly adaptive GPS** — rare checks when you are
  far, frequent checks when you are near, so a long ride does not
  drain your phone; once a place is saved, the wake alarm itself
  needs no internet
- **Missed-stop rescue** — if you pass your stop and keep moving
  away, a stronger "You passed your stop!" alarm tells you to get
  off at the next safe stop
- **Wake alert your way** — Vibration only, Sound only, or Both
  (Settings), two built-in chimes with a gentle volume ramp, or
  **your own custom wake sound** from your phone (with preview,
  reset, and automatic fallback if the file is gone)
- **Full-screen wake screen** over the lock screen, with
  "I'm awake" and "Snooze 2 minutes", plus a gentle
  "Getting close" early warning
- **Auto-start options (off by default)** — a Quick Settings tile
  for one-tap trips to your last place, and an opt-in watch that
  auto-starts a trip when you seem to be riding
- **Jeepney / Bus ride modes** — honest approximation: the road
  line may differ from your ride's route, and the ETA is a range
  from your real closing speed (stops not counted, no fake
  traffic data)
- **Saved routes** — keep a road route on the phone and reuse
  it fully offline
- **Weather at your stop** — Open-Meteo, online-only, fetched
  only when you tap and cached after; trips never need it
- **Trip history and stats** — past rides at a glance
- **Light / Dark / Automatic theme**, accent colors, haptic
  taps and animations (each can be turned off)
- **Friendly first run and Help** — a short dismissible guide (re-openable in Settings → Help, including the phone Alarm vibration setting to check), a one-tap Start trip button for your last place, empty screens that explain what goes there with the next tap, and Help topics for the alarm, offline use, permissions in plain words, and vibration / sound fixes
- **What's new** after an update, and a copyable crash report
  if Wake ever crashes (saved on the phone only, never sent)

**Works offline — online just makes it better. Online: fresher
maps, weather, updates.**

## How it works

1. **Save your stop.** Add a place from your current location,
   drop a pin on the map, or search for it by name. Pick how
   close you want to be when the alarm goes off — 500 m is a
   good default.
2. **Start a trip** to that place before you ride (or use the
   Quick Settings tile).
3. **Sleep.** Wake by CJVFX checks your GPS in the background —
   rarely while you are far away, more often as you get close,
   to save battery.
4. **Wake up at your stop.** Inside your wake radius, the
   full-screen alert fires over your lock screen. Tap
   "I'm awake", or snooze for 2 more minutes if your stop is
   still a little further.

## Privacy

- **No account, no tracking, no ads.** Your saved places and trip
  history stay on your phone.
- **The wake alarm is offline.** GPS positioning happens
  on-device; your location is never uploaded anywhere.
- **OpenStreetMap / OSRM** are used only when you search for a
  place by name, load or download map tiles, or fetch the road
  route — the same way any map app would.
- **Open-Meteo weather** is fetched only when you tap Check
  weather, sending your stop's coordinates; the result is
  cached on the phone. Nothing weather-related runs in the
  background.
- Saved places, trips, saved routes and crash reports never
  leave the device, except a crash report you choose to
  share.

## About

Wake by CJVFX is part of the CJVFX app family — lightweight,
English, Android 8.0+, built for everyone, root or no root.
Find the whole family in the CJ Hub:
https://github.com/ceejvfx/ceejvfx-apps

Made by Carl Justine Dagohoy / CJVFX
