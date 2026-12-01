package test.beastfx.app.beauti;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testfx.framework.junit5.Start;

import beast.pkgmgmt.PackageManager;
import beastfx.app.beauti.BeautiTabPane;
import javafx.stage.Stage;

/**
 * BEAUti starts when an installed package is not loaded (issue #343).
 * <p>
 * The package here needs a package that is not installed, so the load planner excludes it,
 * and its template names a class that does not exist. BEAUti used to merge that template
 * anyway and stop with a NullPointerException in {@code BeautiConfig.setDoc}.
 */
public class BeautiExcludedPackageTest extends BeautiBase {

    @TempDir
    Path dir;

    @Start
    public void start(Stage stage) {
        // nothing to show: the JavaFX toolkit only needs to be running
    }

    @AfterEach
    public void reloadPackages() throws IOException {
        System.clearProperty("BEAST_PACKAGE_PATH");
        PackageManager.loadExternalJarsEvenIfAlreadyLoaded();
    }

    @Test
    public void startsWithoutAPackageThatIsNotLoaded() throws Exception {
        Path pkg = dir.resolve("packages").resolve("BrokenPkg");
        Files.createDirectories(pkg.resolve("fxtemplates"));
        Files.writeString(pkg.resolve("version.xml"), """
                <package name="BrokenPkg" version="1.0.0">
                  <depends on="NoSuchPackage" atleast="1.0.0"/>
                </package>
                """);
        Files.writeString(pkg.resolve("fxtemplates").resolve("Broken.xml"), """
                <beast version='2.0' namespace='beastfx.app.beauti:beastfx.app.inputeditor:beast.base.core'>
                <mergewith point='parametricDistributions'>
                  <subtemplate id='BrokenDist' class='brokenpkg.NoSuchClass' mainid='BrokenDist.$(n)'>
                <![CDATA[
                  <distr id="BrokenDist.$(n)" spec="brokenpkg.NoSuchClass"/>
                ]]>
                  </subtemplate>
                </mergewith>
                </beast>
                """);
        System.setProperty("BEAST_PACKAGE_PATH", pkg.getParent().toString());
        PackageManager.loadExternalJarsEvenIfAlreadyLoaded();
        assertTrue(PackageManager.getExcludedPackages().containsKey("BrokenPkg"),
                "BrokenPkg should not be loaded: " + PackageManager.getExcludedPackages());

        Path out = dir.resolve("out.xml");
        BeautiTabPane.initialise(new String[] {"-template", TEMPLATE_DIR + "/Standard.xml",
                "-nex", NEXUS_DIR + "dna.nex", "-out", out.toString(), "-exitaction", "writexml"});
        assertTrue(Files.exists(out), "BEAUti did not write " + out);
    }
}
