#!/usr/bin/env bash
# build-shared-shell.sh — the SHARED runtime, packaged ONCE
# (handoff §21). Produces `polari-shell-core_<ver>_amd64.deb`:
# a jpackage app-image (bundled JRE + all jars + JCEF natives) at
# /opt/polari-shell, plus a launcher on PATH. Every "native" polari
# or isle app is a THIN launcher .deb that Depends on this and only
# passes `--config` — so N apps cost ONE runtime on disk, not N.
#
#   shells/build-shared-shell.sh [--version 0.1.0] [--output dist]
#                                [--jcef-natives <matching native engine dir>]
#
# Isolated shell (no host pollution): all work under build/.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION=0.1.0
OUTPUT="$ROOT/dist"
NATIVES=""
RUNTIME=""
while [ $# -gt 0 ]; do case "$1" in
    --jcef-natives) NATIVES="$2"; shift 2 ;;
    --runtime-image) RUNTIME="$2"; shift 2 ;;
    --version) VERSION="$2"; shift 2 ;;
    --output) OUTPUT="$2"; shift 2 ;;
    -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
    *) echo "unknown arg: $1" >&2; exit 1 ;;
esac; done
command -v jpackage >/dev/null || { echo "jpackage not found (need JDK 17+)"; exit 1; }

PKG=polari-shell-core
APPDIR=/opt/polari-shell
STAGE="$ROOT/build/shared-shell"
IMG="$STAGE/image"
rm -rf "$STAGE"; mkdir -p "$IMG" "$OUTPUT"

echo "==> 1/4 installDist (all jars + deps into one dir)"
(cd "$ROOT" && ./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx512m :desktop:installDist -q)
DIST="$ROOT/desktop/build/install/desktop"
[ -d "$DIST/lib" ] || { echo "installDist produced no lib/ — build failed"; exit 1; }

echo "==> 2/4 jpackage app-image (bundled runtime, shared by all launchers)"
# jlink a minimal runtime from the modules the app + JavaFX need.
MAINJAR=$(cd "$DIST/lib" && ls desktop*.jar | head -1)
RUNTIME_ARGS=()
if [ -n "$RUNTIME" ]; then
    [ -f "$RUNTIME/lib/server/libjvm.so" ] && [ -f "$RUNTIME/release" ] \
        || { echo "invalid existing Java runtime"; exit 1; }
    RUNTIME_ARGS=(--runtime-image "$RUNTIME")
fi
jpackage \
    "${RUNTIME_ARGS[@]}" \
    --type app-image \
    --name polari-shell \
    --app-version "$VERSION" \
    --input "$DIST/lib" \
    --main-jar "$MAINJAR" \
    --main-class org.polari.shell.desktop.DesktopMain \
    --java-options '-DGDK_BACKEND=x11' \
    --java-options '--add-exports=java.desktop/sun.awt=ALL-UNNAMED' \
    --java-options '--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED' \
    --dest "$IMG"
# The app-image is $IMG/polari-shell/ (bin/polari-shell + lib/runtime)

echo "==> 3/4 lay out the .deb tree ($APPDIR + PATH launcher)"
DEBROOT="$STAGE/deb"
mkdir -p "$DEBROOT$APPDIR" "$DEBROOT/usr/bin" "$DEBROOT/DEBIAN"
cp -a "$IMG/polari-shell/." "$DEBROOT$APPDIR/"
if [ -n "$NATIVES" ]; then
    python3 - "$NATIVES" "$DIST/lib" <<'PYNATIVES'
import json,pathlib,sys,zipfile
natives,lib=map(pathlib.Path,sys.argv[1:])
for name in ('libcef.so','libjcef.so','jcef_helper','icudtl.dat','resources.pak','build_meta.json'):
    if not (natives/name).is_file():raise SystemExit('missing JCEF native file: '+name)
api=next(lib.glob('jcef-api-*.jar'))
with zipfile.ZipFile(api) as jar: expected=json.loads(jar.read('build_meta.json'))
actual=json.loads((natives/'build_meta.json').read_text())
if actual.get('release_tag')!=expected['release_tag'] or actual.get('platform')!='linux-amd64':
    raise SystemExit('JCEF natives do not match the packaged browser API release/architecture')
PYNATIVES
    mkdir -p "$DEBROOT$APPDIR/lib/jcef-natives"
    cp -a "$NATIVES/." "$DEBROOT$APPDIR/lib/jcef-natives/"
    # No per-user browser caches or profiles are ever packaged here.
    chmod -R a+rX "$DEBROOT$APPDIR/lib/jcef-natives"
fi

# a stable launcher name every per-app .deb calls
cp "$ROOT/shells/polari-app-shell.sh" "$DEBROOT/usr/bin/polari-app-shell"
chmod 755 "$DEBROOT/usr/bin/polari-app-shell"
INSTALLED_KB=$(du -sk "$DEBROOT$APPDIR" | cut -f1)
cat > "$DEBROOT/DEBIAN/control" <<EOF
Package: $PKG
Version: $VERSION
Section: web
Priority: optional
Architecture: amd64
Depends: libnss3-tools, openjdk-17-jre | java17-runtime, libgtk-3-0, libnss3, libasound2
Installed-Size: $INSTALLED_KB
Maintainer: Polari <polari@localhost>
Description: Polari/Isle app shell — SHARED runtime
 The JavaFX/JCEF runtime and all common shell code, installed once.
 Per-app launcher packages (polari-app-*, isle-app-*) depend on this
 and only carry a config pointing it at their app URL, so many
 native-feeling apps share one runtime on disk.
EOF

echo "==> 4/4 dpkg-deb build"
DEB="$OUTPUT/${PKG}_${VERSION}_amd64.deb"
dpkg-deb --build --root-owner-group --threads-max=1 "$DEBROOT" "$DEB" >/dev/null
echo "built: $DEB ($(du -h "$DEB" | cut -f1), runtime ${INSTALLED_KB}KB on disk once)"
echo "install: sudo dpkg -i $DEB   (then per-app launchers via build-launcher-deb.sh)"
