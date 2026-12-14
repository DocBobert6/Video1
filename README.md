# Video 1

Android TV 90s CRT player. Build 1: OSD shell, library/USB browsing,
Media3 playback with Jellyfin FFmpeg audio decoding, diagnostics.
The CRT shader chain arrives in Build 2. 1080p only for now.

- Package: `app.video1.tv`, minSdk 31, targetSdk 34
- Media3 1.11.1 pinned; Jellyfin `media3-ffmpeg-decoder` 1.9.0+1
  (latest published; ships armeabi-v7a; Jellyfin's own app pairs it
  with Media3 1.11.1)
- No IPTV, by design. Local/USB files and direct file URLs only.
- Licence: GPL-3.0 (see LICENSE). Font: VT323, SIL OFL 1.1
  (see OFL-VT323.txt and NOTICE).
