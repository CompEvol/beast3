package test.beastfx.app.treeannotator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import beast.base.core.Log;
import beast.base.evolution.tree.Node;
import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeParser;
import beast.base.parser.NexusParser;
import beastfx.app.treeannotator.TreeAnnotator;

/**
 * Trees with unnamed single-child nodes, such as SIEVE trees with a root above a trunk:
 * TreeAnnotator's tree sets collapse them as trees are read (#333).
 */
class TreeAnnotatorSingleChildTest {

    @TempDir
    Path dir;

    private static final String[] BINARY = {
            "(((1:1,2:1)[&rate=0.5]:1,3:2):1,(4:1,5:1):2)",
            "(((1:1,3:1):1,2:2):1,(4:1,5:1):2)",
            "((1:2,(2:1,3:1):1):1,(4:1,5:1):2)",
    };

    /** A NEXUS file of the trees in BINARY, or of each under a single-child root (one also with one inside). */
    private Path nexus(String name, boolean singleChild) throws IOException {
        StringBuilder b = new StringBuilder("#NEXUS\n\nBegin taxa;\n\tDimensions ntax=5;\n\tTaxlabels A B C D E;\nEnd;\n"
                + "Begin trees;\n\tTranslate\n\t\t1 A,\n\t\t2 B,\n\t\t3 C,\n\t\t4 D,\n\t\t5 E\n;\n");
        for (int i = 0; i < BINARY.length; i++) {
            String t = BINARY[i];
            if (singleChild) {
                if (i == 1) {
                    t = t.replace("(1:1,3:1):1", "((1:1,3:1):0.5):0.5");
                }
                t = "(" + t + ":0.5)[&rate=2.0]";
            }
            b.append("tree STATE_").append(i).append(" = ").append(t).append(":0.0;\n");
        }
        b.append("End;\n");
        Path file = dir.resolve(name + ".trees");
        Files.writeString(file, b.toString());
        return file;
    }

    private static List<Tree> read(TreeAnnotator.TreeSet set) throws IOException {
        List<Tree> trees = new ArrayList<>();
        set.reset();
        while (set.hasNext()) {
            trees.add(set.next());
        }
        return trees;
    }

    private static List<TreeAnnotator.TreeSet> treeSets(Path file) throws IOException {
        TreeAnnotator annotator = new TreeAnnotator();
        return List.of(annotator.new FastTreeSet(file.toString(), 0),
                annotator.new MemoryFriendlyTreeSet(file.toString(), 0));
    }

    @Test
    void treeSetsCollapseUnnamedSingleChildNodes() throws IOException {
        List<TreeAnnotator.TreeSet> binarySets = treeSets(nexus("binary", false));
        List<TreeAnnotator.TreeSet> singleSets = treeSets(nexus("single", true));
        for (int s = 0; s < 2; s++) {
            List<Tree> binary = read(binarySets.get(s));
            List<Tree> collapsed = read(singleSets.get(s));
            assertEquals(binary.size(), collapsed.size());
            for (int i = 0; i < binary.size(); i++) {
                Tree b = binary.get(i), c = collapsed.get(i);
                String what = singleSets.get(s).getClass().getSimpleName() + " tree " + i;
                assertEquals(b.getNodeCount(), c.getNodeCount(), what + ": node count");
                for (Node node : c.getNodesAsArray()) {
                    assertTrue(node.getChildCount() == 0 || node.getChildCount() == 2, what + ": binary");
                }
                for (int n = 0; n < c.getNodeCount(); n++) {
                    assertEquals(n, c.getNode(n).getNr(), what + ": node numbering");
                }
                assertEquals(c.getNodeCount() - 1, c.getRoot().getNr(), what + ": root last");
                assertEquals(b.getRoot().getHeight(), c.getRoot().getHeight(), 1e-12, what + ": root is the old root's child");
                assertEquals(b.getRoot().toNewick(), c.getRoot().toNewick(), what + ": same tree");
                assertEquals(b.getID(), c.getID());
            }
            // metadata of the kept nodes is kept
            Node ab = collapsed.get(0).getRoot().getChild(0).getChild(0);
            assertEquals(0.5, ((Number) ab.getMetaData("rate")).doubleValue());
        }
    }

    private Path namedSingleChild() throws IOException {
        Path file = dir.resolve("named.trees");
        Files.writeString(file, "#NEXUS\nBegin trees;\ntree STATE_0 = (((A:1,B:1):1)F:1,(C:1,(D:0.5,E:0.5):0.5):1):0.0;\nEnd;\n");
        return file;
    }

    private static void assertRefusesNamedNode(IllegalArgumentException e) {
        assertTrue(e.getMessage().contains("'F'") && e.getMessage().contains("sampled ancestor"), e.getMessage());
    }

    @Test
    void namedSingleChildNodeIsRefused() throws IOException {
        Path file = namedSingleChild();
        TreeAnnotator annotator = new TreeAnnotator();
        TreeAnnotator.TreeSet set = annotator.new MemoryFriendlyTreeSet(file.toString(), 0);
        set.reset();
        assertRefusesNamedNode(assertThrows(IllegalArgumentException.class, set::next));
        // FastTreeSet reads every tree in its constructor
        assertRefusesNamedNode(assertThrows(IllegalArgumentException.class,
                () -> annotator.new FastTreeSet(file.toString(), 0)));
    }

    /** Runs TreeAnnotator on the trees under a single-child root, as `treeannotator` would, and reads the summary tree. */
    private Tree annotate(String topology, Path target, boolean lowMem) throws Exception {
        Path in = nexus("single", true);
        Path out = dir.resolve("summary-" + topology + "-" + lowMem + ".tree");
        TreeAnnotator annotator = new TreeAnnotator();
        annotator.topologyInput.setValue(topology, annotator);
        if (target != null) {
            annotator.targetInput.setValue(target.toString(), annotator);
        }
        annotator.run(0, lowMem, 0.0, 0.8, in.toString(), out.toString());
        assertTrue(Files.exists(out), "no summary tree written for -topology " + topology);
        NexusParser parser = new NexusParser();
        parser.parseFile(out.toFile());
        Tree summary = parser.trees.get(0);
        assertEquals(9, summary.getNodeCount(), "binary summary tree on 5 taxa");
        for (Node node : summary.getNodesAsArray()) {
            assertTrue(node.getChildCount() == 0 || node.getChildCount() == 2, "binary summary tree");
        }
        return summary;
    }

    @Test
    void mccTreeOfTreesWithASingleChildRoot() throws Exception {
        for (boolean lowMem : new boolean[] {false, true}) {
            Tree summary = annotate("MCC", null, lowMem);
            assertEquals(3.0, summary.getRoot().getHeight(), 1e-9);
        }
    }

    @Test
    void targetTreeWithASingleChildRoot() throws Exception {
        // a target such as SIEVE's MAP tree, with a root above the trunk
        Path target = dir.resolve("target.tree");
        Files.writeString(target, "#NEXUS\nBegin trees;\ntree MAP = ((((A:1,B:1):1,C:2):1,(D:1,E:1):2):0.5):0.0;\nEnd;\n");
        Tree summary = annotate("target", target, false);
        assertEquals(3.0, summary.getRoot().getHeight(), 1e-9);
    }

    @Test
    void newickTargetTreeWithASingleChildRoot() throws Exception {
        Path target = dir.resolve("target.nwk");
        Files.writeString(target, "((((A:1,B:1):1,C:2):1,(D:1,E:1):2):0.5):0.0;\n");
        Tree summary = annotate("target", target, false);
        assertEquals(3.0, summary.getRoot().getHeight(), 1e-9);
    }

    /** Runs TreeAnnotator with the given target tree, expecting it to be refused. */
    private IllegalArgumentException refusedTarget(Path target) throws IOException {
        Path in = nexus("single", true);
        Path out = dir.resolve("refused.tree");
        TreeAnnotator annotator = new TreeAnnotator();
        annotator.topologyInput.setValue("target", annotator);
        if (target != null) {
            annotator.targetInput.setValue(target.toString(), annotator);
        }
        return assertThrows(IllegalArgumentException.class,
                () -> annotator.run(0, false, 0.0, 0.8, in.toString(), out.toString()));
    }

    /** A named single-child node in a target tree is refused with the same message for NEXUS and Newick (#362). */
    @Test
    void namedSingleChildNodeInTargetTreeIsRefused() throws Exception {
        String newick = "((((A:1,B:1):1)F:1,C:2):1,(D:1,E:1):2):0.0;";
        Path nwk = dir.resolve("named.nwk");
        Files.writeString(nwk, newick + "\n");
        Path nex = dir.resolve("named.nex");
        Files.writeString(nex, "#NEXUS\nBegin trees;\ntree MAP = " + newick + "\nEnd;\n");
        for (Path target : List.of(nwk, nex)) {
            IllegalArgumentException e = refusedTarget(target);
            assertRefusesNamedNode(e);
            assertFalse(e.getMessage().contains("  "), "blank tree name: " + e.getMessage());
        }
    }

    /** A target tree that cannot be read, or none at all, stops TreeAnnotator with a message, not a NullPointerException later (#362). */
    @Test
    void unreadableTargetTreeIsReported() throws Exception {
        Path bad = dir.resolve("bad.nwk");
        Files.writeString(bad, "((A:1,B:1):1,(C:2;\n");
        IllegalArgumentException e = refusedTarget(bad);
        assertTrue(e.getMessage().startsWith("Could not read target tree " + bad), e.getMessage());

        e = refusedTarget(null);
        assertTrue(e.getMessage().startsWith("No user target tree specified"), e.getMessage());
    }

    /** A tree with an empty ID is not named in the message (#362). */
    @Test
    void emptyTreeIdIsNotNamed() throws IOException {
        Tree tree = new TreeParser("(((A:1,B:1):1)F:1,C:2):0.0;");
        tree.setID("");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TreeAnnotator.collapseSingleChildNodes(tree));
        assertTrue(e.getMessage().startsWith("Node 'F' has a single child."), e.getMessage());

        // nor in the warning about collapsed unnamed single-child nodes
        Tree unnamed = new TreeParser("(((A:1,B:1):1):1,C:2):0.0;");
        unnamed.setID("");
        TreeAnnotator.TreeSet set = new TreeAnnotator().new TreeSet() {
            @Override public boolean hasNext() { return false; }
            @Override public Tree next() { return collapseSingleChildNodes(unnamed); }
            @Override public void reset() { }
        };
        PrintStream warning = Log.warning;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Log.warning = new PrintStream(buf, true);
        try {
            set.next();
        } finally {
            Log.warning = warning;
        }
        assertTrue(buf.toString().contains("(1 in the first such tree)"), buf.toString());
    }

    /** A NEXUS target file without trees is refused (#362). */
    @Test
    void nexusTargetFileWithoutTreesIsReported() throws Exception {
        Path empty = dir.resolve("empty.nex");
        Files.writeString(empty, "#NEXUS\nBegin trees;\nEnd;\n");
        IllegalArgumentException e = refusedTarget(empty);
        assertTrue(e.getMessage().startsWith("No tree found in target tree file " + empty), e.getMessage());
    }

    /** A target file that does not exist gives an IOException, which main() reports too (#362). */
    @Test
    void missingTargetFileIsReported() throws Exception {
        Path in = nexus("single", true);
        Path missing = dir.resolve("missing.nwk");
        TreeAnnotator annotator = new TreeAnnotator();
        annotator.topologyInput.setValue("target", annotator);
        annotator.targetInput.setValue(missing.toString(), annotator);
        IOException e = assertThrows(IOException.class,
                () -> annotator.run(0, false, 0.0, 0.8, in.toString(), dir.resolve("out.tree").toString()));
        assertTrue(e.getMessage().contains(missing.toString()), e.getMessage());

        Outcome outcome = commandLine("-target", missing.toString(), "-burnin", "0", in.toString(),
                dir.resolve("out.tree").toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: " + missing), outcome.err);
    }

    /** What TreeAnnotator printed to Log.err and its exit status, run as `treeannotator` would be. */
    private record Outcome(int status, String err) { }

    private static Outcome commandLine(String... args) {
        PrintStream err = Log.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Log.err = new PrintStream(buf, true);
        try {
            int status = TreeAnnotator.runCommandLine(args);
            return new Outcome(status, buf.toString());
        } finally {
            Log.err = err;
        }
    }

    /** The command line exits 0 on success and 1 with "Error: <message>" when anything goes wrong (#362). */
    @Test
    void commandLineExitStatus() throws Exception {
        Path in = nexus("single", true);
        Path out = dir.resolve("out.tree");
        Outcome outcome = commandLine("-burnin", "0", in.toString(), out.toString());
        assertEquals(0, outcome.status, outcome.err);
        assertTrue(Files.exists(out));

        // a refused target tree
        Path named = dir.resolve("named.nwk");
        Files.writeString(named, "((((A:1,B:1):1)F:1,C:2):1,(D:1,E:1):2):0.0;\n");
        outcome = commandLine("-target", named.toString(), "-burnin", "0", in.toString(), out.toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: Node 'F' has a single child."), outcome.err);

        // a tree file that cannot be read: these used to print a message and exit 0
        Path missing = dir.resolve("missing.trees");
        outcome = commandLine("-burnin", "0", missing.toString(), out.toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: Could not read tree file " + missing), outcome.err);

        Path refused = namedSingleChild();
        outcome = commandLine("-burnin", "0", refused.toString(), out.toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: Could not read tree file " + refused + ": Node 'F'"), outcome.err);

        // an output file that cannot be written
        outcome = commandLine("-burnin", "0", in.toString(), dir.toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: Could not write annotated tree file " + dir), outcome.err);

        // an option out of range, which used to call System.exit itself
        outcome = commandLine("-burnin", "100", in.toString(), out.toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: burnin percentage is 100"), outcome.err);
    }

    /** An error other than bad input, here a RuntimeException, also exits 1: the launchers would exit 0 (#362). */
    @Test
    void otherErrorsExitWithStatusOne() throws Exception {
        // B is a sampled ancestor, which common ancestor heights cannot summarise
        Path in = dir.resolve("sa.trees");
        Files.writeString(in, "#NEXUS\nBegin trees;\ntree STATE_0 = ((A:1,B:0):1,(C:1,D:1):1):0.0;\nEnd;\n");
        Outcome outcome = commandLine("-burnin", "0", "-height", "CA", in.toString(), dir.resolve("out.tree").toString());
        assertEquals(1, outcome.status);
        assertTrue(outcome.err.contains("Error: The common ancestor height is not"), outcome.err);
    }
}
