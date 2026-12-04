package za.co.elleson.clip;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

/** Configuration and manual-download screen; share targets bypass this activity. */
public final class MainActivity extends Activity {
    private static final int[] QUALITY = {360, 720, 1080};
    private EditText serverField, keyField, urlField;
    private Spinner qualitySpinner;
    private CheckBox autoShareCheck;
    private ProgressBar progress;
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            SharedPreferences saved = ServerClient.prefs(MainActivity.this);
            status.setText(saved.getString("last_status", "Ready. Share a video link to start."));
            int percent = saved.getInt("last_progress", -1);
            progress.setVisibility(percent < 0 ? View.INVISIBLE : View.VISIBLE);
            progress.setProgress(Math.max(0, percent));
            handler.postDelayed(this, 1300);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        serverField = findViewById(R.id.serverField);
        keyField = findViewById(R.id.keyField);
        urlField = findViewById(R.id.urlField);
        qualitySpinner = findViewById(R.id.qualitySpinner);
        autoShareCheck = findViewById(R.id.autoShareCheck);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.statusView);
        Button save = findViewById(R.id.saveSettingsButton);
        Button download = findViewById(R.id.downloadButton);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"360p - smaller", "720p - recommended", "1080p - larger"});
        qualitySpinner.setAdapter(adapter);
        SharedPreferences prefs = ServerClient.prefs(this);
        serverField.setText(prefs.getString("server", ""));
        keyField.setText(prefs.getString("key", ""));
        int quality = prefs.getInt("quality", 720);
        qualitySpinner.setSelection(quality == 360 ? 0 : quality == 1080 ? 2 : 1);
        autoShareCheck.setChecked(prefs.getBoolean("auto_share", true));
        autoShareCheck.setOnCheckedChangeListener((button, checked) ->
                prefs.edit().putBoolean("auto_share", checked).apply());
        save.setOnClickListener(view -> saveSettings());
        download.setOnClickListener(view -> downloadManual());
        prefillLink(getIntent());

        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 301);
        }
        // Android 8/9 need this permission to save to the public Downloads directory.
        if (Build.VERSION.SDK_INT <= 28 &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 302);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        prefillLink(intent);
    }

    private void prefillLink(Intent intent) {
        if (intent == null) return;
        CharSequence sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String link = ClipLinks.fromText(sharedText == null ? null : sharedText.toString());
        if (!link.isEmpty()) urlField.setText(link);
        String message = intent.getStringExtra("message");
        if (message != null) displayStatus(message);
    }

    private boolean saveSettings() {
        String server = ServerClient.canonicalServer(serverField.getText().toString());
        String key = keyField.getText().toString().trim();
        String error = ServerClient.configError(server, key);
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            displayStatus(error);
            return false;
        }
        ServerClient.prefs(this).edit()
                .putString("server", server)
                .putString("key", key)
                .putInt("quality", QUALITY[qualitySpinner.getSelectedItemPosition()])
                .putBoolean("auto_share", autoShareCheck.isChecked())
                .apply();
        Toast.makeText(this, "Settings saved. Share links to Elleson Clip.", Toast.LENGTH_SHORT).show();
        displayStatus("Settings saved. Ready for sharing.");
        return true;
    }

    private void downloadManual() {
        String url = ClipLinks.fromText(urlField.getText().toString());
        if (url.isEmpty()) {
            displayStatus("Enter a valid YouTube, Facebook or Instagram video link.");
            return;
        }
        if (!saveSettings()) return;
        try {
            DownloadService.enqueue(this, url);
            displayStatus("Queued in background. You can close the app.");
        } catch (RuntimeException error) {
            displayStatus("Could not start background download: " + error.getMessage());
        }
    }

    private void displayStatus(String message) {
        status.setText(message);
        ServerClient.prefs(this).edit().putString("last_status", message).apply();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
