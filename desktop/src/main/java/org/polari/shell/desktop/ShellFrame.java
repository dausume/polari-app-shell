package org.polari.shell.desktop;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.KeyboardFocusManager;
import java.net.URI;
import java.util.List;
import javax.swing.JFrame;
import javax.swing.WindowConstants;

import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import org.polari.shell.core.bridge.BridgeRouter;
import org.polari.shell.core.config.ShellConfig;
import org.polari.shell.core.config.StartUrl;
import org.polari.shell.core.net.ReachabilityProbe;
import org.polari.shell.core.registry.InstanceRegistry;
import org.polari.shell.core.registry.RegisteredInstance;
import org.polari.shell.core.tls.InstanceTrust;

/**
 * The host window (plan B1): a Swing JFrame whose NORTH bar is
 * JavaFX chrome in a JFXPanel (instance switcher, probe status,
 * advisory + Retry / Open anyway) and whose CENTER is the windowed
 * JCEF component. "JavaFX everywhere" holds at the UI-code level;
 * the top-level container is Swing because that is the
 * configuration JCEF is actually stable in.
 */
final class ShellFrame {

    private final InstanceRegistry registry;
    private final List<RegisteredInstance> all;
    // sep-1: the launcher's app block — scope=app clamps the SPA to
    // ONE app via the URL (StartUrl appends ?shellApp=).
    private final ShellConfig.App app;
    private final JFrame frame =
            new JFrame("Polari");
    private RegisteredInstance current;
    private ReachabilityProbe.Result probe;
    private CefBrowserHost cef;
    private Label status;

    ShellFrame(InstanceRegistry registry,
               RegisteredInstance current,
               ReachabilityProbe.Result probe,
               List<RegisteredInstance> all,
               ShellConfig.App app) {
        this.registry = registry;
        this.current = current;
        this.probe = probe;
        this.all = all;
        this.app = app == null ? new ShellConfig.App() : app;
    }

    void open() {
        frame.setDefaultCloseOperation(
                WindowConstants.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());
        frame.setSize(1280, 860);
        frame.setTitle(title());
        applyLauncherIcon();

        JFXPanel chrome = new JFXPanel();
        frame.add(chrome, BorderLayout.NORTH);
        Platform.runLater(() -> chrome.setScene(buildChrome()));

        attachBrowser();
        frame.setVisible(true);
    }

    /** The window wears its LAUNCHER's icon (the installed hicolor
     *  PNG named by the wmclass DesktopMain resolved) — same face
     *  open as in the menu. sep-5: the REGISTRATION's icon (base64
     *  PNG riding app.icon) is the fallback when no launcher icon
     *  is installed (e.g. --config runs). Best-effort. */
    private void applyLauncherIcon() {
        String pkg = System.getProperty(
                "polari.shell.wmclass", "");
        java.io.File png = new java.io.File(
                "/usr/share/icons/hicolor/256x256/apps/"
                + pkg + ".png");
        try {
            if (!pkg.isBlank() && png.isFile()) {
                frame.setIconImage(
                        javax.imageio.ImageIO.read(png));
                return;
            }
            if (app.icon != null && !app.icon.isBlank()) {
                byte[] data = java.util.Base64.getDecoder()
                        .decode(app.icon);
                frame.setIconImage(javax.imageio.ImageIO.read(
                        new java.io.ByteArrayInputStream(data)));
            }
        } catch (Exception ignored) {
            // generic icon is the honest fallback
        }
    }

    private String title() {
        return current.config.displayName.isBlank()
                ? "Polari — " + current.config.id
                : current.config.displayName;
    }

    private Scene buildChrome() {
        ComboBox<String> picker = new ComboBox<>();
        all.forEach(r -> picker.getItems().add(r.config.id));
        picker.getSelectionModel().select(current.config.id);
        picker.setOnAction(e -> switchInstance(
                picker.getValue()));

        status = new Label(statusText());
        Button retry = new Button("Retry");
        retry.setOnAction(e -> reprobe());
        Button openAnyway = new Button("Open anyway");
        openAnyway.setOnAction(e -> loadWeb());

        HBox bar = new HBox(10, picker, status, retry, openAnyway);
        bar.setPadding(new Insets(6));
        HBox.setHgrow(status, Priority.ALWAYS);
        // sep-5: per-app branding actually applied — the chrome bar
        // wears the registration's brandColor (validated; a bad
        // value keeps the default rather than crashing the chrome).
        String brand = app.brandColor == null
                ? "" : app.brandColor.trim();
        if (brand.matches("#[0-9a-fA-F]{6}")) {
            bar.setStyle("-fx-background-color: " + brand + ";");
        }
        return new Scene(bar);
    }

    private String statusText() {
        if (ReachabilityProbe.REACHABLE.equals(probe.state())) {
            return "● " + current.config.webUrl;
        }
        return ReachabilityProbe.advisory(current.config, probe);
    }

    private void attachBrowser() {
        try {
            BridgeRouter bridge = buildBridge();
            cef = new CefBrowserHost(current.config, bridge);
            String target =
                    ReachabilityProbe.REACHABLE.equals(probe.state())
                            ? startUrl() : advisoryDataUrl();
            frame.add(cef.open(target), BorderLayout.CENTER);
            // JCEF steals focus on load (known quirk) — keep Tab
            // traversal alive in the chrome.
            KeyboardFocusManager.getCurrentKeyboardFocusManager()
                    .clearGlobalFocusOwner();
        } catch (Throwable t) {
            // Honest degrade: no JCEF (first-run download refused,
            // unsupported arch...) -> system browser + a plain
            // frame, never a silent white window.
            System.err.println("[cef] unavailable: " + t);
            try {
                Desktop.getDesktop().browse(
                        URI.create(current.config.webUrl));
            } catch (Exception ignored) {
                // headless — the advisory already went to stderr
            }
        }
    }

    private String startUrl() {
        return StartUrl.of(current.config.webUrl, app);
    }

    private void loadWeb() {
        if (cef != null) {
            cef.load(startUrl());
        }
    }

    private void reprobe() {
        new Thread(() -> {
            try {
                probe = ReachabilityProbe.probe(current.config,
                        InstanceTrust.sslContext(
                                InstanceTrust.effectivePems(
                                        current.config.tls)));
            } catch (Exception e) {
                probe = new ReachabilityProbe.Result(
                        ReachabilityProbe.UNKNOWN, e.toString());
            }
            Platform.runLater(() ->
                    status.setText(statusText()));
            if (ReachabilityProbe.REACHABLE.equals(
                    probe.state())) {
                loadWeb();
            }
        }, "polari-reprobe").start();
    }

    private void switchInstance(String id) {
        registry.get(id).ifPresent(next -> {
            current = next;
            registry.markUsed(id);
            try {
                registry.save();
            } catch (Exception ignored) {
                // registry persistence failing must not stop the
                // switch; conflicts surface on next launch
            }
            if (cef != null) {
                cef.dispose();
            }
            frame.setTitle(title());
            reprobe();
            attachBrowser();
            frame.revalidate();
        });
    }

    private BridgeRouter buildBridge() {
        BridgeRouter bridge = new BridgeRouter();
        final String securityFrontend = current.config.webUrl;
        for (String method : java.util.List.of("security.status", "security.set")) {
            bridge.on(method, p -> {
                JsonObject out = new JsonObject();
                try {
                    String action = method.equals("security.status") ? "status" : p.get("action").getAsString();
                    if (method.equals("security.set") && !java.util.List.of("enable", "disable").contains(action))
                        throw new IllegalArgumentException("unsupported security change");
                    HostProcess.Result result = HostProcess.run(
                            org.polari.shell.core.host.SecurityToggle.command(action, securityFrontend), 180);
                    out.addProperty("ok", result.exitCode == 0);
                    out.addProperty("exitCode", result.exitCode);
                    out.addProperty("cancelled", result.exitCode == 126);
                    out.addProperty("output", result.output);
                    if (result.exitCode == 0) out.add("state", com.google.gson.JsonParser.parseString(result.output));
                } catch (Exception e) {
                    out.addProperty("ok", false); out.addProperty("error", e.getMessage());
                }
                return out;
            });
        }
        bridge.on("shell.info", p -> {
            JsonObject o = new JsonObject();
            o.addProperty("shellVersion", "0.1.0");
            o.addProperty("platform", "desktop-linux-x64");
            o.addProperty("instanceId", current.config.id);
            // sep-1: shell-aware pages can read the clamp identity
            // from the bridge too — the URL stays the channel of
            // record (works in plain browsers), this is garnish.
            o.addProperty("scope",
                    app.scope == null || app.scope.isBlank()
                            ? "instance" : app.scope);
            o.addProperty("appName",
                    app.appName == null ? "" : app.appName);
            return o;
        });
        // sep-5: the declared edge-behavior REFERENCES — pages (and
        // native halves) resolve definitions from the backend
        // (/api/appstore/behaviors?names=...). Declaration only;
        // capability gating stays CapabilityGate + the privileged
        // helpers (§5l).
        bridge.on("shell.capabilities", p -> {
            JsonArray caps = new JsonArray();
            org.polari.shell.core.config.CapabilityGate
                    .declared(app).forEach(caps::add);
            JsonObject o = new JsonObject();
            o.add("capabilities", caps);
            return o;
        });
        bridge.on("shell.instance.list", p -> {
            JsonArray arr = new JsonArray();
            all.forEach(r -> {
                JsonObject o = new JsonObject();
                o.addProperty("id", r.config.id);
                o.addProperty("displayName",
                        r.config.displayName);
                JsonObject reach = new JsonObject();
                reach.addProperty("state", r.lastProbe.state);
                reach.addProperty("at", r.lastProbe.at);
                reach.addProperty("evidence",
                        r.lastProbe.evidence);
                o.add("reachability", reach);
                arr.add(o);
            });
            JsonObject out = new JsonObject();
            out.add("instances", arr);
            return out;
        });
        bridge.on("shell.instance.switch", p -> {
            String id = p.has("id") ? p.get("id").getAsString() : "";
            javax.swing.SwingUtilities.invokeLater(
                    () -> switchInstance(id));
            JsonObject o = new JsonObject();
            o.addProperty("switched", true);
            return o;
        });
        bridge.on("shell.reachability.get", p -> {
            JsonObject o = new JsonObject();
            o.addProperty("state", probe.state());
            o.addProperty("evidence", probe.evidence());
            o.addProperty("advisory", ReachabilityProbe.advisory(
                    current.config, probe));
            return o;
        });
        bridge.on("shell.open.external", p -> {
            JsonObject o = new JsonObject();
            try {
                Desktop.getDesktop().browse(URI.create(
                        p.get("url").getAsString()));
                o.addProperty("opened", true);
            } catch (Exception e) {
                o.addProperty("opened", false);
            }
            return o;
        });
        // §31: the native store install. The page asks to install a
        // NAMED catalog app; HostInstall validates the name and
        // builds a FIXED pkexec argv (polkit prompts for the
        // password). A hostile page can inject nothing — only a
        // name, matched against a strict allowlist.
        bridge.on("store.install", p -> {
            JsonObject o = new JsonObject();
            String name = p.has("name")
                    ? p.get("name").getAsString() : "";
            if (!org.polari.shell.core.host.HostInstall
                    .validName(name)) {
                o.addProperty("ok", false);
                o.addProperty("error",
                        "refused: not an installable name");
                return o;
            }
            try {
                var cmd = org.polari.shell.core.host.HostInstall
                        .installCommand(name);
                HostProcess.Result r =
                        HostProcess.run(cmd, 600);
                o.addProperty("ok", r.exitCode == 0);
                o.addProperty("exitCode", r.exitCode);
                o.addProperty("output", r.output);
                o.addProperty("operationId", org.polari.shell.core.host.HostInstall.operationId(r.output));
            } catch (Exception e) {
                o.addProperty("ok", false);
                o.addProperty("error", e.toString());
            }
            return o;
        });
        bridge.on("device.context", p -> {
            JsonObject o = new JsonObject();
            try {
                HostProcess.Result r = HostProcess.run(java.util.List.of("isle", "capabilities", "status", "--json"), 60);
                o.addProperty("ok", r.exitCode == 0);
                if (r.exitCode == 0) o.add("report", com.google.gson.JsonParser.parseString(r.output));
                else o.addProperty("error", r.output);
            } catch (Exception e) { o.addProperty("ok", false); o.addProperty("error", e.toString()); }
            return o;
        });
        bridge.on("device.enableCapabilities", p -> {
            JsonObject o = new JsonObject();
            try {
                String profile = p.has("profile") ? p.get("profile").getAsString() : "";
                HostProcess.Result r = HostProcess.run(org.polari.shell.core.host.HostInstall.capabilityCommand(profile), 600);
                o.addProperty("ok", r.exitCode == 0); o.addProperty("output", r.output);
                o.addProperty("operationId", org.polari.shell.core.host.HostInstall.operationId(r.output));
            } catch (Exception e) { o.addProperty("ok", false); o.addProperty("error", e.toString()); }
            return o;
        });
        for (String method : java.util.List.of("operation.status", "operation.retry", "device.updatePlan", "device.updateApply", "device.reconcile", "provider.deploy", "agent.restart")) {
            bridge.on(method, p -> {
                JsonObject o = new JsonObject();
                try {
                    java.util.List<String> cmd;
                    if (method.startsWith("operation.")) cmd = org.polari.shell.core.host.HostInstall.operationCommand(
                            method.substring("operation.".length()), p.get("id").getAsString());
                    else if (method.equals("provider.deploy")) cmd = org.polari.shell.core.host.HostInstall.providerCommand(
                            p.get("name").getAsString(), p.get("role").getAsString(), p.get("modules").getAsString(),
                            p.get("backendUrl").getAsString(), p.get("frontendOrigin").getAsString());
                    else if (method.equals("agent.restart")) cmd = org.polari.shell.core.host.HostInstall.restartAgentCommand();
                    else if (method.equals("device.reconcile")) cmd = org.polari.shell.core.host.HostInstall.reconcileCommand();
                    else cmd = org.polari.shell.core.host.HostInstall.updateCommand(
                            method.equals("device.updatePlan") ? "plan" : "apply", p.has("releaseId") ? p.get("releaseId").getAsString() : "");
                    HostProcess.Result r = HostProcess.run(cmd, 900);
                    o.addProperty("ok", r.exitCode == 0); o.addProperty("exitCode", r.exitCode);
                    o.addProperty("cancelled", r.exitCode == 126 || r.exitCode == 130);
                    o.addProperty("output", r.output);
                    o.addProperty("operationId", org.polari.shell.core.host.HostInstall.operationId(r.output));
                    if (r.exitCode == 0 && (method.equals("operation.status") || method.equals("device.updatePlan")))
                        o.add("state", com.google.gson.JsonParser.parseString(r.output));
                } catch (Exception e) { o.addProperty("ok", false); o.addProperty("error", e.toString()); }
                return o;
            });
        }
        bridge.on("store.available", p -> {
            // lets the page know a native install path exists here
            JsonObject o = new JsonObject();
            o.addProperty("available", true);
            o.addProperty("mechanism", "pkexec");
            return o;
        });
        // read-only installed-version query for one app's native
        // launcher (dpkg, unprivileged, same name allowlist) — the
        // store page shows "installed on this device vX"
        bridge.on("store.status", p -> {
            JsonObject o = new JsonObject();
            String name = p.has("name")
                    ? p.get("name").getAsString() : "";
            // sep-2: kind-aware package prefix (isle-app- vs
            // polari-app-); isle stays the default.
            String kind = p.has("kind")
                    ? p.get("kind").getAsString() : "isle";
            if (!org.polari.shell.core.host.HostInstall
                    .validName(name)) {
                o.addProperty("ok", false);
                o.addProperty("error",
                        "refused: not an installable name");
                return o;
            }
            if (!org.polari.shell.core.host.HostInstall
                    .validKind(kind)) {
                o.addProperty("ok", false);
                o.addProperty("error",
                        "refused: not a launcher kind");
                return o;
            }
            try {
                HostProcess.Result r = HostProcess.run(
                        org.polari.shell.core.host.HostInstall
                                .installedVersionCommand(name, kind),
                        10);
                o.addProperty("ok", true);
                o.addProperty("installed", r.exitCode == 0
                        && !r.output.isBlank());
                o.addProperty("version", r.exitCode == 0
                        ? r.output.trim() : "");
                // unin-4: mesh-apps deploy as compose projects, not
                // debs — inspect shared CLI runtime/route evidence, never a directory.
                HostProcess.Result d = HostProcess.run(
                        org.polari.shell.core.host.HostInstall
                                .meshDeployedCommand(name), 30);
                if (d.exitCode != 0) throw new IllegalStateException(d.output);
                JsonObject deployment = com.google.gson.JsonParser.parseString(d.output.trim()).getAsJsonObject();
                o.add("deployment", deployment);
                o.addProperty("deployed", deployment.has("deployed") && deployment.get("deployed").getAsBoolean());
            } catch (Exception e) {
                o.addProperty("ok", false);
                o.addProperty("error", e.toString());
            }
            return o;
        });
        // unin-4: the store's Uninstall buttons are THIN — one
        // pkexec invocation of the same engine verb the terminal
        // uses (`isle store uninstall <name> [--purge]`), zero
        // teardown logic here. Same allowlist boundary as install.
        bridge.on("store.uninstall", p -> {
            JsonObject o = new JsonObject();
            String name = p.has("name")
                    ? p.get("name").getAsString() : "";
            boolean purge = p.has("purge")
                    && p.get("purge").getAsBoolean();
            if (!org.polari.shell.core.host.HostInstall
                    .validName(name)) {
                o.addProperty("ok", false);
                o.addProperty("error",
                        "refused: not an installable name");
                return o;
            }
            try {
                var cmd = org.polari.shell.core.host.HostInstall
                        .uninstallCommand(name, purge);
                HostProcess.Result r =
                        HostProcess.run(cmd, 600);
                o.addProperty("ok", r.exitCode == 0);
                o.addProperty("exitCode", r.exitCode);
                o.addProperty("output", r.output);
                o.addProperty("operationId", org.polari.shell.core.host.HostInstall.operationId(r.output));
            } catch (Exception e) {
                o.addProperty("ok", false);
                o.addProperty("error", e.toString());
            }
            return o;
        });
        // unin-4: "remove isle-mesh from this device" — the verb is
        // INTERACTIVE (a yes/no, and on a core the typed 'delete the
        // isle' cascade warning), so it needs a real terminal, not
        // HostProcess. Mirror of store-launch.sh's unin-7 prompt:
        // open a terminal, echo the terminal-route command, run the
        // SAME verb under pkexec, hold the window open.
        bridge.on("store.removeIsle", p -> {
            JsonObject o = new JsonObject();
            String script =
                    "echo 'Remove isle-mesh from this device — the"
                    + " same command the terminal route uses:'; "
                    + "echo '  sudo isle uninstall --everything'; "
                    + "echo; "
                    + "ISLE=$(command -v isle"
                    + " || echo /usr/local/bin/isle); "
                    + "pkexec \"$ISLE\" uninstall --everything; "
                    + "echo; "
                    + "read -p 'Done - press Enter to close...'";
            String opened = openTerminal(script);
            o.addProperty("ok", opened != null);
            if (opened != null) {
                o.addProperty("terminal", opened);
            } else {
                o.addProperty("error", "no terminal emulator found"
                        + " — run in any terminal:"
                        + " sudo isle uninstall --everything");
            }
            return o;
        });
        // ci-11b: the pipeline family (`pipeline.available` /
        // `pipeline.run` / `pipeline.privileged`). Registering the
        // handlers is ALL that happens here — the allowlist, the
        // validation, the pkexec argv and the secret dialog all live
        // in core.pipeline / desktop.pipeline, so this frame gains
        // no knowledge of what a pipeline verb means.
        new org.polari.shell.desktop.pipeline.PipelineBridge(
                org.polari.shell.desktop.pipeline.PipelineRunner
                        .discover(new org.polari.shell.desktop
                                .pipeline.SwingSecretPrompt(frame)))
                .registerOn(bridge);
        return bridge;
    }

    /** Launch `bash -c script` in the first terminal emulator that
     *  starts (the store-launch.sh term_run list). The script is a
     *  FIXED constant — nothing page-supplied reaches it. Returns
     *  the emulator used, or null if none exists. */
    private static String openTerminal(String script) {
        String[][] candidates = {
            {"x-terminal-emulator", "-e"},
            {"gnome-terminal", "--"},
            {"konsole", "-e"},
            {"xfce4-terminal", "-e"},
            {"xterm", "-e"},
        };
        for (String[] c : candidates) {
            try {
                java.util.List<String> argv = "--".equals(c[1])
                        ? java.util.List.of(c[0], "--",
                                "bash", "-c", script)
                        : java.util.List.of(c[0], c[1],
                                "bash", "-c", script);
                new ProcessBuilder(argv).start();
                return c[0];
            } catch (Exception e) {
                // not installed — try the next one
            }
        }
        return null;
    }

    private String advisoryDataUrl() {
        String html = "";
        try (var in = ShellFrame.class.getResourceAsStream(
                "/shellui/advisory.html")) {
            html = new String(in.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            html = "<h1>{{HEADLINE}}</h1><p>{{EVIDENCE}}</p>";
        }
        html = html.replace("{{TITLE}}", title())
                .replace("{{STATE}}", probe.state())
                .replace("{{HEADLINE}}", ReachabilityProbe.advisory(
                        current.config, probe))
                .replace("{{EVIDENCE}}", probe.evidence());
        return "data:text/html;base64," + java.util.Base64
                .getEncoder().encodeToString(html.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
    }
}
