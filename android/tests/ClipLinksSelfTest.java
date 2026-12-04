import za.co.elleson.clip.ClipLinks;

/** Run without Android SDK: javac -d . <ClipLinks.java> ClipLinksSelfTest.java && java ClipLinksSelfTest */
public final class ClipLinksSelfTest {
    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        check("https://youtu.be/abcd123".equals(ClipLinks.fromText("Watch: https://youtu.be/abcd123")), "YouTube short link");
        check("https://www.instagram.com/reel/ABC/".equals(ClipLinks.fromText("https://www.instagram.com/reel/ABC/).")), "Instagram text cleanup");
        check("https://fb.watch/abc123/".equals(ClipLinks.fromText("Video https://fb.watch/abc123/")), "Facebook watch URL");
        check("https://youtube.com/shorts/123".equals(ClipLinks.fromText("Ignore https://bad.example/z then https://youtube.com/shorts/123")), "Skip unsupported links");
        check(!ClipLinks.isSupported("https://youtube.com.evil.example/watch?v=1"), "Subdomain impersonation rejected");
        check(!ClipLinks.isSupported("http://127.0.0.1/private"), "Non-social host rejected");
        check(!ClipLinks.isSupported("https://user:pass@youtube.com/watch?v=1"), "Credentials rejected");
        check(!ClipLinks.isSupported("https://www.youtube.com/"), "Home page rejected");
        check(ClipLinks.fromText("Just text").isEmpty(), "No url");
        System.out.println("All 9 ClipLinks tests passed.");
    }
}
