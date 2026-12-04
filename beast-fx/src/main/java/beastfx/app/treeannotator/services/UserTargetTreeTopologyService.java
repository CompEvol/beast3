package beastfx.app.treeannotator.services;


import java.io.File;
import java.io.IOException;
import java.io.PrintStream;

import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeParser;
import beast.base.parser.NexusParser;
import beast.base.util.FileUtils;
import beastfx.app.treeannotator.TreeAnnotator;
import beastfx.app.treeannotator.TreeAnnotator.TreeSet;

public class UserTargetTreeTopologyService implements TopologySettingService {

	/**
	 * @throws IllegalArgumentException if no target tree is given, or it cannot be read, or it
	 * has a named single-child node: the message says which (#362)
	 */
	@Override
	public Tree setTopology(TreeSet treeSet, PrintStream progressStream, TreeAnnotator annotator) throws IOException {
		String targetTreeFileName = annotator.targetInput.get();
        if (targetTreeFileName == null || targetTreeFileName.isBlank()) {
            throw new IllegalArgumentException("No user target tree specified: give one with -target, "
                    + "or choose another -topology.");
        }
        progressStream.println("Reading user specified target tree, " + targetTreeFileName);

        String tree = FileUtils.load(targetTreeFileName);

        Tree targetTree;
        if (tree.trim().startsWith("#NEXUS")) {
        	NexusParser parser2 = new NexusParser();
        	parser2.parseFile(new File(targetTreeFileName));
        	if (parser2.trees == null || parser2.trees.isEmpty()) {
        		throw new IllegalArgumentException("No tree found in target tree file " + targetTreeFileName);
        	}
        	targetTree = parser2.trees.get(0);
        } else {
            TreeParser parser2 = new TreeParser();
            parser2.isLabelledNewickInput.setValue(true, parser2);
            parser2.newickInput.setValue(tree, parser2);
            try {
                // not initByName, which prints the stack trace and wraps the message
                parser2.initAndValidate();
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Could not read target tree " + targetTreeFileName
                        + ": " + e.getMessage(), e);
            }
            targetTree = parser2;
        }
        // collapsed like the tree set's trees, so the clades match (#333); outside the parsing, so
        // a named single-child node is refused with the same message for NEXUS and Newick (#362)
        return TreeAnnotator.collapseSingleChildNodes(targetTree);
	}


	final static public String SERVICE_NAME = "target";

	@Override
	public String getServiceName() {
		return SERVICE_NAME;
	}

	@Override
	public String getDescription() {
		return "User target tree";
	}
}
