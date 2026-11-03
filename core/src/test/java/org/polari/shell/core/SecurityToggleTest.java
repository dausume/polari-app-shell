package org.polari.shell.core;
import org.junit.jupiter.api.Test;
import org.polari.shell.core.host.SecurityToggle;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class SecurityToggleTest {
    @Test void fixedPrivilegedCommand() {
        assertEquals(List.of("/usr/bin/pkexec", SecurityToggle.HELPER, "disable", "https://polari.isle"), SecurityToggle.command("disable", "https://polari.isle/isle"));
        assertEquals(List.of(SecurityToggle.HELPER, "status", "https://polari.isle"), SecurityToggle.command("status", "https://polari.isle/isle"));
        for (String bad : List.of("disable;reboot", "--config", "require", "", "../enable"))
            assertThrows(IllegalArgumentException.class, () -> SecurityToggle.command(bad, "https://polari.isle"));
    }
    @Test void onlyConfiguredMainFrame() {
        assertTrue(SecurityToggle.allowedFrame("https://polari.isle/isle", "https://polari.isle:443/isle", true));
        assertFalse(SecurityToggle.allowedFrame("https://polari.isle", "https://polari.isle", false));
        for (String bad : List.of("https://evil.isle", "http://polari.isle", "https://polari.isle:444", "file:///tmp/page", "https://user@polari.isle"))
            assertFalse(SecurityToggle.allowedFrame("https://polari.isle", bad, true));
    }
}
