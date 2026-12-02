package beast.base.core;

import beast.pkgmgmt.BEASTVersion;

/**
 * Version information for the beast-base module.
 * <p>
 * Extends {@link BEASTVersion} so callers that need a beast-base type can use
 * {@link #INSTANCE}. Release version constants live only in {@link BEASTVersion};
 * edit that class when cutting a release.
 * <p>
 * To cut a final release, set {@code PRERELEASE} to {@code null} in
 * {@link BEASTVersion}.
 */
public class BEASTVersion2 extends BEASTVersion {

    /** Shadows {@link BEASTVersion#INSTANCE} so callers get a {@code BEASTVersion2}. */
    public static final BEASTVersion2 INSTANCE = new BEASTVersion2();
}
