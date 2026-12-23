package beast.base.spec.evolution.speciation;


import java.util.Arrays;

import org.apache.commons.numbers.gamma.LogGamma;

import beast.base.core.BEASTInterface;
import beast.base.core.Description;
import beast.base.core.Input;
import beast.base.core.Input.Validate;
import beast.base.core.Log;
import beast.base.evolution.speciation.SpeciesTreeDistribution;
import beast.base.evolution.tree.*;
import beast.base.inference.State;
import beast.base.inference.StateNode;
import beast.base.spec.domain.PositiveReal;
import beast.base.spec.type.RealScalar;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;



// From Gernhard 2008, Yule density (p; conditioned on n nodes) should be:
// double p = 0.0;
// p = lambda^(n-1) * exp(-lambda*rootHeight);
// for (int i = 1; i < n; i++) {
//    p *= exp(-lambda*height[i])
// }

/**
 * Yule pure-birth speciation model.
 * Models a constant rate of speciation (birth) with no extinction (death),
 * providing a prior on tree topology and node heights.
 */
@Description("Pure birth model (i.e. no deaths)")
public class YuleModel extends SpeciesTreeDistribution {
    final public Input<RealScalar<? extends PositiveReal>> birthDiffRateParameterInput =
            new Input<>("birthDiffRate", "birth difference rate parameter, lambda - mu in birth/death model (diversification rate)", Validate.REQUIRED);
    final public Input<RealScalar<? extends PositiveReal>> originHeightParameterInput =
            new Input<>("originHeight", "the height of the point of origin of the process");
    final public Input<Boolean> conditionalOnRootInput =
            new Input<>("conditionalOnRoot", "Whether to condition on the root (default false)", false);

    protected final static String[] TYPES = {"labeled", "unscaled", "timesonly", "oriented"};

    final public Input<String> typeInput =
            new Input<>("type", "the constant of the density, one of " + Arrays.toString(TYPES) + ". "
                    + "labeled (default): the density of the labelled tree, topology and node ages, which "
                    + "integrates to 1 over labelled trees as the coalescent priors do, so that tree priors "
                    + "can be compared and averaged. "
                    + "timesonly: the density of the node ages alone, summed over the n!(n-1)!/2^(n-1) ranked "
                    + "labelled topologies. "
                    + "unscaled: timesonly without its n! (the default before 2.8.0). "
                    + "oriented: unscaled times n.",
                    "labeled", TYPES);

    /**
     * The constant of the density, relative to the density f of the labelled tree.
     */
    public enum TreeType {
        UNSCALED,     // no coefficient: f n!(n-1)!/2^(n-1) / n!
        TIMESONLY,    // n!: the node ages alone, summed over the ranked labelled topologies
        ORIENTED,     // n
        LABELED,      // 2^(n-1)/(n-1)!: the labelled tree, integrates to 1 over labelled trees
                      // conditional on root: 2^(n-1)/n!(n-1)
                      // conditional on origin: 2^(n-1)/n!
    }

    protected TreeType type = TreeType.LABELED;

    protected boolean conditionalOnRoot;
    protected boolean conditionalOnOrigin;

    @Override
    public void initAndValidate() {
        super.initAndValidate();
        conditionalOnRoot = conditionalOnRootInput.get();
        conditionalOnOrigin = originHeightParameterInput.get() != null;

        if (conditionalOnRoot && conditionalOnOrigin) {
            throw new RuntimeException("ERROR: Cannot condition on both root and origin.");
        }

        final String typeName = typeInput.get().toLowerCase();
        if (typeName.equals("unscaled")) {
            type = TreeType.UNSCALED;
        } else if (typeName.equals("timesonly")) {
            type = TreeType.TIMESONLY;
        } else if (typeName.equals("oriented")) {
            type = TreeType.ORIENTED;
        } else if (typeName.equals("labeled")) {
            type = TreeType.LABELED;
        } else {
            throw new IllegalArgumentException("type '" + typeName + "' is not recognized. Should be one of labeled, unscaled, timesonly and oriented.");
        }

        // make sure that all tips are at the same height,
        // otherwise this Yule Model is not appropriate
        TreeInterface tree = treeInput.get();
        if (tree == null) {
            tree = treeIntervalsInput.get().treeInput.get();
        }
        if (!TreeUtils.isUltrametric(tree)) {
            Log.warning.println("WARNING: This model (tree prior) cannot handle dated tips. " +
                    "Please select a tree prior which can, otherwise " +
                    "results may be invalid.");
        }
    }

    @Override
    public double calculateTreeLogLikelihood(final TreeInterface tree) {
        return calculateTreeLogLikelihood(tree, 1, 0);
    }

    protected double calculateTreeLogLikelihood(final TreeInterface tree, final double rho, final double a) {

        if (conditionalOnOrigin && tree.getRoot().getHeight() > originHeightParameterInput.get().get())
            return Double.NEGATIVE_INFINITY;

        final int taxonCount = tree.getLeafNodeCount();
        final double r = birthDiffRateParameterInput.get().get();

        double logL = logTreeProbability(taxonCount, r, rho, a);

        final Node[] nodes = tree.getNodesAsArray();
        for (int i = taxonCount; i < nodes.length; i++) {
            assert (!nodes[i].isLeaf());
            logL += calcLogNodeProbability(nodes[i], r, rho, a, taxonCount);
        }

        return logL;
    }

    /**
     * calculate contribution of the tree to the log likelihood
     *
     * @param taxonCount
     * @param r          relative birth rate (birth rate - death rate)
     * @param rho        parameter in Gernhard 2008 birth death model
     * @param a          death/birth rates ratio
     * @return
     */
    protected double logTreeProbability(final int taxonCount, double r, double rho, double a) {
        double c1 = logCoeff(taxonCount);
        if (conditionalOnOrigin) {
            final double height = originHeightParameterInput.get().get();
            c1 += (taxonCount - 1) * calcLogConditioningTerm(height, r, rho, a);
        } else if (!conditionalOnRoot) {
            c1 += (taxonCount - 1) * Math.log(r * rho) + taxonCount * Math.log(1 - a);
        }
        return c1;
    }

    /**
     * The log of the constant of the density for the tree type. With the default type, labeled,
     * the density is that of the labelled tree and integrates to 1 over labelled trees: over the
     * n!(n-1)!/2^(n-1) ranked labelled topologies and the node ages in increasing order (with
     * conditionalOnRoot, over the trees with the given root age).
     *
     * @param taxonCount
     * @return
     */
    protected double logCoeff(final int taxonCount) {
        switch (type) {
            case UNSCALED:
                break;
            case TIMESONLY:
                return LogGamma.value(taxonCount + 1);
            case ORIENTED:
                return Math.log(taxonCount);
            case LABELED: {
                final double two2nm1 = (taxonCount - 1) * Math.log(2.0);
                if (conditionalOnRoot) {
                    return two2nm1 - Math.log(taxonCount - 1) - LogGamma.value(taxonCount + 1);
                } else if (conditionalOnOrigin) {
                    return two2nm1 - LogGamma.value(taxonCount + 1);
                } else {
                    return two2nm1 - LogGamma.value(taxonCount);
                }
            }
        }
        return 0.0;
    }

    /**
     * contribution of a single node to the log likelihood
     * r = relative birth rate (birth rate - death rate)
     * rho = rho parameter in Gernhard 2008 birth death model
     * a = death rate relative to birth rate
     *
     * @param node
     * @param r
     * @param rho
     * @param a
     * @param taxonCount
     * @return
     */
    protected double calcLogNodeProbability(Node node, double r, double rho, double a, int taxonCount) {
        final double height = node.getHeight();

        if (conditionalOnRoot && node.isRoot()) {
            return (taxonCount - 2) * calcLogConditioningTerm(height, r, rho, a);
        }

        final double mrh = -r * height;
        final double z = Math.log(rho + ((1 - rho) - a) * Math.exp(mrh));
        double l = -2 * z + mrh;

        if (!conditionalOnOrigin && !conditionalOnRoot && node.isRoot())
            l += mrh - z;

        return l;

    } // calcLogNodeProbability

    //    public boolean includeExternalNodesInLikelihoodCalculation() {
//        return false;
//    }
    // r = birth - death
    // a = death/birth
    double calcLogConditioningTerm(double height, double r, double rho, double a) {
        final double ca = 1 - a;
        final double erh = Math.exp(r * height);
        if (erh != 1.0) {
            return Math.log(r * ca * (rho + ca / (erh - 1)));
        } else {  // use exp(x)-1 = x for x near 0
            return Math.log(ca * (r * rho + ca / height));
        }
    }

    @Override
    protected boolean requiresRecalculation() {
//        return super.requiresRecalculation()
//                || birthDiffRateParameterInput.get().somethingIsDirty()
//                || (conditionalOnOrigin && originHeightParameterInput.get().somethingIsDirty());
        boolean birthDirty = false;
        boolean originDirty = false;

        if (birthDiffRateParameterInput.get() instanceof StateNode birthDiffRate) {
            birthDirty = birthDiffRate.somethingIsDirty();
        }
        if (conditionalOnOrigin && originHeightParameterInput.get() instanceof StateNode originHeight) {
            originDirty = originHeight.somethingIsDirty();
        }

        return super.requiresRecalculation() || birthDirty || (conditionalOnOrigin && originDirty);
    }

    @Override
    public boolean canHandleTipDates() {
        return false;
    }


    @Override
    public void validateInputs() {
        if (conditionalOnRootInput.get()) {
            // make sure there is an MRCAPrior on the root
            TreeInterface tree = treeInput.get();
            int n = tree.getTaxonset().getTaxonCount();
            boolean found = false;
            for (BEASTInterface o : ((BEASTInterface) tree).getOutputs()) {
                if (o instanceof MRCAPrior) {
                    MRCAPrior prior = (MRCAPrior) o;
                    int n2 = prior.taxonsetInput.get().taxonsetInput.get().size();
                    if (n2 == n) {
                        found = true;
                    }
                }
            }
            if (!found) {
                Log.warning("WARNING: There must be an MRCAPrior on the root when conditionalOnRoot=true, but could not find any");
            }
        }

        super.validateInputs();
    }

    /**
     * Sampling only implemented for no-origin case currently.
     */
    @Override
    public void sample(State state, Random random) {

        if (sampledFlag)
            return;

        sampledFlag = true;

        // Cause conditional parameters to be sampled

        sampleConditions(state, random);

        Tree tree = (Tree) treeInput.get();
        RealScalar<? extends PositiveReal> birthRate = birthDiffRateParameterInput.get();

        // Simulate tree conditional on new parameters

        List<Node> activeLineages = new ArrayList<>();
        for (Node oldLeaf : tree.getExternalNodes()) {
            Node newLeaf = new Node(oldLeaf.getID());
            newLeaf.setNr(oldLeaf.getNr());
            newLeaf.setHeight(0.0);
            activeLineages.add(newLeaf);
        }

        int nextNr = activeLineages.size();

        double t = 0.0;
        while (activeLineages.size() > 1) {
            int k = activeLineages.size();
            double a = birthRate.get() * k;

            t += -Math.log(random.nextDouble())/a;

            Node node1 = activeLineages.get(random.nextInt(k));
            Node node2;
            do {
                node2 = activeLineages.get(random.nextInt(k));
            } while (node2.equals(node1));

            Node newParent = new Node();
            newParent.setNr(nextNr++);
            newParent.setHeight(t);
            newParent.addChild(node1);
            newParent.addChild(node2);

            activeLineages.remove(node1);
            activeLineages.remove(node2);
            activeLineages.add(newParent);
        }

        tree.assignFromWithoutID(new Tree(activeLineages.get(0)));
    }

    @Override
    public List<String> getConditions() {
        List<String> conditions = new ArrayList<>();
        if (birthDiffRateParameterInput.get() instanceof BEASTInterface beastInterface) {
            conditions.add(beastInterface.getID());
        }

        return conditions;
    }

    @Override
    public List<String> getArguments() {
        List<String> arguments = new ArrayList<>();
        arguments.add(treeInput.get().getID());

        return arguments;
    }
}
