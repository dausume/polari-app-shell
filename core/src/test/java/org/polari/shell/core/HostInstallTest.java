package org.polari.shell.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.polari.shell.core.host.HostInstall;

class HostInstallTest {
    @Test
    void providerAndRestartUseSharedCli() {
        for (String name : List.of("electronics", "analysis")) {
            assertEquals(List.of("pkexec", "isle", "polari", "instance", "deploy", "--name", name,
                "--role", "frontend", "--modules", "", "--backend-url", "https://api.polari.isle",
                "--frontend-origin", "https://" + name + ".isle"),
                HostInstall.providerCommand(name, "frontend", "", "https://api.polari.isle", "https://" + name + ".isle"));
        }
        assertEquals(List.of("pkexec", "isle", "agent", "restart"), HostInstall.restartAgentCommand());
        for (String url : List.of("http://api.polari.isle", "https://user:pass@api.polari.isle", "https://api.polari.isle/#bad"))
            assertThrows(IllegalArgumentException.class, () -> HostInstall.providerCommand("test", "frontend", "", url, ""));
        assertThrows(IllegalArgumentException.class, () -> HostInstall.providerCommand("bad;reboot", "backend", "", "", ""));
        assertThrows(IllegalArgumentException.class, () -> HostInstall.providerCommand("test", "backend", "", null, ""));
    }

    @Test
    void sharedUpdateRetryAndJournalCommands() {
        String id = "a".repeat(32), release = "b".repeat(64);
        assertEquals(List.of("isle", "operation", "status", id), HostInstall.operationCommand("status", id));
        assertEquals(List.of("pkexec", "isle", "operation", "retry", id), HostInstall.operationCommand("retry", id));
        assertEquals(List.of("pkexec", "isle", "update", "apply", release), HostInstall.updateCommand("apply", release));
        assertEquals(List.of("isle", "update", "plan"), HostInstall.updateCommand("plan", ""));
        assertEquals(List.of("pkexec", "isle", "reconcile"), HostInstall.reconcileCommand());
        assertEquals(id, HostInstall.operationId("Operation: " + id + "\nfailed\n"));
        assertThrows(IllegalArgumentException.class, () -> HostInstall.operationCommand("retry", "../bad"));
        assertThrows(IllegalArgumentException.class, () -> HostInstall.updateCommand("apply", "latest; reboot"));
    }


    @Test
    void capabilitySetupHasNoRemoteTargetAndRejectsUnlistedProfiles() {
        assertEquals(List.of("pkexec", "isle", "capabilities", "enable", "hardware-vm"), HostInstall.capabilityCommand("hardware-vm"));
        for (String bad : List.of("econ-core", "hardware-vm --device econ-core", "; reboot", ""))
            assertThrows(IllegalArgumentException.class, () -> HostInstall.capabilityCommand(bad));
    }

    @Test
    void acceptsCatalogNames() {
        assertTrue(HostInstall.validName("polari"));
        assertTrue(HostInstall.validName("odoo"));
        assertTrue(HostInstall.validName("whoami"));
        assertTrue(HostInstall.validName("my-app-2"));
    }

    @Test
    void rejectsInjectionAttempts() {
        // the whole point: a hostile page must not reach pkexec
        for (String bad : new String[]{
                "; rm -rf /", "a b", "app;reboot", "$(whoami)",
                "../x", "app/../y", "APP", "-flag", "", null,
                "a".repeat(65)}) {
            assertFalse(HostInstall.validName(bad),
                    "must reject: " + bad);
        }
    }

    @Test
    void commandIsFixedArgvWithNameIsolated() {
        for (String name : List.of("odoo", "board-engines", "whoami")) {
            assertEquals(List.of("pkexec", "isle", "store", "install", name, "--yes"), HostInstall.installCommand(name));
        }
    }

    @Test
    void badNameThrowsNotBuilds() {
        assertThrows(IllegalArgumentException.class,
                () -> HostInstall.installCommand("; reboot"));
    }

    @Test
    void installedVersionIsFixedReadOnlyArgv() {
        List<String> cmd =
                HostInstall.installedVersionCommand("polari");
        assertEquals(List.of("dpkg-query", "-W", "-f",
                "${Version}", "isle-app-polari"), cmd);
        // never privileged
        assertFalse(cmd.contains("pkexec"));
    }

    @Test
    void installedVersionIsKindAware() {
        // sep-2: the deb builder names packages <kind>-app-<name>;
        // the query follows, isle stays the one-arg default.
        assertEquals(List.of("dpkg-query", "-W", "-f",
                "${Version}", "polari-app-wax-print-shop"),
                HostInstall.installedVersionCommand(
                        "wax-print-shop", "polari"));
        assertTrue(HostInstall.validKind("isle"));
        assertTrue(HostInstall.validKind("polari"));
        assertFalse(HostInstall.validKind("evil"));
        assertThrows(IllegalArgumentException.class,
                () -> HostInstall.installedVersionCommand(
                        "polari", "web; reboot"));
    }

    @Test
    void uninstallIsFixedArgvWithNameIsolated() {
        // unin-4: the Uninstall button = this one engine verb, thin
        assertEquals(List.of("pkexec", "isle", "store", "uninstall",
                "odoo", "--yes"),
                HostInstall.uninstallCommand("odoo", false));
        assertEquals(List.of("pkexec", "isle", "store", "uninstall",
                "odoo", "--yes", "--purge"),
                HostInstall.uninstallCommand("odoo", true));
        assertThrows(IllegalArgumentException.class,
                () -> HostInstall.uninstallCommand("; reboot",
                        true));
    }

    @Test
    void meshDeployedIsFixedReadOnlyArgv() {
        // unin-4: deployed-here probe — unprivileged, traversal-proof
        assertEquals(List.of("isle", "app", "status", "whoami"),
                HostInstall.meshDeployedCommand("whoami"));
        assertFalse(HostInstall.meshDeployedCommand("whoami")
                .contains("pkexec"));
        assertThrows(IllegalArgumentException.class,
                () -> HostInstall.meshDeployedCommand("../etc"));
    }

    @Test
    void installedVersionRejectsBadNames() {
        assertThrows(IllegalArgumentException.class,
                () -> HostInstall.installedVersionCommand(
                        "$(id)"));
    }
}
