#!/usr/bin/env bash
# Portable entry point: do not load build-host jpackage/libapplauncher.so.
# Prefer the bundled JVM when usable; use a supported system JVM otherwise.
set -uo pipefail
APPDIR="${POLARI_SHELL_HOME:-/opt/polari-shell}"
JAVA=""
for candidate in "$APPDIR/lib/runtime/bin/java" /usr/bin/java; do
    [[ -x "$candidate" ]] || continue
    version="$("$candidate" -version 2>&1)" || continue
    major="$(printf '%s\n' "$version" | sed -nE 's/.*version "([0-9]+).*/\1/p' | head -1)"
    [[ "$major" =~ ^[0-9]+$ && "$major" -ge 17 ]] || continue
    JAVA="$candidate"; break
done
fail(){
    printf 'Polari shell: %s\n' "$*" >&2
    if [[ -n "${DISPLAY:-}" ]] && command -v zenity >/dev/null 2>&1; then
        zenity --error --title='Polari shell could not start' --text="$*" 2>/dev/null || true
    fi
    exit 1
}
[[ -n "$JAVA" ]] || fail 'No working Java 17+ runtime. Install the supported system Java package and retry.'
[[ -f "$APPDIR/lib/app/desktop.jar" ]] || fail "Shell application files are missing at $APPDIR/lib/app. Reinstall the matching shell package."
if [[ "${1:-}" == --diagnose ]]; then
    printf 'java=%s\napp_dir=%s\n' "$JAVA" "$APPDIR"
    "$JAVA" -version
    exit $?
fi
umask 077
STATE="${XDG_STATE_HOME:-$HOME/.local/state}/polari-shell"
mkdir -p "$STATE" || fail 'Cannot create the shell diagnostic directory.'
LOG="$STATE/startup.log"
# Rotate one previous launch; do not grow an unbounded log on small devices.
[[ ! -f "$LOG" ]] || mv -f "$LOG" "$STATE/startup.previous.log"
"$JAVA" -DGDK_BACKEND=x11 \
    --add-exports=java.desktop/sun.awt=ALL-UNNAMED \
    --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED \
    -cp "$APPDIR/lib/app/*" org.polari.shell.desktop.DesktopMain "$@" 2>"$LOG"
status=$?
if [[ "$status" -ne 0 ]]; then
    printf 'Polari shell exited with status %s. See %s\n' "$status" "$LOG" >&2
    if [[ -n "${DISPLAY:-}" ]] && command -v zenity >/dev/null 2>&1; then
        zenity --error --title='Polari shell stopped' --text="The shell exited with status $status. Diagnostic log: $LOG" 2>/dev/null || true
    fi
fi
exit "$status"
