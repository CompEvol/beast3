package test.beastfx.app.treeannotator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
            assertTrue(!e.getMessage().contains("  "), "blank tree name: " + e.getMessage());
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
    void emptyTreeIdIsNotNamed() {
        Tree tree = new TreeParser("(((A:1,B:1):1)F:1,C:2):0.0;");
        tree.setID("");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TreeAnnotator.collapseSingleChildNodes(tree));
        assertTrue(e.getMessage().startsWith("Node 'F' has a single child."), e.getMessage());
    }
}
