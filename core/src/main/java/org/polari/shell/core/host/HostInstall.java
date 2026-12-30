package org.polari.shell.core.host;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The SECURITY BOUNDARY for privileged installs (handoff §31): the
 * store web page can ask the native shell to install a NAMED
 * catalog app, and nothing else. This class turns an app name into
 * a FIXED, argument-array command — never a shell string — so a
 * hostile page cannot inject anything: the name is validated
 * against a strict allowlist pattern, and the command is always
 * `pkexec isle store install <name> --yes` (polkit prompts the
 * user for their password; the isle CLI does the real work).
 *
 * Pure + no platform imports, so it is unit-tested in :core. The
 * actual process execution lives in :desktop (HostProcess).
 */
public final class HostInstall {

    /** Catalog names are lowercase kebab: what `isle store` accepts
     *  and `isle app deploy` names a container/domain. Anything
     *  else is rejected outright — no spaces, slashes, ;, $, etc. */
    private static final Pattern NAME =
            Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    private HostInstall() {}

    public static List<String> capabilityCommand(String profile) {
        if (!List.of("mesh-app", "polari-instance", "hardware-vm", "shell-app").contains(profile))
            throw new IllegalArgumentException("unsupported capability profile");
        return List.of("pkexec", "isle", "capabilities", "enable", profile);
    }


    public static boolean validName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    /**
     * The argv for a privileged install. Fixed shape; the ONLY
     * variable is the validated name, passed as its own argv
     * element (never concatenated into a shell line).
     *
     * @throws IllegalArgumentException if the name is not allowlisted
     */
    public static List<String> installCommand(String name) {
        if (!validName(name)) {
            throw new IllegalArgumentException(
                    "refused: not an installable catalog name: "
                    + name);
        }
        return List.of("pkexec", "isle", "store", "install",
                name, "--yes");
    }

    /**
     * unin-4: the argv for a privileged per-app uninstall — the
     * store's Uninstall buttons are THIN: this one engine verb via
     * pkexec, zero teardown logic here. Same fixed shape and name
     * allowlist as install; `purge` adds the single fixed flag
     * (erase data, backed up first — the verb owns that policy).
     *
     * @throws IllegalArgumentException if the name is not allowlisted
     */
    public static List<String> uninstallCommand(String name,
                                                boolean purge) {
        if (!validName(name)) {
            throw new IllegalArgumentException(
                    "refused: not an installable catalog name: "
                    + name);
        }
        return purge
                ? List.of("pkexec", "isle", "store", "uninstall",
                        name, "--yes", "--purge")
                : List.of("pkexec", "isle", "store", "uninstall",
                        name, "--yes");
    }

    /**
     * unin-4: non-privileged "is this mesh-app deployed HERE?" —
     * `isle app status <name>`. JSON provides runtime and route evidence on
     * this device (the dpkg query only sees launcher debs). Fixed
     * argv, allowlisted name, so no path traversal is possible.
     *
     * @throws IllegalArgumentException if the name is not allowlisted
     */
    public static List<String> meshDeployedCommand(String name) {
        if (!validName(name)) {
            throw new IllegalArgumentException(
                    "refused: not an installable catalog name: "
                    + name);
        }
        return List.of("isle", "app", "status", name);
    }

    /** Fixed shared device-operation commands; no paths or shell fragments. */
    public static List<String> operationCommand(String action, String id) {
        if (!List.of("status", "retry").contains(action) || id == null || !id.matches("[a-f0-9]{32}"))
            throw new IllegalArgumentException("invalid operation action/id");
        return action.equals("retry") ? List.of("pkexec", "isle", "operation", "retry", id)
                : List.of("isle", "operation", "status", id);
    }

    public static List<String> updateCommand(String action, String release) {
        if (action.equals("plan")) return List.of("isle", "update", "plan");
        if (!action.equals("apply") || release == null || !release.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("invalid release action/id");
        return List.of("pkexec", "isle", "update", "apply", release);
    }

    public static List<String> providerCommand(String name, String role, String modules, String backend, String origin) {
        if (name == null || !name.matches("[a-z0-9][a-z0-9-]{0,40}") || !List.of("frontend", "backend", "both").contains(role))
            throw new IllegalArgumentException("invalid provider name/role");
        if (modules == null || !modules.matches("(?:[A-Za-z_][A-Za-z0-9_.-]*(?:,[A-Za-z_][A-Za-z0-9_.-]*)*)?"))
            throw new IllegalArgumentException("invalid module identifiers");
        if (role.equals("frontend") && (backend == null || backend.isEmpty())) throw new IllegalArgumentException("frontend requires backend URL");
        if (backend == null || origin == null) throw new IllegalArgumentException("provider origins required");
        for (String value : List.of(backend, origin)) {
            if (value.isEmpty()) continue;
            java.net.URI uri = java.net.URI.create(value);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null ||
                    uri.getQuery() != null || uri.getFragment() != null || !(uri.getPath().isEmpty() || uri.getPath().equals("/")) || uri.getPort() > 65535)
                throw new IllegalArgumentException("provider URLs must be HTTPS origins");
        }
        return List.of("pkexec", "isle", "polari", "instance", "deploy", "--name", name, "--role", role,
                "--modules", modules, "--backend-url", backend, "--frontend-origin", origin);
    }

    public static List<String> restartAgentCommand() { return List.of("pkexec", "isle", "agent", "restart"); }

    public static List<String> reconcileCommand() { return List.of("pkexec", "isle", "reconcile"); }

    /** Extract only our generated ID; arbitrary command output is never executed. */
    public static String operationId(String output) {
        var match = Pattern.compile("(?m)^Operation: ([a-f0-9]{32})$").matcher(output);
        return match.find() ? match.group(1) : "";
    }

    /** Non-privileged status/list — no pkexec, safe to run freely. */
    public static List<String> statusCommand() {
        return List.of("isle", "store", "list");
    }

    /** sep-2: launcher packages come in two kinds — the deb builder
     *  names them `<kind>-app-<name>`. Anything else is refused. */
    public static boolean validKind(String kind) {
        return "isle".equals(kind) || "polari".equals(kind);
    }

    /**
     * Non-privileged installed-version query for ONE app's native
     * launcher: `dpkg-query -W -f ${Version} <kind>-app-<name>`.
     * Read-only, fixed argv, allowlisted name AND kind — exit 0
     * with a version on stdout means "installed on this device".
     *
     * @throws IllegalArgumentException if name or kind is not
     *         allowlisted
     */
    public static List<String> installedVersionCommand(String name,
                                                       String kind) {
        if (!validName(name)) {
            throw new IllegalArgumentException(
                    "refused: not an installable catalog name: "
                    + name);
        }
        if (!validKind(kind)) {
            throw new IllegalArgumentException(
                    "refused: not a launcher kind: " + kind);
        }
        return List.of("dpkg-query", "-W", "-f", "${Version}",
                kind + "-app-" + name);
    }

    /** Isle-kind convenience — the store's historical default. */
    public static List<String> installedVersionCommand(String name) {
        return installedVersionCommand(name, "isle");
    }
}
