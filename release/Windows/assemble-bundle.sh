#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# assemble-bundle.sh — Assemble, verify, and package a BEAST 3 Windows bundle.
#
# Uses jpackage --type app-image with --add-launcher to produce one native .exe
# per tool (beast.exe, beauti.exe, treeannotator.exe, …) placed directly at
# the bundle root so users can double-click any tool to launch it.
#
# Strategy:
#   1. jpackage (from PATH) creates a temp app-image named beast/ (--name beast).
#      --runtime-image bundles $JRE_DIR (Zulu JRE+FX) directly as runtime/,
#      bypassing jlink. --add-launcher adds one .exe per additional tool.
#   2. The app-image is renamed to BUNDLE/ within DEST so exe files, app/, and
#      runtime/ all land directly under BEAST.v<VERSION>/.
#   3. beast-base-*.jar and beast-fx-*.jar are removed from app/ — they must NOT
#      sit on the boot module path. Their package ZIPs are placed in app/packages/
#      so BeastLauncher seeds them into ~/.beast/2.8/ on first run and loads them
#      as plugin ModuleLayers, allowing core patch releases without a new launcher.
#   4. All .cfg files in app/ are patched to module-path mode (inline sed).
#
# --main-jar is used (not --module) to avoid jlink failing on automatic modules
# (e.g. antlr4-runtime has no module-info). Module resolution at runtime is handled
# by the cfg patch (--module-path=$APPDIR --add-modules=ALL-MODULE-PATH in [JavaOptions]).
#
# Required env vars:
#   VERSION       Release version, e.g. 2.8.0
#   JRE_DIR       Zulu JRE+FX 25 home — used as --runtime-image for jpackage.
#                 Does not need to contain jpackage; jpackage is resolved from PATH.
#
# Optional env vars:
#   REPO_ROOT     Repo root directory (default: auto-detected from script location)
#   DEST          Output parent directory (default: <release>/dist)
#   OS_ARCH       Bundle label used in zip name (default: Windows.x86_64)
#
# Output:
#   $DEST/BEAST.v<VERSION>/
#     beast.exe, beauti.exe, treeannotator.exe, …   ← double-clickable launchers
#     app/          ← boot-layer JARs (beast-pkgmgmt + deps) + patched .cfg files
#     app/packages/ ← beast-base and beast-fx as package ZIPs (seeded on first run)
#     runtime/      ← bundled JRE  (runtime/bin/java.exe)
#     bat/      ← .bat CLI launchers
#     examples/, version.xml, README.txt, LICENSE.txt
#   $DEST/BEAST.v<VERSION>.<OS_ARCH>.zip
# ─────────────────────────────────────────────────────────────────────────────
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
RELEASE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="${REPO_ROOT:-$(cd "$SCRIPT_DIR/../.." && pwd)}"
VERSION="${VERSION:?ERROR: VERSION is required. Example: VERSION=2.8.0 bash assemble-bundle.sh}"
JRE_DIR="${JRE_DIR:?ERROR: JRE_DIR is required — set it to the Zulu JRE+FX 25 home for the target platform}"
DEST="${DEST:-$RELEASE_DIR/dist}"
OS_ARCH="${OS_ARCH:-Windows.x86_64}"

# CI (release-bundles.yml) passes VERSION from pom.xml with -SNAPSHOT stripped, and the
# Mac script takes it from version.xml, which this bundle ships. Stop if the two
# disagree, so the three platforms are built with the same version.
XML_VERSION=$(sed -n 's/^<package .*version="\([^"]*\)".*/\1/p' "$REPO_ROOT/version.xml" | head -n 1)
if [ "$XML_VERSION" != "$VERSION" ]; then
    echo "ERROR: VERSION is ${VERSION}, but version.xml has version ${XML_VERSION:-<none found>}." >&2
    echo "       Make pom.xml (without -SNAPSHOT) and version.xml agree before releasing." >&2
    exit 1
fi

STAGING="$RELEASE_DIR/staging-${OS_ARCH}"
BUNDLE="$DEST/BEAST.v${VERSION}"
ZIP="$DEST/BEAST.v${VERSION}.${OS_ARCH}.zip"

echo "==> Assembling BEAST ${VERSION} for ${OS_ARCH}"
echo "    JRE_DIR:     ${JRE_DIR}"
echo "    Output:      ${BUNDLE}"

# ── Cleanup trap ──────────────────────────────────────────────────────────────
# LAUNCHERS_DIR is set in Step 2 and cleared after jpackage consumes it.
# The trap handles both normal and error exits.
LAUNCHERS_DIR=
trap 'rm -rf "$STAGING" ${LAUNCHERS_DIR:+"$LAUNCHERS_DIR"}' EXIT

# ── Validate inputs ───────────────────────────────────────────────────────────
if [ ! -d "$JRE_DIR" ]; then
    echo "ERROR: JRE_DIR path does not exist: $JRE_DIR" >&2
    exit 1
fi
if ! jpackage --version >/dev/null 2>&1; then
    echo "ERROR: jpackage not found on PATH — install JDK+FX before running this script" >&2
    exit 1
fi

# ── Step 1: Stage JARs ────────────────────────────────────────────────────────
echo ""
echo "==> Step 1: Staging JARs..."

FX_JAR=$(find "$REPO_ROOT/beast-fx/target" -maxdepth 1 -name "beast-fx-*.jar" \
    ! -name "*-sources*" ! -name "*-javadoc*" ! -name "*-tests*" | head -1)
[ -n "$FX_JAR" ] || { echo "ERROR: beast-fx JAR not found — run mvn package first." >&2; exit 1; }
MVN_VER=$(basename "$FX_JAR" | sed 's/^beast-fx-//;s/\.jar$//')
MAIN_JAR="beast-pkgmgmt-${MVN_VER}.jar"

rm -rf "$STAGING"
mkdir -p "$STAGING"
cp "$FX_JAR" "$STAGING/"
# JavaFX and jdk-jsobject JARs are excluded: the bundled Zulu JRE+FX already provides
# javafx.* and jdk.jsobject as platform modules in lib/modules. Platform modules always
# take precedence over module-path JARs, so staging them is redundant (~46 MB wasted).
find "$REPO_ROOT/beast-fx/target/lib" -name "*.jar" \
    ! -name "javafx-*" ! -name "jdk-jsobject-*" \
    -exec cp {} "$STAGING/" \;

if [ ! -f "$STAGING/$MAIN_JAR" ]; then
    echo "ERROR: main JAR not found in staging: $MAIN_JAR" >&2
    exit 1
fi

# DensiTree — include in staging so jpackage places it in app/ alongside BEAST JARs
DENSITREE_FOUND=false
DENSITREE_JAR="$RELEASE_DIR/common/tools/DensiTree.jar"
if [ -f "$DENSITREE_JAR" ]; then
    cp "$DENSITREE_JAR" "$STAGING/"
    DENSITREE_FOUND=true
    echo "    + DensiTree.jar added to staging"
else
    echo "    WARNING: DensiTree.jar not found — no densitree.exe, and densitree.bat will not work"
fi

JAR_COUNT=$(find "$STAGING" -name "*.jar" | wc -l | tr -d ' ')
echo "    Staged ${JAR_COUNT} JARs (main: ${MAIN_JAR})"

# ── Step 2: Generate per-launcher properties files for --add-launcher ─────────
echo ""
echo "==> Step 2: Generating launcher properties files..."
LAUNCHERS_DIR=$(mktemp -d)

# Common JVM flags shared by every launcher. Each call to _launcher() writes
# the per-launcher lines first (main-class, optional arguments) then appends
# the shared java-options so they don't need to be repeated six times.
# jpackage gives an extra launcher the main launcher's --arguments (-window, meant for
# beast.exe only) unless it sets its own, and each tool opens its window only when it
# gets no arguments: so a launcher without arguments= gets an empty one (#354).
_launcher() {
    local file=$1; shift
    local has_arguments=false line
    for line in "$@"; do
        case "$line" in arguments=*) has_arguments=true ;; esac
    done
    {
        printf '%s\n' "$@"
        $has_arguments || printf 'arguments=\n'
        printf 'java-options=-Xss256m -Xmx8g -Duser.language=en -Dfile.encoding=UTF-8\n'
    } > "$file"
}

_launcher "$LAUNCHERS_DIR/beauti.properties" \
    "main-class=beast.pkgmgmt.launcher.BeautiLauncher" \
    "arguments=-capture"
_launcher "$LAUNCHERS_DIR/treeannotator.properties" \
    "main-class=beast.pkgmgmt.launcher.TreeAnnotatorLauncher"
_launcher "$LAUNCHERS_DIR/logcombiner.properties" \
    "main-class=beast.pkgmgmt.launcher.LogCombinerLauncher"
_launcher "$LAUNCHERS_DIR/applauncher.properties" \
    "main-class=beast.pkgmgmt.launcher.AppLauncherLauncher"
# No packagemanager launcher: it is a command-line tool, run from bat/packagemanager.bat,
# like bin/packagemanager on Mac and Linux (no packagemanager.exe or PackageManager.app).
# No loganalyser launcher either (#340): LogAnalyser prints its result to the console,
# which an exe without --win-console does not have; run it from bat/loganalyser.bat,
# like bin/loganalyser on Mac and Linux (no LogAnalyser.app).

# DensiTree (#340): a standalone JAR, not a BEAST module, so not _launcher(): its own
# main JAR and heap, as DensiTree.app on Mac and bat/densitree.bat. The empty
# arguments= stops jpackage giving it the main launcher's -window, as _launcher()
# does for the others (#354). Step 5 patches
# densitree.cfg to classpath mode with DensiTree.jar alone.
DENSITREE_LAUNCHER=()
if $DENSITREE_FOUND; then
    # Git Bash converts paths on jpackage's command line, not in this file: give the
    # icon as C:/... (cygpath -m; forward slashes, as backslashes escape in properties)
    DENSITREE_ICO="$RELEASE_DIR/common/tools/DensiTree.ico"
    command -v cygpath >/dev/null 2>&1 && DENSITREE_ICO=$(cygpath -m "$DENSITREE_ICO")
    printf '%s\n' \
        "main-jar=DensiTree.jar" \
        "main-class=viz.DensiTree" \
        "icon=$DENSITREE_ICO" \
        "java-options=-Xmx4g -Duser.language=en -Dfile.encoding=UTF-8" \
        "arguments=" \
        > "$LAUNCHERS_DIR/densitree.properties"
    DENSITREE_LAUNCHER=(--add-launcher "densitree=$LAUNCHERS_DIR/densitree.properties")
fi

# ── Step 3: jpackage app-image ────────────────────────────────────────────────
# --name beast → primary exe is beast.exe; --add-launcher adds one exe per tool.
# --runtime-image copies $JRE_DIR (Zulu JRE+FX) into runtime/ as-is (no jlink).
# jpackage writes to DEST/beast/ (named after --name); Step 4 renames it to
# BUNDLE/ so all output stays within DEST and no cross-filesystem move is needed.
echo ""
echo "==> Step 3: Running jpackage..."
mkdir -p "$DEST"
rm -rf "$BUNDLE" "$DEST/beast"

jpackage --type app-image \
    --name            "beast" \
    --app-version     "$VERSION" \
    --input           "$STAGING" \
    --main-jar        "$MAIN_JAR" \
    --main-class      "beast.pkgmgmt.launcher.BeastLauncher" \
    --java-options    "-Xss256m" \
    --java-options    "-Xmx8g" \
    --java-options    "-Duser.language=en" \
    --java-options    "-Dfile.encoding=UTF-8" \
    --arguments       "-window" \
    --runtime-image   "$JRE_DIR" \
    --icon            "$RELEASE_DIR/common/icons/beast.ico" \
    --dest            "$DEST" \
    --add-launcher    "beauti=$LAUNCHERS_DIR/beauti.properties" \
    --add-launcher    "treeannotator=$LAUNCHERS_DIR/treeannotator.properties" \
    --add-launcher    "logcombiner=$LAUNCHERS_DIR/logcombiner.properties" \
    --add-launcher    "applauncher=$LAUNCHERS_DIR/applauncher.properties" \
    ${DENSITREE_LAUNCHER[@]+"${DENSITREE_LAUNCHER[@]}"}

rm -rf "$LAUNCHERS_DIR"; LAUNCHERS_DIR=  # consumed; clear so EXIT trap skips it

# ── Step 4: Rename app-image to BUNDLE/ ───────────────────────────────────────
# jpackage created DEST/beast/ — rename it to BUNDLE/ (BEAST.v<VERSION>/) so
# exe files, app/, and runtime/ all live at the versioned bundle root.
echo ""
echo "==> Step 4: Renaming app-image to bundle root..."
mv "$DEST/beast" "$BUNDLE"
echo "    Exe files at bundle root: $(find "$BUNDLE" -maxdepth 1 -name '*.exe' | wc -l | tr -d ' ')"

# ── Step 4a: Remove core modules from boot module path ───────────────────────
# beast.base and beast.fx must NOT sit on the boot module path — they ship as
# user-installable packages (seeded below), loaded as plugin module layers so
# the package manager can upgrade them in place.
echo ""
echo "==> Step 4a: Removing beast-base/beast-fx from app/ (plugin layer modules)..."
rm -f "$BUNDLE/app"/beast-base-*.jar "$BUNDLE/app"/beast-fx-*.jar
echo "    Removed. Remaining JARs: $(find "$BUNDLE/app" -name '*.jar' | wc -l | tr -d ' ')"

# ── Step 4b: Bundle core package zips for first-run seeding ──────────────────
# On first launch BeastLauncher.seedBundledPackage() extracts these into the
# user package dir, where they are loaded as plugin module layers.
echo ""
echo "==> Step 4b: Bundling core package zips into app/packages/..."
mkdir -p "$BUNDLE/app/packages"
BASE_PKG_ZIP=$(find "$REPO_ROOT/beast-base/target" -maxdepth 1 -name "BEAST.base.package.v*.zip" | head -1)
APP_PKG_ZIP=$(find "$REPO_ROOT/beast-fx/target"   -maxdepth 1 -name "BEAST.app.package.v*.zip"  | head -1)
for PKG_ZIP in "$BASE_PKG_ZIP" "$APP_PKG_ZIP"; do
    if [ -z "$PKG_ZIP" ]; then
        echo "ERROR: a core package zip was not found (run 'mvn package' first)" >&2
        exit 1
    fi
    cp "$PKG_ZIP" "$BUNDLE/app/packages/"
    echo "    Bundled $(basename "$PKG_ZIP") into app/packages/"
done
# the packages bundled with the release (#248), pinned in release/bundled-packages.tsv
bash "$REPO_ROOT/release/common/fetch-bundled-packages.sh" "$BUNDLE/app/packages/"

# ── Step 4c: Bundle the Maven resolver into app/resolver/ ────────────────────
# The resolver (#297), written by beast-pkgmgmt's copy-resolver execution, goes on
# the classpath (app.classpath in the .cfg files, -cp in bat/), not the module path:
# Maven's own jars split packages, which stops the JVM at start on the module path.
# app/resolver/ is a subdirectory, which the module path ($APPDIR) does not scan.
echo ""
echo "==> Step 4c: Bundling the Maven resolver into app/resolver/..."
RESOLVER_SRC="$REPO_ROOT/beast-pkgmgmt/target/resolver"
if ! ls "$RESOLVER_SRC"/*.jar >/dev/null 2>&1; then
    echo "ERROR: Maven resolver JARs not found in $RESOLVER_SRC (run 'mvn package' first)" >&2
    exit 1
fi
mkdir -p "$BUNDLE/app/resolver"
cp "$RESOLVER_SRC"/*.jar "$BUNDLE/app/resolver/"
echo "    Bundled $(ls "$BUNDLE/app/resolver" | wc -l | tr -d ' ') Maven resolver JARs into app/resolver/"

# ── Step 5: Patch all .cfg files to module-path mode ─────────────────────────
# jpackage emits classpath-mode cfg when --main-jar is used. Three transforms:
#   1. Delete app.classpath= (all JARs go on module-path, not classpath)
#   2. app.mainclass=<cls> → app.mainmodule=beast.pkgmgmt/<cls> (module-path launch)
#   3. Inject --module-path=$APPDIR and --add-modules=ALL-MODULE-PATH (plus the
#      JavaFX + jdk.jsobject modules) into [JavaOptions] so module descriptors
#      (provides/requires) resolve at runtime.
# $APPDIR is jpackage's own placeholder; the native launcher resolves it at runtime.
# JavaFX and jdk.jsobject MUST be named explicitly: the JavaFX JARs are not on the
# module path (they were excluded from staging) — they come from the bundled JRE+FX
# as platform modules, which ALL-MODULE-PATH does not pull in. The launcher loads
# beast.fx as a plugin ModuleLayer; beast.fx requires javafx.graphics/controls, so
# without these the GUI apps fail module resolution and never open a window.
# The Maven resolver (#297) is the exception to 1.: its jars in app/resolver/ go back
# on the classpath, one app.classpath line per jar (no wildcard), with
# --add-reads=beast.pkgmgmt=ALL-UNNAMED so beast.pkgmgmt can use them, and
# java.compiler in --add-modules because the resolver needs javax.tools, which a
# module launch does not resolve by itself.
echo ""
echo "==> Step 5: Patching .cfg files to module-path mode..."
RESOLVER_CP_LINES=$(mktemp)
for jar in "$BUNDLE/app/resolver/"*.jar; do
    echo "app.classpath=\$APPDIR\\resolver\\$(basename "$jar")"
done > "$RESOLVER_CP_LINES"
for cfg in "$BUNDLE/app/"*.cfg; do
    # densitree.cfg (#340) stays in classpath mode: DensiTree is not a module and loads
    # no BEAST packages, so no module path and no resolver. jpackage puts every JAR of
    # the input on its classpath; keep DensiTree.jar alone.
    if [ "$(basename "$cfg")" = "densitree.cfg" ]; then
        sed -i -e '/^app\.classpath=/{/DensiTree\.jar/!d;}' "$cfg"
        continue
    fi
    # Only the beast launcher loads the BEAGLE JNI library.
    NATIVE_ACCESS="javafx.graphics,javafx.media,javafx.web"
    [ "$(basename "$cfg")" = "beast.cfg" ] && NATIVE_ACCESS="$NATIVE_ACCESS,beagle"
    sed -i \
        -e '/^app\.classpath/d' \
        -e 's|^app\.mainclass=\(.*\)|app.mainmodule=beast.pkgmgmt/\1|' \
        -e '/^\[JavaOptions\]/a java-options=--module-path=$APPDIR\njava-options=--add-modules=ALL-MODULE-PATH,java.compiler,javafx.controls,javafx.fxml,javafx.swing,javafx.web,jdk.jsobject\njava-options=--add-reads=beast.pkgmgmt=ALL-UNNAMED\njava-options=--enable-native-access='"$NATIVE_ACCESS" \
        "$cfg"
    awk -v f="$RESOLVER_CP_LINES" '{ print } /^\[Application\][[:space:]]*$/ { while ((getline l < f) > 0) print l; close(f) }' \
        "$cfg" > "$cfg.new"
    mv "$cfg.new" "$cfg"
done
rm -f "$RESOLVER_CP_LINES"

# ── Step 6: Copy bat/ CLI launchers ──────────────────────────────────────────
echo ""
echo "==> Step 6: Copying bat/ launchers from Windows/bat/..."
WINBIN_DIR="$SCRIPT_DIR/bat"
[ -d "$WINBIN_DIR" ] || { echo "ERROR: bat/ not found at $WINBIN_DIR" >&2; exit 1; }
mkdir -p "$BUNDLE/bat"
cp "$WINBIN_DIR/"*.bat "$BUNDLE/bat/"

# ── Step 7: Extract examples from the BEAST.base and BEAST.app package zips ─────
# The bundle-root examples/ are extracted from the same package zip seeded into
# the user dir (app/packages/), so the example set has a single source of truth
# (beast-base/src/assembly/package.xml) and the bundle-root and packaged copies
# cannot drift. BEAST.app adds examples/beastfx/ (XMLs needing beast-fx classes,
# from beast-fx/src/assembly/package.xml). The bundle-root copy is kept so `beast -validate examples/...`
# works from the install dir before first-run seeding.
echo ""
echo "==> Step 7: Extracting examples from $(basename "$BASE_PKG_ZIP") and $(basename "$APP_PKG_ZIP")..."
# Extract the full zip to a temp dir then copy examples/ — avoids unzip glob
# portability issues where 'examples/*' may not match subdirs on some platforms.
# Which subdirs are included/excluded is controlled by the include patterns in
# beast-base/src/assembly/package.xml (beast2vs1/ and legacy/ are excluded).
for PKG_ZIP in "$BASE_PKG_ZIP" "$APP_PKG_ZIP"; do
    EXAMPLES_TMP=$(mktemp -d)
    unzip -o -q "$PKG_ZIP" -d "$EXAMPLES_TMP"
    if [ -d "$EXAMPLES_TMP/examples" ]; then
        cp -r "$EXAMPLES_TMP/examples/." "$BUNDLE/examples/"
    fi
    rm -rf "$EXAMPLES_TMP"
done
EXAMPLE_COUNT=$(find "$BUNDLE/examples" -name "*.xml" | wc -l | tr -d ' ')
echo "    Extracted ${EXAMPLE_COUNT} example XML files"

# ── Step 8: Copy version.xml and docs ────────────────────────────────────────
echo ""
echo "==> Step 8: Copying version.xml and docs..."
cp "$REPO_ROOT/version.xml" "$BUNDLE/"
[ -f "$RELEASE_DIR/common/README.txt"  ] && cp "$RELEASE_DIR/common/README.txt"  "$BUNDLE/"
[ -f "$RELEASE_DIR/common/LICENSE.txt" ] && cp "$RELEASE_DIR/common/LICENSE.txt" "$BUNDLE/"

# ── Cleanup staging ───────────────────────────────────────────────────────────
rm -rf "$STAGING"

# ── Step 9: Verify bundle ─────────────────────────────────────────────────────
echo ""
echo "==> Step 9: Verifying bundle..."
PASS=0; FAIL=0
_ok()   { echo "  [ok]  $*"; PASS=$((PASS + 1)); }
_fail() { echo "  [FAIL] $*"; FAIL=$((FAIL + 1)); }

for f in beast.exe beauti.exe treeannotator.exe logcombiner.exe applauncher.exe \
          runtime/bin/java.exe app version.xml examples; do
    [ -e "$BUNDLE/$f" ] && _ok "$f present" || _fail "$f MISSING"
done
[ ! -e "$BUNDLE/packagemanager.exe" ] \
    && _ok "no packagemanager.exe (bat/packagemanager.bat only)" \
    || _fail "packagemanager.exe present — the package manager ships only as bat/packagemanager.bat"
[ ! -e "$BUNDLE/loganalyser.exe" ] \
    && _ok "no loganalyser.exe (bat/loganalyser.bat only)" \
    || _fail "loganalyser.exe present — LogAnalyser ships only as bat/loganalyser.bat"

for f in applauncher.bat beast.bat beauti.bat densitree.bat \
          loganalyser.bat logcombiner.bat packagemanager.bat treeannotator.bat; do
    [ -e "$BUNDLE/bat/$f" ] && _ok "bat/$f present" || _fail "bat/$f MISSING"
done

# one .cfg per exe: beast, beauti, treeannotator, logcombiner, applauncher, and densitree
CFG_EXPECTED=5
$DENSITREE_FOUND && CFG_EXPECTED=6
CFG_COUNT=$(find "$BUNDLE/app" -name "*.cfg" | wc -l | tr -d ' ')
[ "$CFG_COUNT" -eq "$CFG_EXPECTED" ] \
    && _ok "app/ has ${CFG_COUNT} .cfg files" \
    || _fail "app/ has ${CFG_COUNT} .cfg files, expected ${CFG_EXPECTED}"

grep -q 'app.mainmodule' "$BUNDLE/app/beast.cfg" \
    && _ok "app/beast.cfg patched to module-path mode" \
    || _fail "app/beast.cfg not patched — still classpath mode"

# only beast.exe starts with -window: an extra launcher that inherits it does not open
# its window (#354)
grep -q '^arguments=-window' "$BUNDLE/app/beast.cfg" \
    && _ok "app/beast.cfg starts BEAST with -window" \
    || _fail "app/beast.cfg lacks arguments=-window"
CFG_WINDOW=""
for cfg in "$BUNDLE/app/"*.cfg; do
    [ "$(basename "$cfg")" = "beast.cfg" ] && continue
    grep -q '^arguments=-window' "$cfg" && CFG_WINDOW="$CFG_WINDOW $(basename "$cfg")"
done
[ -z "$CFG_WINDOW" ] \
    && _ok "no other .cfg file has beast.exe's -window" \
    || _fail ".cfg files with beast.exe's -window:$CFG_WINDOW"

[ -z "$(find "$BUNDLE/app" -maxdepth 1 -name 'beast-base-*.jar' -o -name 'beast-fx-*.jar' 2>/dev/null)" ] \
    && _ok "beast-base/beast-fx removed from app/ (plugin layer only)" \
    || _fail "beast-base or beast-fx JAR still on boot module path in app/"

RES_SRC_COUNT=$(ls "$REPO_ROOT/beast-pkgmgmt/target/resolver"/*.jar | wc -l | tr -d ' ')
RES_COUNT=$(find "$BUNDLE/app/resolver" -name "*.jar" 2>/dev/null | wc -l | tr -d ' ')
[ "$RES_COUNT" -gt 0 ] && [ "$RES_COUNT" -eq "$RES_SRC_COUNT" ] \
    && _ok "app/resolver/ has ${RES_COUNT} Maven resolver JARs" \
    || _fail "app/resolver/ has ${RES_COUNT} JARs, expected ${RES_SRC_COUNT}"
[ -z "$(find "$BUNDLE/app" -maxdepth 1 -name 'maven-*.jar' 2>/dev/null)" ] \
    && _ok "no Maven resolver JARs on the module path (app/)" \
    || _fail "Maven resolver JARs in app/ — their split packages stop the JVM at start"
CFG_NO_RESOLVER=""
for cfg in "$BUNDLE/app/"*.cfg; do
    [ "$(basename "$cfg")" = "densitree.cfg" ] && continue  # not a BEAST launcher, checked below
    if ! grep -q -- '--add-reads=beast.pkgmgmt=ALL-UNNAMED' "$cfg" \
            || [ "$(grep -c '^app\.classpath=.*resolver' "$cfg")" -ne "$RES_COUNT" ]; then
        CFG_NO_RESOLVER="$CFG_NO_RESOLVER $(basename "$cfg")"
    fi
done
[ -z "$CFG_NO_RESOLVER" ] \
    && _ok "all .cfg files put the ${RES_COUNT} Maven resolver JARs on the classpath" \
    || _fail ".cfg files without the Maven resolver classpath:${CFG_NO_RESOLVER}"
grep -q -- '--add-reads beast.pkgmgmt=ALL-UNNAMED' "$BUNDLE/bat/packagemanager.bat" \
    && _ok "bat/packagemanager.bat puts the Maven resolver on the classpath" \
    || _fail "bat/packagemanager.bat lacks --add-reads beast.pkgmgmt=ALL-UNNAMED"
[ -z "$(find "$BUNDLE/app" -name '*SNAPSHOT*' 2>/dev/null)" ] \
    && _ok "no SNAPSHOT JARs or package zips in app/" \
    || _fail "SNAPSHOT files in app/: $(find "$BUNDLE/app" -name '*SNAPSHOT*' | xargs -n1 basename | tr '\n' ' ')"

PKG_COUNT=$(find "$BUNDLE/app/packages" -name "*.zip" 2>/dev/null | wc -l | tr -d ' ')
# the two core packages plus the bundled packages of release/bundled-packages.tsv
PKG_EXPECTED=$((2 + $(grep -cv '^#\|^[[:space:]]*$' "$REPO_ROOT/release/bundled-packages.tsv")))
[ "$PKG_COUNT" -eq "$PKG_EXPECTED" ] \
    && _ok "app/packages/ has ${PKG_COUNT} package zip(s)" \
    || _fail "app/packages/ has ${PKG_COUNT} package zips, expected ${PKG_EXPECTED}"

SPEC_COUNT=$(find "$BUNDLE/examples" -maxdepth 1 -name "*.xml" 2>/dev/null | wc -l | tr -d ' ')
[ "$SPEC_COUNT" -gt 0 ] \
    && _ok "examples/ has ${SPEC_COUNT} beast3 XML files" \
    || _fail "examples/ is empty — no XML files copied"

FX_EXAMPLE_COUNT=$(find "$BUNDLE/examples/beastfx" -maxdepth 1 -name "*.xml" 2>/dev/null | wc -l | tr -d ' ')
[ "$FX_EXAMPLE_COUNT" -gt 0 ] \
    && _ok "examples/beastfx/ has ${FX_EXAMPLE_COUNT} beast3 XML files" \
    || _fail "examples/beastfx/ is empty — BEAST.app package zip has no examples"

if $DENSITREE_FOUND; then
    [ -f "$BUNDLE/app/DensiTree.jar" ] \
        && _ok "app/DensiTree.jar present" \
        || _fail "app/DensiTree.jar MISSING"
    [ -e "$BUNDLE/densitree.exe" ] \
        && _ok "densitree.exe present" \
        || _fail "densitree.exe MISSING"
    DT_CFG="$BUNDLE/app/densitree.cfg"
    if [ -f "$DT_CFG" ] && grep -q '^app\.mainclass=viz\.DensiTree' "$DT_CFG" \
            && [ "$(grep -c '^app\.classpath=' "$DT_CFG")" -eq 1 ] \
            && grep -q '^app\.classpath=.*DensiTree\.jar' "$DT_CFG" \
            && ! grep -q -- '--module-path\|^app\.mainmodule\|^arguments=' "$DT_CFG"; then
        _ok "app/densitree.cfg runs viz.DensiTree from DensiTree.jar alone (classpath mode, no -window)"
    else
        _fail "app/densitree.cfg is not classpath mode with DensiTree.jar alone: $(tr '\n' ' ' 2>/dev/null < "$DT_CFG")"
    fi
else
    [ ! -e "$BUNDLE/densitree.exe" ] \
        && _ok "no densitree.exe (DensiTree.jar not found)" \
        || _fail "densitree.exe present without DensiTree.jar"
fi

if command -v file >/dev/null 2>&1; then
    _FILE_OUT=$(file "$BUNDLE/runtime/bin/java.exe" 2>/dev/null || true)
    echo "$_FILE_OUT" | grep -qE "PE32\+.*x86-64" \
        && _ok "runtime/bin/java.exe is Windows x86-64" \
        || _fail "runtime/bin/java.exe arch mismatch — expected PE32+ x86-64, got: $_FILE_OUT"
else
    _ok "runtime/bin/java.exe arch check skipped (file command not available)"
fi

_FX_DLL=$(find "$BUNDLE/runtime/bin" -name "javafx*.dll" 2>/dev/null | head -1)
[ -n "$_FX_DLL" ] \
    && _ok "JavaFX native libs present in runtime/bin/ (.dll)" \
    || _fail "no JavaFX native libs (javafx*.dll) found in runtime/bin/"

if [ "$FAIL" -gt 0 ]; then
    echo "==> FAILED: ${FAIL} check(s) failed, ${PASS} passed — aborting."
    exit 1
fi
echo "==> All ${PASS} checks passed."

# ── Step 10: Create zip ───────────────────────────────────────────────────────
echo ""
echo "==> Step 10: Creating zip..."
(cd "$DEST"
 if command -v 7z >/dev/null 2>&1; then
     7z a -tzip "$(basename "$ZIP")" "BEAST.v${VERSION}" > /dev/null
 else
     powershell -Command \
       "Compress-Archive -Path 'BEAST.v${VERSION}' -DestinationPath '$(basename "$ZIP")' -Force"
 fi)
SIZE=$(du -sh "$ZIP" | cut -f1)

echo ""
echo "==> Done."
echo "    Bundle: $BUNDLE"
echo "    Archive: $ZIP ($SIZE)"
