# Elleson Clip v0.2.0 — Android share-to-download

**Share a supported social-video link on Android → choose Elleson Clip → the server retrieves it → Android saves the result to Downloads.** Once configured, you don't need to open the full downloader screen again. This is for public videos you own or have permission to save. There is no DRM, login, paywall, private-account or access-control bypass. Respect platform terms and copyright.

## New in v0.2.0

- **Share → Elleson Clip → background download.** A tiny transparent share receiver hands the link to a foreground service and closes immediately. No full-screen download UI during an ordinary share.
- **Can close the app:** the foreground service submits a job, polls the Python server and queues the finished media in Android's Download Manager, which performs the last transfer independently. Notifications show progress and completion/failure. The Android download notification shows file transfer status.
- **Queue support:** if you share multiple links, the service queues them in one process. Downloads have a 45-minute server-job waiting timeout. An OS force-stop/process crash can interrupt a pending job; re-share to retry.
- **First-run setup:** configure the server address, API key, preferred quality and auto-share behavior, then **Save Server & Quality**. If not configured, sharing a link opens setup with the link prefilled.
- **Manual option:** paste a link and choose **Download Link Now**. Turn off auto-sharing to review links before starting.
- **Link safety:** the share receiver accepts only valid http(s) social-video URLs on supported domains. The app rejects remote HTTP servers and does not forward its API key across HTTP redirects.
- **Android compatibility:** target SDK 34, minimum SDK 26; added a `dataSync` foreground service declaration, notification permission request on Android 13+, and a storage permission request on Android 8/9.

## Project structure

```
Elleson-Clip/
├── android/
│   ├── app/src/main/java/za/co/elleson/clip/
│   │   ├── MainActivity.java              # initial setup, manual downloads, status
│   │   ├── ShareReceiverActivity.java     # tiny Share menu entrypoint
│   │   ├── DownloadService.java           # background server jobs + notifications
│   │   ├── ServerClient.java              # authenticated API calls
│   │   └── ClipLinks.java                 # shared-text URL parsing
│   ├── app/src/main/AndroidManifest.xml
│   └── tests/ClipLinksSelfTest.java        # no SDK needed for this unit test
├── server/
│   ├── main.py                            # FastAPI + yt-dlp jobs
│   ├── start-server-windows.bat            # Windows server launcher
│   ├── Dockerfile, docker-compose.yml     # Linux / VPS alternative
│   └── tests/test_server.py
├── .github/workflows/build-apk.yml        # optional cloud APK build
└── README.md
```

## Quick setup: Windows server on your PC

1. Install **Python 3.11+** and **FFmpeg** and make sure the commands `python` or `py`, and `ffmpeg`, work in Windows Command Prompt. `winget install --id Gyan.FFmpeg` may be available as an FFmpeg install option.
2. Run **`server/start-server-windows.bat`**. This creates a virtual environment, installs Python dependencies and generates your unique server API key on first use.
3. Copy the generated `ELLESON_API_KEY` (the characters after `=`).
4. On your PC, run `ipconfig` and find the IPv4 address of the network interface connected to your router, e.g. `192.168.1.50`. Keep the phone and PC connected to the same network.
5. In the Android app, set **Server Address** to `http://192.168.1.50:8000` (replace with your actual address) and paste the API key. Don't use `localhost` on the phone to reference your PC. Allow Python in Windows Firewall only on your trusted private network.
6. To test the server, visit `http://YOUR_PC_IP:8000/health` in your phone's web browser. It should return JSON with `"ok":true`.
7. Choose quality (360p / 720p / 1080p), leave **Auto-download when I share a link** enabled, tap **SAVE SERVER & QUALITY** and allow notification permission if asked.

## Use from Android

1. Find a public YouTube, Facebook or Instagram video you have permission to save.
2. Tap its **Share** action and choose **Elleson Clip** from the Android Sharesheet. Some apps expose a separate **Copy link** action instead; copy the link and paste it into Elleson Clip if it doesn't appear in Share.
3. The share dialog closes and Elleson Clip shows a brief **download queued** message. The foreground notification reflects the server job's progress. You can return to the original app.
4. Once the server is ready, the phone's **Download Manager** saves the media into its **Downloads** directory. Wait for Android's download-complete notification before assuming the phone transfer finished.

If **Auto-download** is off or no server is saved, sharing opens the full Elleson Clip screen with the URL prefilled. Configure settings or tap **Download Link Now**.

## Build the Android APK

The ZIP contains **Android source code, not a precompiled APK**. Android Gradle Plugin 8.7.3 / Gradle 8.9 / Java 17 / compile SDK 35 are configured.

- **Android Studio:** open the `android/` project, install Android SDK 35 and JDK 17, sync and build/run `app`. This project doesn't include the Gradle wrapper JAR or scripts; if needed, copy `gradlew`, `gradlew.bat`, and `gradle/wrapper/gradle-wrapper.jar` from a new Android Studio project using Gradle 8.9, or use an existing Gradle 8.9 installation.
- **GitHub Actions:** upload project contents to a repository, go to **Actions → Build Android APK → Run workflow**, then download artifact `Elleson-Clip-debug-apk` and install `app-debug.apk`. The workflow downloads Android SDK/Gradle and builds a debug version; it has not been run here.

On Android 8/9, allow file storage access at first launch. On Android 13+ allow notifications for easier progress visibility (a foreground transfer can still run if notification permission is denied, but progress visibility will be limited).

## Running on a VPS / Linux with Docker

```bash
cd server
cp .env.example .env
python3 -c 'import secrets; print(secrets.token_urlsafe(32))'
# Edit .env and insert generated 24+ character ELLESON_API_KEY
mkdir -p downloads
docker compose up --build -d
```

Without Docker, install FFmpeg and run:

```bash
cd server
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
# Edit ELLESON_API_KEY in .env
uvicorn main:app --host 0.0.0.0 --port 8000
```

For access outside your Wi-Fi network, serve the API over **HTTPS** through an appropriately configured reverse proxy or Cloudflare Tunnel. Example with Cloudflared on the server machine:

```bash
cloudflared tunnel --url http://localhost:8000
```

Paste the generated `https://....trycloudflare.com` URL into Elleson Clip. This public URL changes when a temporary tunnel restarts. **Do not publish port 8000 publicly without authentication, rate limits and suitable access controls.** The Python backend checks an API key; never put that key in screenshots or source control.

## API

- `GET /health` — server health check
- `POST /api/jobs` — authenticated JSON `{"url": "https://...", "quality": 720}`
- `GET /api/jobs/{job_id}` — progress/status
- `GET /api/jobs/{job_id}/download` — authenticated download stream

The API key is sent using `X-API-Key` on each authenticated endpoint. Server-side files expire one hour after job completion; cleanup is triggered by subsequent requests. The server uses yt-dlp and FFmpeg, so supported sites and video formats can change as those sites change.

## Limits / important notes

- Supported by design: **publicly accessible** YouTube, Facebook and Instagram videos for which you have download rights. Restricted/private/DRM-protected content is not supported. Some otherwise-public video links may fail as extractors or platform policies change. Keep yt-dlp current with `pip install -U yt-dlp`.
- Each file has a **500 MB** server limit. Video quality choices are *upper bounds*, not guaranteed availability. The server may fall back to an available format.
- Processing occurs on your own server; the completed video must still transfer from the server to the phone and consume network data. The server must remain running while processing; it doesn't need to stay on after Android has finished transferring the video.
- When the phone exits the full activity, a foreground service continues. A forced stop, device shutdown, service timeout, Android battery restrictions or network loss can interrupt it. On Android 15+, `dataSync` foreground services have additional duration quotas. This is not a guaranteed permanently running background agent.
- The initial Android project has **no real video platform end-to-end test or on-device APK build here**. Server endpoint tests and the pure Java link parser were exercised; test the complete share flow on your device after building.
- This is a personal-use/single-user starter: the server keeps jobs in memory (restart loses jobs), serves up to 2 worker threads with at most 4 active/queued jobs, and has no long-term history or durable queue. For internet exposure add server logging, rate limits, disk space management and egress controls.
- The server API key is saved in Android's app-private preferences; don't reuse a password from another service. API keys aren't encrypted with hardware-backed keys in this starter. No account/login page is used.

## Run local tests

```bash
cd server
python -m pytest -q tests
```

python -m pytest -q tests

The server tests mock video downloads and do not query YouTube, Facebook or Instagram.

For the Android link parser, if Java 17 is installed:

```bash
cd android
mkdir -p out
javac -d out app/src/main/java/za/co/elleson/clip/ClipLinks.java tests/ClipLinksSelfTest.java
java -cp out ClipLinksSelfTest
```

These parser tests don't require the Android SDK and test only link acceptance/extraction, not the full Android service lifecycle.
