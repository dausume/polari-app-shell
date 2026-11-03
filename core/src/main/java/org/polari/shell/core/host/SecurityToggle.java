package org.polari.shell.core.host;

import java.net.URI;
import java.util.List;

/** Fixed local action. Neither a command nor a filesystem path comes from web content. */
public final class SecurityToggle {
    public static final String HELPER = "/usr/share/isle-mesh/isle-cli/scripts/security-toggle.py";
    private SecurityToggle() {}
    public static String origin(String url) {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IllegalArgumentException("a configured HTTPS frontend is required");
        int port = uri.getPort();
        if (port < -1 || port > 65535) throw new IllegalArgumentException("invalid port");
        return "https://" + uri.getHost().toLowerCase(java.util.Locale.ROOT)
                + (port == -1 || port == 443 ? "" : ":" + port);
    }
    public static boolean allowedFrame(String configured, String actual, boolean mainFrame) {
        try { return mainFrame && origin(configured).equals(origin(actual)); }
        catch (Exception e) { return false; }
    }
    public static List<String> command(String action, String configuredUrl) {
        if (!List.of("status", "enable", "disable").contains(action))
            throw new IllegalArgumentException("unsupported security action");
        String frontend = origin(configuredUrl);
        return action.equals("status") ? List.of(HELPER, action, frontend)
                : List.of("/usr/bin/pkexec", HELPER, action, frontend);
    }
}
