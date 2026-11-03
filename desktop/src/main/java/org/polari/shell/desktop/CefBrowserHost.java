package org.polari.shell.desktop;

import java.awt.Component;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefMessageRouter;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.cef.callback.CefQueryCallback;

import org.polari.shell.core.bridge.BridgeRouter;
import org.polari.shell.core.config.InstanceConfig;

/**
 * JCEF embedding (plan B1). Windowed (non-OSR) mode — the
 * best-tested path; the browser component is heavyweight AWT, which
 * is exactly why the host window is a Swing JFrame. Per-instance
 * cache_path isolates each instance's Keycloak SSO cookies, so
 * instance switching is a browser swap and Strategy-A auto-login is
 * just the persisted profile.
 */
final class CefBrowserHost {

    private final CefApp app;
    private final CefClient client;
    private CefBrowser browser;

    CefBrowserHost(InstanceConfig inst, BridgeRouter bridge)
            throws Exception {
        CefAppBuilder builder = new CefAppBuilder();
        builder.getCefSettings().windowless_rendering_enabled = false;
        Path share = Paths.get(
                System.getProperty("user.home"),
                ".local", "share", "polari-shell");
        CefNativeRuntime.Selection natives = CefNativeRuntime.select(share);
        builder.setInstallDir(natives.directory().toFile());
        // Packaged natives are shared and read-only. Skipping installation
        // also prevents jcefmaven from attempting a first-launch download.
        builder.setSkipInstallation(natives.bundled());
        builder.getCefSettings().cache_path = share
                .resolve("profiles").resolve(inst.id).toString();
        // Strategy A depends on the SPA's silent-renew iframe seeing
        // Keycloak's SSO cookie as usable — we own the browser, so
        // third-party-cookie phaseout is disabled (risk R4: pinned
        // jcefmaven version freezes these switches).
        builder.addJcefArgs(
                "--disable-features=ThirdPartyCookiePhaseout,"
                + "BlockThirdPartyCookies,TrackingProtection3pcd");
        // CEF #3912: the bundled Linux helper retains protected stack
        // frames across fork. Rotating the canary then aborts utility
        // processes on return. Keep normal stack protection, but do not
        // rotate its canary until our native helper supports that change.
        if (System.getProperty("os.name", "").startsWith("Linux")) {
            builder.addJcefArgs("--change-stack-guard-on-fork=disable");
        }
        builder.setAppHandler(new MavenCefAppHandlerAdapter() {});
        app = builder.build();
        client = app.createClient();
        client.addRequestHandler(new CertTrustHandler(inst));
        CefMessageRouter router = CefMessageRouter.create();
        router.addHandler(new CefMessageRouterHandlerAdapter() {
            @Override
            public boolean onQuery(CefBrowser b,
                    org.cef.browser.CefFrame frame, long queryId,
                    String request, boolean persistent,
                    CefQueryCallback callback) {
                try {
                    var envelope = com.google.gson.JsonParser.parseString(request).getAsJsonObject();
                    String type = envelope.has("type") ? envelope.get("type").getAsString() : "";
                    if (type.startsWith("security.") && !org.polari.shell.core.host.SecurityToggle.allowedFrame(
                            inst.webUrl, frame == null ? "" : frame.getURL(), frame != null && frame.isMain())) {
                        callback.failure(403, "Security settings require the configured frontend's main frame");
                        return true;
                    }
                } catch (Exception invalid) {
                    callback.failure(400, "Invalid native request");
                    return true;
                }
                callback.success(bridge.dispatch(request));
                return true;
            }
        }, true);
        client.addMessageRouter(router);
    }

    Component open(String url) {
        browser = client.createBrowser(url, false, false);
        return browser.getUIComponent();
    }

    void load(String url) {
        if (browser != null) {
            browser.loadURL(url);
        }
    }

    void dispose() {
        if (browser != null) {
            browser.close(true);
        }
        client.dispose();
    }

    static void shutdownAll() {
        CefApp.getInstance().dispose();
    }
}
