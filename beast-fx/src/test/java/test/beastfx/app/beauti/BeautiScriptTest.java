package test.beastfx.app.beauti;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import beast.base.parser.XMLParser;
import beastfx.app.beauti.BeautiScript;
import beastfx.app.beauti.BeautiScript.Command;
import beastfx.app.beauti.BeautiScript.ScriptException;

/**
 * A script of actions applied to a BEAUti document without the window (issue #396).
 * No window is shown, so these tests share nothing with the tests that click.
 */
public class BeautiScriptTest {

    private static final String DNA = new File(BeautiBase.NEXUS_DIR + "dna.nex").getAbsolutePath();

    @TempDir
    Path dir;

    private String run(String script) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Path file = dir.resolve("script.txt");
        try {
            Files.writeString(file, script);
            new BeautiScript(new PrintStream(bytes, true)).run(file.toFile());
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        return bytes.toString();
    }

    @Test
    public void commandsAreSplitAtSemicolonsWithTheirLines() {
        List<Command> commands = BeautiScript.parse("[ a comment\n over two lines ]\nimport nexus 'a file.nex';\n\nset x.y=1 2;save out.xml;");
        assertEquals(3, commands.size());
        assertEquals(List.of("import", "nexus", "a file.nex"), commands.get(0).words());
        assertEquals(3, commands.get(0).line());
        assertEquals(List.of("set", "x.y", "=", "1", "2"), commands.get(1).words());
        assertEquals(5, commands.get(1).line());
        assertEquals(5, commands.get(2).line());
    }

    @Test
    public void onlyTheBeautiBlockOfANexusFileIsRead() {
        List<Command> commands = BeautiScript.parse("#NEXUS\nbegin data;\n dimensions ntax=2 nchar=1;\nend;\nBegin BEAUti;\n describe;\nEnd;\n");
        assertEquals(1, commands.size());
        assertEquals("describe", commands.get(0).name());
        assertEquals(6, commands.get(0).line());
        assertThrows(ScriptException.class, () -> BeautiScript.parse("#NEXUS\nbegin data;\nend;\n"));
    }

    @Test
    public void aCommandWithoutSemicolonIsAnError() {
        ScriptException e = assertThrows(ScriptException.class, () -> BeautiScript.parse("describe;\nsave out.xml"));
        assertEquals(2, e.line);
    }

    @Test
    public void chooseSetAndEstimateChangeTheFileThatIsSaved() throws Exception {
        run("import nexus '" + DNA + "';\n"
                + "choose substModel = HKY;\n"
                + "choose branchRateModel = RandomLocalClock;\n"
                + "set mcmc.chainLength = 1234567;\n"
                + "set kappa.value = 3.5;\n"
                + "fix kappa;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("chainLength=\"1234567\""), "chain length");
        assertTrue(xml.contains("RandomLocalClockModel"), "clock model");
        assertFalse(xml.contains("StrictClockModel"), "the strict clock is replaced");
        assertTrue(xml.contains("HKY"), "substitution model");
        assertTrue(xml.contains("3.5"), "value of kappa");
        assertFalse(xml.contains("KappaScaler"), "kappa is fixed, so it has no operator");
        // the file is an analysis BEAST can read
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void describeListsTheChoicesAndTheParameters() {
        String text = run("import nexus '" + DNA + "';\ndescribe;\n");
        assertTrue(text.contains("Partitions: [dna]"), text);
        assertTrue(text.contains("treeLikelihood.dna.branchRateModel = StrictClock.c:dna"), text);
        assertTrue(text.contains("RandomLocalClock"), text);
        assertTrue(text.contains("SiteModel.s:dna.substModel"), text);
    }

    @Test
    public void anUnknownTemplateNamesTheLineAndTheTemplatesThereAre() {
        ScriptException e = assertThrows(ScriptException.class,
                () -> run("import nexus '" + DNA + "';\n\nchoose branchRateModel = NoSuchClock;\n"));
        assertEquals(3, e.line);
        assertTrue(e.getMessage().contains("StrictClock") && e.getMessage().contains("RandomLocalClock"), e.getMessage());
    }

    @Test
    public void mistakesAreErrorsWithALine() {
        assertEquals(1, assertThrows(ScriptException.class, () -> run("describe;\n")).line);
        assertEquals(1, assertThrows(ScriptException.class, () -> run("import nexus no_such_file.nex;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run("import nexus '" + DNA + "';\nfrobnicate;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run("import nexus '" + DNA + "';\nset nothing.here = 1;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run("import nexus '" + DNA + "';\nestimate nothing;\n")).line);
        assertEquals(3, assertThrows(ScriptException.class, () -> run("import nexus '" + DNA + "';\ndescribe;\ntemplate Standard;\n")).line);
    }

    @Test
    public void theScriptIsFoundAmongTheArgumentsAndCaptureIsIgnored() {
        assertEquals("a.txt", BeautiScript.scriptArgument(new String[] {"-script", "a.txt"}));
        assertEquals("a.txt", BeautiScript.scriptArgument(new String[] {"a.txt"}));
        // the Mac application always passes -capture, before the arguments of the user
        assertEquals("a.txt", BeautiScript.scriptArgument(new String[] {"-capture", "-script", "a.txt"}));
        assertEquals("a.txt", BeautiScript.scriptArgument(new String[] {"-script", "a.txt", "-capture"}));
        assertEquals(null, BeautiScript.scriptArgument(new String[] {"-script"}));
        assertEquals(null, BeautiScript.scriptArgument(new String[] {"-capture"}));
        assertEquals(null, BeautiScript.scriptArgument(new String[] {"-script", "a.txt", "-template", "Standard"}));
        assertEquals(null, BeautiScript.scriptArgument(new String[] {"-script", "a.txt", "b.txt"}));
    }
}
