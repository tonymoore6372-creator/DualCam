# Dual Cam Recorder

Records video using the back camera (full screen) and front camera (small,
draggable picture-in-picture window) **at the same time**, and bakes both
into a single output MP4 — wherever you drag the little front-camera window
is exactly where it ends up in the saved video.

## How it works

- **Camera2 concurrent camera API** (`CameraManager.concurrentCameraIds`,
  Android 11 / API 30+) opens the back and front cameras in the same
  session. Not every phone supports this combo — the app checks at runtime
  and tells you if yours doesn't.
- Both camera feeds are streamed into `SurfaceTexture`s and composited with
  **OpenGL ES 2.0**: back camera drawn as a full-screen textured quad, front
  camera drawn as a small quad on top, clipped with `glScissor`, and mirrored
  so it looks natural (like a selfie).
- Dragging the small preview moves it freely; lifting your finger snaps it to
  whichever of the 4 corners is nearest.
- When you hit record, the **exact same composited frame** is also drawn
  into a second EGL surface that's wired to `MediaRecorder`'s input surface
  (`MediaRecorder.VideoSource.SURFACE`), so the recording matches what you
  see live, PiP position included.

## Setting up the project

1. Open the `DualCamRecorder/` folder in Android Studio (Giraffe or newer).
   Android Studio will auto-generate the missing Gradle wrapper jar/scripts
   on first sync — or, if building from the command line / GitHub Actions
   without Android Studio, run once locally:
   ```
   gradle wrapper --gradle-version 8.7
   ```
   and commit the generated `gradlew`, `gradlew.bat`, and
   `gradle/wrapper/gradle-wrapper.jar`.
2. Build and run on a **physical device** running Android 11+. The emulator
   does not support concurrent camera streaming.

## Known limitations / things worth tuning on-device

- **Concurrent camera support varies by phone.** Check `findConcurrentBackFrontPair()` —
  if it returns `null`, that specific device can't stream both cameras at
  once (this is a hardware/HAL limitation, not something software can work
  around).
- Recording resolution is currently hard-coded to 1080px wide in
  `MainActivity.startRecording()` — adjust `width`/`height` there if you want
  something different.
- The front camera is mirrored by default (`mirrorHorizontally = true` in
  `DualCameraGLRenderer.drawScene`) for a natural selfie look; remove that if
  you'd rather it not be mirrored in the saved file.
- PiP size is 17% of the screen width (`pipHalfW` in `DualCameraGLRenderer`) —
  change that constant to make the floating window bigger or smaller.
- This is a from-scratch Camera2 + OpenGL implementation (not CameraX), since
  CameraX doesn't yet have stable public support for true concurrent dual
  camera streaming. Expect to do a bit of on-device debugging — especially
  around orientation on devices that mount the front camera at a different
  rotation than the back one — this is normal for raw Camera2/GL work and
  varies by manufacturer.
