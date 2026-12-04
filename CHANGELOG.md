# Changelog

## 0.2.0 — Share straight to background download

- Added `ShareReceiverActivity`: closes without displaying the downloader page on a configured app.
- Added `DownloadService`: user-triggered, Android dataSync foreground service polls the Python server outside the activity lifecycle.
- Added foreground progress and failure notifications and handoff to Android Download Manager.
- Added a dedicated settings Save button and persisted quality setting.
- Added share-text link validation, remote HTTPS requirement and server JSON redirect protection.
- Added API 33+ notification permission request and Android 8/9 storage permission handling.
- Added standalone Java parser regression tests.
- Retained the Python API so v0.1 servers work with the v0.2 app.

## 0.1.0 — Starter

- Android share-target activity and manual UI.
- FastAPI server with authentication, yt-dlp extraction, 500 MB video cap and temporary files.
- Windows server launcher and optional Docker setup.
