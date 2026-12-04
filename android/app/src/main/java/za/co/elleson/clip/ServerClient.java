package za.co.elleson.clip;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Authentication, network validation and JSON API calls shared by UI and service. */
public final class ServerClient {
    private ServerClient() {}
    public static final String SETTINGS = "settings";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE);
    }

    public static String canonicalServer(String value) {
        return value == null ? "" : value.trim().replaceAll("/+$", "");
    }

    public static String configError(String server, String key) {
        if (key == null || key.trim().length() < 24) return "Set a server API key of at least 24 characters.";
        try {
            URI uri = new URI(server);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (host == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return "Enter a valid http(s) server URL.";
            }
            if (uri.getUserInfo() != null || uri.getFragment() != null || uri.getRawQuery() != null ||
                    (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))) {
                return "Use the server root URL, without a path, query or login.";
            }
            if ("http".equalsIgnoreCase(scheme) && !isPrivateIpOrLoopback(host)) {
                return "Remote servers require HTTPS to protect your API key.";
            }
            return null;
        } catch (Exception invalid) {
            return "Enter a valid server URL.";
        }
    }

    /** Intentionally only numeric private IPs or loopback; don't trust arbitrary DNS names as private. */
    private static boolean isPrivateIpOrLoopback(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(value) || "10.0.2.2".equals(value) || "[::1]".equals(value)) return true;
        String[] octets = value.split("\\.");
        if (octets.length != 4) return false;
        int[] n = new int[4];
        try {
            for (int i = 0; i < 4; i++) {
                if (octets[i].length() > 3 || octets[i].isEmpty()) return false;
                n[i] = Integer.parseInt(octets[i]);
                if (n[i] < 0 || n[i] > 255) return false;
                if (!Integer.toString(n[i]).equals(octets[i])) return false;
            }
        } catch (NumberFormatException bad) {
            return false;
        }
        return n[0] == 10 || n[0] == 127 ||
                (n[0] == 192 && n[1] == 168) ||
                (n[0] == 172 && n[1] >= 16 && n[1] <= 31);
    }

    public static JSONObject request(String server, String key, String method, String path, JSONObject body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(server + path).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setUseCaches(false);
            // Never forward a private API key to a redirect destination.
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("X-API-Key", key);
            connection.setRequestProperty("Accept", "application/json");
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) throw new Exception("Unexpected server redirect (check server URL)");
            InputStream data = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (data == null) throw new Exception("Server returned HTTP " + status);
            try (InputStream input = data; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    bytes.write(buffer, 0, length);
                    if (bytes.size() > 1024 * 1024) throw new Exception("Server JSON response too large");
                }
                JSONObject json = new JSONObject(bytes.toString("UTF-8"));
                if (status >= 400) throw new Exception(json.optString("detail", "HTTP " + status));
                return json;
            }
        } finally {
            connection.disconnect();
        }
    }
}
