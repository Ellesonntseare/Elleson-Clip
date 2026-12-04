package za.co.elleson.clip;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Toast;

/** Small transparent share target: enqueue a foreground download, then close instantly. */
public final class ShareReceiverActivity extends Activity {
    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Intent shared = getIntent();
        CharSequence sharedText = shared != null && Intent.ACTION_SEND.equals(shared.getAction())
                ? shared.getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
        String text = sharedText == null ? null : sharedText.toString();
        String link = ClipLinks.fromText(text);
        if (link.isEmpty()) {
            Toast.makeText(this, "Share a public YouTube, Facebook or Instagram video link.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        SharedPreferences settings = ServerClient.prefs(this);
        boolean automatic = settings.getBoolean("auto_share", true);
        String server = ServerClient.canonicalServer(settings.getString("server", ""));
        String key = settings.getString("key", "");
        if (!automatic || ServerClient.configError(server, key) != null) {
            Intent setup = new Intent(this, MainActivity.class);
            setup.putExtra(Intent.EXTRA_TEXT, link);
            setup.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(setup);
        } else {
            try {
                DownloadService.enqueue(this, link);
                Toast.makeText(this, "Elleson Clip: download queued", Toast.LENGTH_SHORT).show();
            } catch (RuntimeException blocked) {
                Intent setup = new Intent(this, MainActivity.class);
                setup.putExtra(Intent.EXTRA_TEXT, link);
                setup.putExtra("message", "Android blocked background download. Tap Download to try again.");
                startActivity(setup);
            }
        }
        finish();
    }
}
