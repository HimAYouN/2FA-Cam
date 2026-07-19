# Football Cam

A minimal Android camera app for recording sideline sports clips.

## What it does
1. Tap **REC** — starts recording (rear camera, with audio).
2. Tap **STOP** — ends the recording.
3. A dialog pops up: **"Save this clip?"** with **Yes** / **No**.
   - **Yes** — the clip stays in `Movies/FootballCam` (already written via `MediaStore`, so nothing extra happens).
   - **No** — the clip is deleted immediately via `contentResolver.delete()`. No trip to the gallery needed.

That's the entire feature set, matching what you described: start, stop, keep-or-toss.

## How to open it
1. Install [Android Studio](https://developer.android.com/studio).
2. Choose **Open** and point it at this `FootballCamApp` folder (the one containing `settings.gradle.kts`).
3. Let Gradle sync — it will pull in CameraX automatically.
4. Run on a physical device (the emulator's virtual camera works but is a poor test for real recording).
5. Grant camera + microphone permissions when prompted.

## Project layout
```
FootballCamApp/
├── build.gradle.kts              # top-level plugins
├── settings.gradle.kts
└── app/
    ├── build.gradle.kts          # CameraX dependencies
    └── src/main/
        ├── AndroidManifest.xml   # camera/mic permissions
        ├── java/com/example/footballcam/MainActivity.kt
        └── res/layout/activity_main.xml
```

## Where clips are saved
`Movies/FootballCam` on the device (visible in the Gallery/Photos app and Files app), via
`MediaStore.Video.Media.EXTERNAL_CONTENT_URI`. No manual file path handling or storage
permission dance needed on Android 10+ (scoped storage handles it).

## Easy extensions if you want them later
- **Front/back camera switch** — swap `CameraSelector.DEFAULT_BACK_CAMERA` for a toggle.
- **Elapsed-time counter** — the `timerText` view is already wired up and shown while
  recording; just update its text on a periodic tick from `VideoRecordEvent.Status`.
- **Auto-delete after N seconds if no answer** — start a `Handler.postDelayed` when the
  dialog shows and call `deleteClip()` if the user hasn't answered (useful mid-game when
  you don't want to fumble with a dialog).
- **Rename the clip before saving** — add an `EditText` to the dialog and update
  `DISPLAY_NAME` via `contentResolver.update()` before dismissing.
- **Pre-roll buffer** (always record the last ~10s before you hit the button) — this is a
  bigger change (continuous circular buffer) similar to apps like "Instant Replay Camera
  Recorder" — let me know if you want this and I can build it out.

## Known rough edges (intentionally left simple, given your "that it" spec)
- No zoom/flash/exposure controls.
- Portrait-only.
- Single camera source (back camera) — no switching UI yet.
- No settings screen — quality falls back FHD → HD → SD depending on device support.
