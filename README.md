# CarLens

An Android app that keeps reading your screen, spots cars, and floats an estimated price tag over each one. Every car it recognises goes into a **garage** with a thumbnail, like the WAiNK scanner in GTA 6.

It reads the screen itself, so it works over the phone's camera app, a video, a photo, or a game (a racing game's car screen, say). It is not limited to clips.

> **Status: not yet run on a phone.** The core logic has unit tests that pass. The Android layer (screen capture, overlay, notification, API call) was written without an Android SDK to compile or run it, so expect to fix a few things on first build. See [What is untested](#what-is-untested).

## How it works

1. You tap **Start**. Android asks permission to capture the whole screen, then CarLens shows a persistent notification (with **Pause** and **Stop**).
2. Every quarter second it takes a tiny brightness fingerprint of the screen. That costs nothing.
3. When the screen has changed since the last scan, nothing is already being scanned, the minimum gap has passed and the scan cap is not reached, it grabs one frame (about 1280 px on the long side), hides its own tags for ~0.2 s so the model cannot read them, and sends the frame to Claude with your API key.
4. Claude replies with JSON: a box, make, model, years, price estimate and confidence for each car. Tags are drawn at those boxes. Cars with confidence 0.5 or more go into the garage.
5. If the screen changes a lot, the old tags are removed because they no longer line up.

Prices are **Claude's estimate of a typical US used price** (a Kelley Blue Book style fair purchase price), not a live Kelley Blue Book lookup. Treat them as ballpark figures.

## Build it (no Android Studio needed)

1. Create an empty GitHub repository and upload this folder (or push it).
2. Open the **Actions** tab. The workflow `Android build` runs the unit tests and builds the APK. Run it manually with **Run workflow** if it has not started.
3. When it finishes, open the repository's **Releases** page, find the `latest` release and download `CarLens-debug.apk` straight onto your phone. Every successful build on `main` replaces it. (The same APK is also a `carlens-debug` artifact on the run itself.)
4. On the phone, allow installing from your browser or file manager when asked, then install.

Each CI run signs the debug APK with a fresh debug key, so installing a newer build over an older one fails with a signature mismatch. Uninstall the old one first (your garage is deleted with it).

## First run

1. Paste your Claude API key and tap **Save key**. It is stored encrypted with the Android Keystore and only ever sent to `api.anthropic.com`. Create a key in the Claude Console. Do not share it.
2. Pick a model, the minimum gap between scans and a scan cap. Defaults: Haiku 5.5, every 3 s at most, stop after 150 scans.
3. Tick the box confirming you understand screenshots are sent to Anthropic, then tap **Start scanning**.
4. Allow **Display over other apps** (opens Android settings; come back and tap Start again), allow notifications, and accept the screen-capture prompt (choose to share the entire screen).
5. Open your camera, a video or a game. Tags appear 1 to 3 seconds after the car is on screen.

## Cost

You pay per scan through your own API account. List prices at the time of writing: Haiku 5.5 is $0.10 per million input tokens and $0.50 per million output tokens; Sonnet 5.5 is $2 and $10. A scan is one image plus the prompt, roughly 1,500 input tokens and a few hundred output tokens (my estimate, not a measurement). That works out to a few hundredths of a cent per scan on Haiku and a bit over half a cent on Sonnet, so the default 150-scan cap is a few cents on Haiku and about a dollar on Sonnet. Check the real numbers in the Console after a first session.

## Privacy and safety

- While scanning, **everything visible on the screen is sent to Anthropic**, including messages, passwords or banking if they are showing. Scan only while a camera, video or game is on screen, and use **Pause** or **Stop** in the notification otherwise.
- Scanning stops when the screen turns off.
- The prompt tells the model not to read licence plates or identify people. Only the garage (text and small car thumbnails) is stored on the phone. Backups are off.
- The app only identifies cars. Prices are estimates and are not advice.

## Limits worth knowing

- **Tags lag.** A scan takes about 1 to 3 seconds, so tags land where the car *was*. This works well for parked cars, a held-still camera, photos and game screens, and badly for fast traffic. A live-tracking version would need an on-device detector.
- Apps that block screen capture (many video and banking apps) show up black, so nothing is found there.
- Image quality matters. Small, blurry or night-time cars are skipped or guessed. Haiku is cheaper, Sonnet is more accurate.
- Rotating the phone is handled on a best-effort basis; if it misbehaves, Stop and Start again.

## What is untested

Written and unit-tested here: reply parsing, the garage book (new, repeat sightings, better sighting replaces details, JSON round trip), scan throttling and backoff, change detection, price and year formatting, tag layout and thumbnail cropping.

Written but never compiled or run on a device: everything under `app/`. In particular, check these first:

- the build itself (`./gradlew :app:assembleDebug`);
- that tags line up with cars (the overlay window and the captured frame are assumed to cover the same full-screen area);
- that the API call succeeds (headers: `anthropic-version: 2026-10-21`, `x-api-key`, falling back to `Authorization: Bearer` on a 401);
- the hide-tags-then-grab timing;
- rotation handling.

## Tuning

- `ScanService.CAPTURE_LONG_SIDE` (1280): image size. Bigger reads small cars better and costs more.
- `ScanPolicy` defaults in `core/.../Scanning.kt`: `changeThreshold` (0.08) is how much of the screen must change to justify another scan; `staleThreshold` (0.35) is when old tags are dropped.
- `core/.../Prompt.kt`: the prompt sent with every frame.
- `GarageBook.MIN_CONF` (0.5): confidence needed to enter the garage. `ENCOUNTER_GAP_MS` (20 s): how long before the same car counts as a new sighting.

## Layout

```
core/   pure Kotlin, no dependencies, unit-tested: prompt, parser, garage, throttling, layout
app/    Android: MainActivity, ScanService (MediaProjection + overlay), ScreenCapturer,
        TagOverlayView, ClaudeClient, SecureStore, GarageStore
```

Run the tests with `./gradlew :core:test`.
