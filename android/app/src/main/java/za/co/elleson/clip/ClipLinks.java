package za.co.elleson.clip;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse social-app share text and reject unsupported / deceptive URLs. */
public final class ClipLinks {
    private ClipLinks() {}

    private static final Pattern WEB_LINK = Pattern.compile("https?://[^\\s<>\\\"']+", Pattern.CASE_INSENSITIVE);
    private static final Set<String> SUPPORTED = new HashSet<>(Arrays.asList(
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be",
            "facebook.com", "www.facebook.com", "m.facebook.com", "web.facebook.com", "fb.watch",
            "instagram.com", "www.instagram.com", "instagr.am", "www.instagr.am"));

    /** Return first supported link in the shared text, or the empty string. */
    public static String fromText(String text) {
        if (text == null) return "";
        Matcher matcher = WEB_LINK.matcher(text);
        while (matcher.find()) {
            String candidate = matcher.group().replaceAll("[.,;)\\]}>]+$", "");
            if (isSupported(candidate)) return candidate;
        }
        return "";
    }

    public static boolean isSupported(String text) {
        try {
            URI uri = new URI(text);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || !SUPPORTED.contains(host.toLowerCase(java.util.Locale.ROOT))) return false;
            if (uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 80 && uri.getPort() != 443)) return false;
            String path = uri.getPath();
            return path != null && path.length() > 1;
        } catch (Exception invalid) {
            return false;
        }
    }
}
