package org.polari.shell.desktop;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
class HostOutputTest {
    @Test void removesTerminalControlsButKeepsReadableErrors() {
        assertEquals("[FAIL] sample-2.isle\n", HostProcess.plainOutput("\u001B[0;31m[FAIL]\u001B[0m sample-2.isle\n"));
        assertEquals("details", HostProcess.plainOutput("\u001B]0;title\u0007details"));
    }
}
