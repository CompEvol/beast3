package beast.base.core;

import beast.pkgmgmt.BEASTVersion;

/**
 * Version information for the beast-base module, which ships in the BEAST.base package.
 * <p>
 * {@link BEASTVersion} is the version of beast-pkgmgmt, the launcher, which is part of the
 * installed application. The package manager can upgrade the BEAST.base package in place
 * without upgrading the launcher, so the two versions can differ: after a BEAST.base point
 * release, this class gives the new version and {@link BEASTVersion} the installed one. That
 * is why this class overrides the version instead of inheriting it (added in BEAST 2.4.1, so
 * the apps report the package's version: CompEvol/beast2#548).
 * <p>
 * Which to use:
 * <ul>
 * <li>this class, for the version of BEAST, BEAUti and the other apps: window titles, About
 * dialogs, messages, and the version written into XML or other output;</li>
 * <li>{@link BEASTVersion}, for package management: the package manager, package repository
 * and package app launcher dialogs, and package dependency checks.</li>
 * </ul>
 * <p>
 * Both classes are set at each release (see RELEASING.md). To cut a final release, set
 * {@code PRERELEASE} to {@code null} in both.
 */
public class BEASTVersion2 extends BEASTVersion {

    /** Shadows {@link BEASTVersion#INSTANCE} so callers get the beast-base version. */
    public static final BEASTVersion2 INSTANCE = new BEASTVersion2();

    /**
     * Version string: assumed to be in format x.x.x
     */
    private static final String VERSION = "2.8.0";

    private static final String DATE_STRING = "2002-2026";

    /**
     * Pre-release label appended to the version string (e.g. "beta1", "rc1").
     * Set to {@code null} for a final release.
     */
    private static final String PRERELEASE = "rc4";

    @Override
	public String getVersion() {
        return VERSION;
    }

    @Override
    public boolean isPrerelease() {
        return PRERELEASE != null && !PRERELEASE.isEmpty();
    }

    @Override
    public String getPrereleaseDescription() {
        return PRERELEASE;
    }

    @Override
	public String getVersionString() {
        return "v" + VERSION + (isPrerelease() ? " " + PRERELEASE : "");
    }

    @Override
	public String getDateString() {
        return DATE_STRING;
    }
}
