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
 * BEAUti reads templates only from the package copies that are loaded (issue #343).
 * <p>
 * Each test installs a package copy that is not loaded, with a template naming a class
 * that does not exist. BEAUti used to merge that template anyway and stop with a
 * NullPointerException in {@code BeautiConfig.setDoc}.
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

    /** a package that needs a package that is not installed, so the planner excludes it */
    @Test
    public void startsWithoutAnExcludedPackage() throws Exception {
        Path packages = dir.resolve("packages");
        writePackage(packages.resolve("BrokenPkg"), "BrokenPkg", "1.0.0",
                "<depends on=\"NoSuchPackage\" atleast=\"1.0.0\"/>", true);
        startBeauti(packages.toString());
    }

    /** an older copy of a package that is loaded: the planner does not use it */
    @Test
    public void startsWithAnOlderCopyOfALoadedPackage() throws Exception {
        Path packages = dir.resolve("packages");
        writePackage(packages.resolve("TwoCopies-1.0.0"), "TwoCopies", "1.0.0", "", true);
        writePackage(packages.resolve("TwoCopies-2.0.0"), "TwoCopies", "2.0.0", "", false);
        startBeauti(packages.toString());
    }

    private static void writePackage(Path pkg, String name, String version, String depends,
            boolean brokenTemplate) throws IOException {
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("version.xml"), "<package name=\"" + name + "\" version=\"" + version
                + "\">\n" + depends + "\n</package>\n");
        if (!brokenTemplate) {
            return;
        }
        Files.createDirectories(pkg.resolve("fxtemplates"));
        Files.writeString(pkg.resolve("fxtemplates").resolve(name + ".xml"), """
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
    }

    private void startBeauti(String packagePath) throws Exception {
        System.setProperty("BEAST_PACKAGE_PATH", packagePath);
        PackageManager.loadExternalJarsEvenIfAlreadyLoaded();

        Path out = dir.resolve("out.xml");
        BeautiTabPane.initialise(new String[] {"-template", TEMPLATE_DIR + "/Standard.xml",
                "-nex", NEXUS_DIR + "dna.nex", "-out", out.toString(), "-exitaction", "writexml"});
        assertTrue(Files.exists(out), "BEAUti did not write " + out);
    }
}
