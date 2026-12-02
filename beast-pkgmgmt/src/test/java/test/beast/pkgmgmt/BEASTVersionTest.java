package test.beast.pkgmgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import beast.pkgmgmt.BEASTVersion;

/**
 * Checks that release version helpers stay derived from {@link BEASTVersion}'s
 * single VERSION constant.
 */
public class BEASTVersionTest {

    @Test
    public void majorMinorIsPrefixOfFullVersion() {
        BEASTVersion version = BEASTVersion.INSTANCE;
        String full = version.getVersion();
        String majorMinor = version.getMajorMinorVersion();
        assertTrue(full.startsWith(majorMinor), full + " should start with " + majorMinor);
        assertTrue(majorMinor.contains("."), "sanity: at least one dot expected in " + majorMinor);
        assertEquals(2, majorMinor.split("\\.").length, majorMinor);
        // "2.8.0" -> "2.8"
        int secondDot = full.indexOf('.', full.indexOf('.') + 1);
        if (secondDot > 0) {
            assertEquals(full.substring(0, secondDot), majorMinor);
        } else {
            assertEquals(full, majorMinor);
        }
    }

    @Test
    public void versionStringIncludesPrereleaseWhenPresent() {
        BEASTVersion version = BEASTVersion.INSTANCE;
        String vs = version.getVersionString();
        assertTrue(vs.startsWith("v" + version.getVersion()), vs);
        if (version.isPrerelease()) {
            assertTrue(vs.contains(version.getPrereleaseDescription()), vs);
        }
    }
}
