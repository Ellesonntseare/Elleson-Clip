package za.co.elleson.clip;

import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Performs the server handshake and polling outside the activity lifecycle. */
public final class DownloadService extends Service {
    private static final String CHANNEL = "elleson_clip_transfers";
    private static final int ONGOING_NOTIFICATION = 1101;
    private static final int MAX_POLL_MINUTES = 45;
    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private NotificationManager notifications;

    public static void enqueue(Context ctx, String link) {
        Intent intent = new Intent(ctx, DownloadService.class);
        intent.putExtra("url", link);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
        else ctx.startService(intent);
    }

    @Override public void onCreate() {
        super.onCreate();
        notifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Elleson Clip downloads",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Progress of videos sent to your server");
            if (notifications != null) notifications.createNotificationChannel(channel);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String link = intent == null ? "" : intent.getStringExtra("url");
        // Android requires promotion to a foreground service promptly after startForegroundService().
        Notification foreground = notification("Elleson Clip", "Preparing download…", 0, true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ONGOING_NOTIFICATION, foreground, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ONGOING_NOTIFICATION, foreground);
        }
        queue.execute(() -> {
            try {
                handle(link);
            } catch (Exception error) {
                String reason = error.getMessage() == null ? "Unknown error" : error.getMessage();
                if (reason.length() > 130) reason = reason.substring(0, 130);
                publish("Failed: " + reason, -1);
                resultNotification("Download failed", reason);
            } finally {
                // Only the most recent startId is allowed to stop the service; queued shares survive.
                stopSelfResult(startId);
            }
        });
        return START_NOT_STICKY;
    }

    private void handle(String link) throws Exception {
        if (link == null || !ClipLinks.isSupported(link)) throw new Exception("Unsupported video URL");
        SharedPreferences settings = ServerClient.prefs(this);
        String server = ServerClient.canonicalServer(settings.getString("server", ""));
        String key = settings.getString("key", "");
        String configError = ServerClient.configError(server, key);
        if (configError != null) throw new Exception(configError);
        int quality = settings.getInt("quality", 720);
        if (quality != 360 && quality != 720 && quality != 1080) quality = 720;

        publish("Submitting " + quality + "p video to server…", 0);
        JSONObject payload = new JSONObject();
        payload.put("url", link);
        payload.put("quality", quality);
        JSONObject created = ServerClient.request(server, key, "POST", "/api/jobs", payload);
        String id = created.getString("id");
        long deadline = SystemClock.elapsedRealtime() + MAX_POLL_MINUTES * 60_000L;
        int previousProgress = -1;
        String previousStatus = "";
        while (SystemClock.elapsedRealtime() < deadline && !Thread.currentThread().isInterrupted()) {
            JSONObject job = ServerClient.request(server, key, "GET", "/api/jobs/" + id, null);
            String status = job.optString("status", "queued");
            int progress = Math.max(0, Math.min(100, job.optInt("progress", 0)));
            if ("ready".equals(status)) {
                String filename = safeFilename(job.optString("filename", "video.mp4"));
                long dmId = enqueueAndroidDownload(server, key, id, filename);
                settings.edit().putLong("last_download_id", dmId).apply();
                publish("Android Download Manager is saving " + filename, 100);
                resultNotification("Transfer to phone started", "See Android Downloads for the file.");
                return;
            }
            if ("failed".equals(status)) {
                throw new Exception(job.optString("error", "Server could not retrieve this video"));
            }
            if (!status.equals(previousStatus) || progress != previousProgress) {
                publish("Server: " + status + " (" + progress + "%)", progress);
                previousStatus = status;
                previousProgress = progress;
            }
            Thread.sleep(1800);
        }
        throw new Exception("Timed out waiting for the server. Try sharing again.");
    }

    private long enqueueAndroidDownload(String server, String key, String id, String filename) {
        DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) throw new IllegalStateException("Android Download Manager unavailable");
        DownloadManager.Request request = new DownloadManager.Request(
                Uri.parse(server + "/api/jobs/" + id + "/download"));
        request.addRequestHeader("X-API-Key", key);
        request.setTitle(filename);
        request.setDescription("Saved by Elleson Clip");
        request.setMimeType(filename.toLowerCase(java.util.Locale.ROOT).endsWith(".webm")
                ? "video/webm" : "video/mp4");
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                "EllesonClip-" + System.currentTimeMillis() + "-" + filename);
        return manager.enqueue(request);
    }

    static String safeFilename(String name) {
        String value = name.replaceAll("[^a-zA-Z0-9._ -]", "_").replaceAll("^[. ]+", "");
        if (value.isEmpty()) value = "video.mp4";
        return value.substring(0, Math.min(value.length(), 100));
    }

    private void publish(String message, int progress) {
        ServerClient.prefs(this).edit()
                .putString("last_status", message)
                .putInt("last_progress", progress)
                .apply();
        if (notifications != null) {
            try {
                notifications.notify(ONGOING_NOTIFICATION, notification("Elleson Clip", message, progress, true));
            } catch (SecurityException notificationsDisabled) {
                // The foreground transfer can continue without app-level notification permission.
            }
        }
    }

    private Notification notification(String title, String message, int progress, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent click = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(click)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setPriority(Notification.PRIORITY_LOW);
        if (Build.VERSION.SDK_INT >= 26) builder.setChannelId(CHANNEL);
        if (progress >= 0 && progress < 100) builder.setProgress(100, progress, false);
        return builder.build();
    }

    private void resultNotification(String title, String detail) {
        if (notifications == null) return;
        int resultId = (int) (SystemClock.elapsedRealtime() % 100000) + 2000;
        Notification.Builder builder = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(detail)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_DEFAULT);
        if (Build.VERSION.SDK_INT >= 26) builder.setChannelId(CHANNEL);
        try {
            notifications.notify(resultId, builder.build());
        } catch (SecurityException notificationsDisabled) {
            // Android Download Manager has its own completion notification.
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        queue.shutdownNow();
        super.onDestroy();
    }
}
