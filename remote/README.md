# Evara — Remote Loading Video

This folder is the launcher's optional **remote media store**. Files here are
served over GitHub Raw — nothing inside `remote/` is compiled into the APK, so
the APK size never changes when these files change.

The loading video is disabled by default. The launcher always works without it
and falls back to the classic loading stage if the network, download or decoder
fails.

## Files

| File | Purpose |
|---|---|
| `config.json` | Remote switchboard. Fetched only when this optional feature is enabled. |
| `loading.mp4` | Optional loading-screen video (H.264 + AAC, MP4, faststart). |

## config.json format

```json
{
  "loadingVideo": {
    "enabled": true,
    "url": "https://raw.githubusercontent.com/KaszLaT/Evara-Launcher/main/remote/loading.mp4"
  }
}
```

- `enabled: false` → the launcher uses its normal loading screen.
- `enabled: true` + the user selected the video loading screen in
  *Settings → Launcher Settings → Loading Screen* → the video plays until the
  game window renders its first frame.

## Updating the video — no APK release needed

1. Replace `remote/loading.mp4` (keep the same filename, or change `url` in
   `config.json` accordingly).
2. Commit + push to `main`. GitHub Raw reflects it within a few minutes.
3. On the next launcher start the config refresh probes the remote file
   (ETag / Last-Modified / size). If it changed, the new video is downloaded
   to a temporary in-app cache and plays from then on.

## Video spec

- Container: **MP4** (`ftyp` isom/mp42 — not MKV/WebM)
- Video codec: **H.264 (AVC)**, baseline/main/high profile
- Audio: **AAC** (playback is muted by design)
- Recommended: 720p or 1080p, 30 FPS, short loop (< ~15 s), ≤ ~10 MB
- **faststart required**: moov atom must sit before mdat
  (`ffmpeg -movflags +faststart`) or progressive streaming stalls on some
  devices.

## Fail-safes

No internet, config download failure, video stream/download failure, decode
error or a 7 s stall watchdog → the launcher automatically falls back to the
classic loading stage. The launcher never crashes because of this folder.

## Cache rules

- Exactly one throwaway copy lives in the app cache dir, keyed by URL.
- Same URL + unchanged remote file → instant local playback, zero re-download.
- Changed URL, or the file replaced at the same URL → re-fetched automatically
  on the next launcher start.
- The OS may evict the cache at any time; the launcher then streams the live
  URL again.
