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

    /** Four sequences whose names end in a date, as a FASTA file. */
    private String dated() throws Exception {
        Path fasta = dir.resolve("dated.fasta");
        Files.writeString(fasta, ">a|2000\nACGTACGTAC\n>b|2001.5\nACGTACGTAA\n>c|2003\nACGAACGTAC\n>d|2004\nACGTTCGTAC\n");
        return fasta.toString();
    }

    @Test
    public void datesAreTakenFromTheTaxonNames() throws Exception {
        run("import fasta nucleotide '" + dated() + "';\n"
                + "dates after-last=| direction=backward;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("id=\"dateTrait.t:dated\""), "the tree has a date trait");
        assertTrue(xml.contains("traitname=\"date-backward\""), "direction");
        assertTrue(xml.contains("a|2000=2000") && xml.contains("b|2001.5=2001.5"), "dates");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void datesAreReadFromAFileAndOtherLinesAreNotUsed() throws Exception {
        Path dates = dir.resolve("dates.tsv");
        Files.writeString(dates, "taxon\tdate\tnote\na|2000\t2000-03-01\tx\nb|2001.5\t2001-06-30\tx\nc|2003\t2003-01-01\tx\nd|2004\t2004-12-31\tx\n");
        run("import fasta nucleotide '" + dated() + "';\n"
                + "dates file='" + dates + "' format=yyyy-M-dd unit=year;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("traitname=\"date-forward\""), "forward by default");
        assertTrue(xml.contains("dateFormat=\"yyyy-M-dd\""), "format");
        assertTrue(xml.contains("a|2000=2000-03-01,b|2001.5=2001-06-30"), "the second column, in the order of the taxa");
        assertFalse(xml.contains("taxon=date"), "the header line is not a taxon");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void treepriorReplacesTheTreePrior() throws Exception {
        run("import fasta nucleotide '" + dated() + "';\n"
                + "dates after-last=|;\n"
                + "treeprior CoalescentExponentialPopulation;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("ExponentialGrowth"), "population model");
        assertTrue(xml.contains("growthRate.t:dated"), "its parameters are in the analysis");
        assertFalse(xml.contains("YuleModel"), "the Yule prior is replaced, with its operators");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
        ScriptException e = assertThrows(ScriptException.class,
                () -> run("import fasta nucleotide '" + dated() + "';\ntreeprior HKY;\n"));
        assertEquals(2, e.line);
        assertTrue(e.getMessage().contains("CoalescentConstantPopulation") && !e.getMessage().contains("LogNormal"), e.getMessage());
    }

    @Test
    public void aTipsOnlyPriorSamplesTheDateOfItsTips() throws Exception {
        run("import fasta nucleotide '" + dated() + "';\n"
                + "dates after-last=|;\n"
                + "treeprior CoalescentConstantPopulation;\n"
                + "taxset oldest = 'a|2000';\n"
                + "mrca oldest tipsonly;\n"
                + "prior oldest = Uniform lower=1999.5 upper=2000.5;\n"
                + "set tipDatesSampler.oldest.weight = 7;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("id=\"oldest.prior\"") && xml.contains("tipsonly=\"true\""), "the prior");
        assertTrue(xml.contains("value=\"1999.5\"") && xml.contains("value=\"2000.5\""), "bounds of its distribution");
        assertTrue(xml.contains("id=\"tipDatesSampler.oldest\"") && xml.contains("TipDatesRandomWalker"), "the operator on the date");
        assertTrue(xml.contains("weight=\"7.0\""), "its weight");
        assertTrue(xml.contains("<log idref=\"oldest.prior\"/>"), "the prior is logged");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void theKindOfAnMrcaPriorIsOneOfTheAddPriorButton() throws Exception {
        // the kind by its name in the dialog of the button; that of BEAUti is the one without kind
        String start = "import fasta nucleotide '" + dated() + "';\ndates after-last=|;\ntaxset oldest = 'a|2000';\n";
        run(start + "mrca oldest tipsonly kind='MRCA prior';\nsave named.xml;\n");
        String xml = Files.readString(dir.resolve("named.xml"));
        assertTrue(xml.contains("id=\"oldest.prior\"") && xml.contains("tipsonly=\"true\""), "the prior");
        assertTrue(xml.contains("id=\"tipDatesSampler.oldest\"") && xml.contains("TipDatesRandomWalker"), "the operator on the date");
        new XMLParser().parseFile(dir.resolve("named.xml").toFile());
        ScriptException e = assertThrows(ScriptException.class, () -> run(start + "mrca oldest tipsonly kind='No such prior';\n"));
        assertEquals(4, e.line);
        assertTrue(e.getMessage().contains("the kinds are") && e.getMessage().contains("MRCA prior"), e.getMessage());
        e = assertThrows(ScriptException.class, () -> run(start + "mrca oldest kind;\n"));
        assertTrue(e.getMessage().contains("[kind=KIND]"), e.getMessage());
    }

    @Test
    public void anMrcaPriorWithoutTipsonlyHasNoOperatorOnDates() throws Exception {
        run("import fasta nucleotide '" + dated() + "';\n"
                + "taxset pair = 'a|2000' 'b|2001.5';\n"
                + "mrca pair monophyletic;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertTrue(xml.contains("id=\"pair.prior\"") && xml.contains("monophyletic=\"true\""), "the prior");
        assertFalse(xml.contains("TipDatesRandomWalker"), "no operator on dates");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void priorReplacesTheDistributionOfAParameterAndSetsItsValues() throws Exception {
        run("import nexus '" + DNA + "';\n"
                + "choose substModel = HKY;\n"
                + "prior kappa = LogUniform lower=0.01 upper=50;\n"
                + "save out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        int at = xml.indexOf("<LogUniform id=\"KappaPrior.s:dna\"");
        assertTrue(at > 0, "the prior keeps its id and has the new distribution");
        assertTrue(xml.indexOf("param=\"@kappa.s:dna\"", at) > 0, "and its parameter");
        assertTrue(xml.contains("value=\"0.01\"") && xml.contains("value=\"50.0\""), "values of the distribution");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
        ScriptException e = assertThrows(ScriptException.class,
                () -> run("import nexus '" + DNA + "';\nchoose substModel = HKY;\nprior kappa = YuleModel;\n"));
        assertEquals(3, e.line);
        assertTrue(e.getMessage().contains("LogNormal") && !e.getMessage().contains("available: Beta, Binomial, BirthDeathModel"), e.getMessage());
    }

    @Test
    public void mistakesInDatesTaxsetMrcaAndPriorAreErrorsWithALine() throws Exception {
        String start = "import fasta nucleotide '" + dated() + "';\n";
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "dates unit=year;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "dates after-last=| file=x.tsv;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "dates after-last=| unit=week;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "dates after-last=_;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "dates file=no_such_file.tsv;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "taxset s = 'a|2000' nobody;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "mrca s;\n")).line);
        assertEquals(3, assertThrows(ScriptException.class, () -> run(start + "taxset s = 'a|2000';\nmrca s sometimes;\n")).line);
        assertEquals(2, assertThrows(ScriptException.class, () -> run(start + "prior nothing = Uniform;\n")).line);
        assertEquals(4, assertThrows(ScriptException.class,
                () -> run(start + "taxset s = 'a|2000';\nmrca s tipsonly;\nprior s = Uniform nosuchinput=1;\n")).line);
    }

    /** Two alignments of the same four taxa, in files first.fasta and second.fasta. */
    private String two() throws Exception {
        String[] taxa = {"a", "b", "c", "d"};
        String[][] sites = {{"ACGTACGTAC", "ACGTACGTAA", "ACGAACGTAA", "TCGAACGTAA"}, {"GGTTCCAA", "GGTTCCAT", "GGTACCAT", "GCTACCAT"}};
        String script = "";
        for (int k = 0; k < 2; k++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < taxa.length; i++) {
                b.append('>').append(taxa[i]).append('\n').append(sites[k][i]).append('\n');
            }
            Path file = dir.resolve(k == 0 ? "first.fasta" : "second.fasta");
            Files.writeString(file, b.toString());
            script += "import fasta nucleotide '" + file.toAbsolutePath() + "';\n";
        }
        return script;
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    public void linkTreeGivesThePartitionsOneTreeAndUnlinkGivesEachItsOwn() throws Exception {
        run(two() + "save apart.xml;\n");
        String apart = Files.readString(dir.resolve("apart.xml"));
        assertEquals(1, count(apart, "id=\"Tree.t:first\""), "a tree of the first partition");
        assertEquals(1, count(apart, "id=\"Tree.t:second\""), "and one of the second");

        run(two() + "link tree first second;\nsave linked.xml;\n");
        String linked = Files.readString(dir.resolve("linked.xml"));
        assertEquals(1, count(linked, "id=\"Tree.t:first\""), "the tree of the first partition");
        assertFalse(linked.contains("Tree.t:second"), "the tree of the second partition is not in the analysis: "
                + linked.lines().filter(l -> l.contains("t:second")).map(String::strip).toList());
        assertFalse(linked.contains(".t:second"), "nor its tree prior, its parameters and its operators");
        assertTrue(linked.contains("id=\"SiteModel.s:second\"") && linked.contains(".c:second"), "the site model and the clock are its own");
        assertTrue(count(linked, "@Tree.t:first") + count(linked, "idref=\"Tree.t:first\"") >= 2, "both likelihoods are on it");
        new XMLParser().parseFile(dir.resolve("linked.xml").toFile());

        // with no partition named, all of them; unlink gives back the analysis of two trees
        run(two() + "link tree;\nunlink tree second;\nsave again.xml;\n");
        String again = Files.readString(dir.resolve("again.xml"));
        assertEquals(1, count(again, "id=\"Tree.t:second\""), "the second partition has its tree again");
        assertTrue(again.contains("YuleModel.t:second"), "and its tree prior");
        new XMLParser().parseFile(dir.resolve("again.xml").toFile());
    }

    @Test
    public void linkSiteAndLinkClockShareTheModelOfTheFirstPartition() throws Exception {
        run(two() + "link site first second;\nlink clock first second;\nsave out.xml;\n");
        String xml = Files.readString(dir.resolve("out.xml"));
        assertFalse(xml.contains(".s:second"), "one site model");
        assertFalse(xml.contains(".c:second"), "one clock model");
        assertEquals(1, count(xml, "id=\"Tree.t:second\""), "the trees are apart");
        new XMLParser().parseFile(dir.resolve("out.xml").toFile());
    }

    @Test
    public void mistakesInLinkAreErrorsWithALine() throws Exception {
        String two = two();
        ScriptException e = assertThrows(ScriptException.class, () -> run(two + "link tree first third;\n"));
        assertEquals(3, e.line);
        assertTrue(e.getMessage().contains("first, second"), e.getMessage());
        e = assertThrows(ScriptException.class, () -> run(two + "link branch first second;\n"));
        assertTrue(e.getMessage().contains("site|clock|tree"), e.getMessage());
        e = assertThrows(ScriptException.class, () -> run(two + "link tree first;\n"));
        assertTrue(e.getMessage().contains("two partitions"), e.getMessage());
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
