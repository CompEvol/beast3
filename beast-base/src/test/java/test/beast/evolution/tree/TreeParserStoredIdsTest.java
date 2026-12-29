package test.beast.evolution.tree;

import beast.base.evolution.tree.Node;
import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeParser;
import beast.base.inference.State;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The tips of a TreeParser tree keep their ids when a move is rejected: the stored nodes have the
 * ids of the nodes.
 */
public class TreeParserStoredIdsTest {

    private static Map<String, Double> tipHeights(Tree tree) {
        Map<String, Double> heights = new TreeMap<>();
        for (Node leaf : tree.getExternalNodes()) heights.put(leaf.getID(), leaf.getHeight());
        return heights;
    }

    @Test
    public void testIdsAfterRestore() {
        // the tips are not in alphabetical order in the Newick string: A, E, B, C, D
        Tree tree = new TreeParser("((((A:0.7,E:0.4):0.3,B:0.5):1.0,C:0.8):0.5,D:0.5);", false);
        Map<String, Double> before = tipHeights(tree);

        State state = new State();
        state.initByName("stateNode", tree);
        state.initialise();

        // a move that is rejected
        state.store(1);
        Node root = tree.getRoot();
        root.setHeight(root.getHeight() + 1.0);
        state.restore();

        assertEquals(before, tipHeights(tree));
    }
}
