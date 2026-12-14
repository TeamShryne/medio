# Medio

A clean, fast YouTube Music client for Android, built on
**medio-core** (github.com/TeamShryne/medio-core) for everything
catalog/library — Go doing the metadata, Kotlin doing the experience.

## Features

- **Full catalog**: Home (+chips), Explore, New releases, Charts (all
  countries), Moods & genres, Podcasts + episode pages with chapters
- **Search**: suggestions, all scopes (Songs/Videos/Albums/Artists/
  Playlists/Profiles/Episodes/Podcasts), paging
- **Playback**: Media3 ExoPlayer + MediaSessionService (system media
  notification on every device), NewPipeExtractor stream resolution
  (best-audio by default, data-saver cap in settings), downloaded-file
  playback, radio/automix extension, queue (next/add/remove/reorder)
- **Equalizer**: 5-band parametric EQ audio processor with presets
  (Bass/Treble/Vocal/Rock/Jazz/Classical/Electronic/Loudness/Late
  Night), preamp, persisted custom setting
- **Sleep timer**: minutes (with 30s fade-out), end-of-track, or
  end-of-queue; persisted deadline + exact-alarm backstop so it
  survives process death
- **Stats**: reliable play counting (≥30s or ≥50% of track) and
  playtime from 5-second segments flushed continuously — week/month/
  all-time, top artists/tracks, weekday chart
- **Downloads**: resumable OkHttp downloads with foreground-service
  progress, Wi-Fi-only mode, offline playback
- **Library sync, done properly**: local-first Room library
  (device likes/playlists work offline forever); on login, remote
  library mirrors in *alongside* local rows (`On this device`
  sections), local likes upload only with explicit consent, local
  playlists upload only if enabled, offline changes queue and replay
- **Caching everywhere**: Room response cache (stale-while-revalidate,
  per-type TTLs, byte budgets, LRU eviction), Coil image cache,
  stream-URL cache, screen state survives navigation; pull-to-refresh
  on every list; cache fully manageable in Settings → Cache & data
- **Images per place**: Data saver / Balanced / Best experience modes
  with per-surface target widths (list, queue, cards, heroes, player)
- **Settings**: appearance (theme/AMOLED/dynamic color/accents),
  playback, audio/EQ, cache & data, images, downloads, sync/account,
  stats, about
- **Login**: in-app WebView sign-in that captures cookies, or paste a
  Cookie header / cookies.txt

## Building

CI builds the APK (and downloads `medio.aar` from the medio-core
release — the AAR is **never committed**):

```bash
scripts/fetch-aar.sh          # local: fetch the AAR once
gradle :app:assembleDebug     # or just push and let CI do it
```

Requires JDK 17 + Android SDK 34. Stack: Kotlin, Compose Material3,
Media3, Room, Hilt, Coil, OkHttp, NewPipeExtractor.
