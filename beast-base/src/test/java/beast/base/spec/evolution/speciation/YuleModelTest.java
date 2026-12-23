package beast.base.spec.evolution.speciation;


import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeParser;
import beast.base.spec.domain.PositiveReal;
import beast.base.spec.inference.parameter.RealScalarParam;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Created by Denise on 16.11.16.
 */
public class YuleModelTest  {

    @Test
    public void testYule() {

        YuleModel bdssm =  new YuleModel();

        Tree tree1 = new TreeParser("((A:1.0,B:1.0):1.0,C:2.0);",false);
        bdssm.setInputValue("tree", tree1);
        bdssm.setInputValue("type", "unscaled");   // the product of the node-age densities, no constant

        bdssm.setInputValue("birthDiffRate", new RealScalarParam<>(10, PositiveReal.INSTANCE));
        bdssm.setInputValue("originHeight", new RealScalarParam<>(10, PositiveReal.INSTANCE));

        bdssm.initAndValidate();

        double logP1 = bdssm.calculateTreeLogLikelihood(tree1);

        double logP1alt = calcAltYuleLogP(tree1, 10, 10);
        assertEquals(0.0, logP1-logP1alt);



        Tree tree = new TreeParser("((A:1.0,B:1.0):2.0,C:3.0);",false);
        bdssm.setInputValue("tree", tree);

        bdssm.setInputValue("birthDiffRate", new RealScalarParam<>(10, PositiveReal.INSTANCE));
        bdssm.setInputValue("originHeight", new RealScalarParam<>(10, PositiveReal.INSTANCE));


        bdssm.initAndValidate();

        double logP2 = bdssm.calculateTreeLogLikelihood(tree);

        assertEquals(logP1-logP2,10.0);

    }

    /**
     * The default type, labeled, is the density of the labelled tree: on
     * ((A:1.0,B:1.0):0.5,C:1.5) with birth rate 0.5 it is b^2 e^{-2 b x_root} e^{-b x_1} times
     * n! / R, with R = n!(n-1)!/2^(n-1) = 3 ranked labelled topologies, the value proved in
     * phylolean (yule_dens_eq) to be the density that integrates to 1 over labelled trees.
     */
    @Test
    public void testDefaultIsTheLabelledTreeDensity() {
        Tree tree = new TreeParser("((A:1.0,B:1.0):0.5,C:1.5);", false);
        YuleModel yule = new YuleModel();
        yule.initByName("tree", tree, "birthDiffRate", new RealScalarParam<>(0.5, PositiveReal.INSTANCE));
        assertEquals(-2.693147180559945, yule.calculateTreeLogLikelihood(tree), 1e-12);

        YuleModel unscaled = new YuleModel();
        unscaled.initByName("tree", tree, "type", "unscaled",
                "birthDiffRate", new RealScalarParam<>(0.5, PositiveReal.INSTANCE));
        // unscaled exceeds labeled by (n-1)!/2^(n-1) = 1/2
        assertEquals(-2.693147180559945 + Math.log(0.5), unscaled.calculateTreeLogLikelihood(tree), 1e-12);
    }

    /**
     * With the default type the density integrates to 1 over labelled trees on three taxa: three
     * topologies, the two node ages in increasing order. The ages are integrated on a grid in
     * u = exp(-b x).
     */
    @Test
    public void testDefaultIntegratesToOne() {
        final double b = 0.7;
        final int grid = 600;
        double total = 0;
        for (int i = 0; i < grid; i++) {
            double u1 = (i + 0.5) / grid, x1 = -Math.log(u1) / b;
            for (int j = 0; j < grid; j++) {
                double u2 = (j + 0.5) / grid, x2 = -Math.log(u2) / b;
                if (x1 >= x2) continue;
                Tree tree = new TreeParser("((A:" + x1 + ",B:" + x1 + "):" + (x2 - x1) + ",C:" + x2 + ");", false);
                YuleModel yule = new YuleModel();
                yule.initByName("tree", tree, "birthDiffRate", new RealScalarParam<>(b, PositiveReal.INSTANCE));
                // dx = du / (b u)
                total += Math.exp(yule.calculateTreeLogLikelihood(tree)) / (b * u1 * b * u2) / (grid * grid);
            }
        }
        assertEquals(1.0, 3 * total, 5e-3);
    }

    /**
     * Conditioned on the origin height, the default type integrates to 1 over the labelled trees
     * on three taxa below the origin: three topologies, the two node ages in increasing order.
     */
    @Test
    public void testDefaultIntegratesToOneGivenOrigin() {
        final double b = 0.7, origin = 2.0;
        final int grid = 500;
        final double h = origin / grid;
        double total = 0;
        for (int i = 0; i < grid; i++) {
            double x1 = (i + 0.5) * h;
            for (int j = i + 1; j < grid; j++) {
                double x2 = (j + 0.5) * h;
                Tree tree = new TreeParser("((A:" + x1 + ",B:" + x1 + "):" + (x2 - x1) + ",C:" + x2 + ");", false);
                YuleModel yule = new YuleModel();
                yule.initByName("tree", tree, "birthDiffRate", new RealScalarParam<>(b, PositiveReal.INSTANCE),
                        "originHeight", new RealScalarParam<>(origin, PositiveReal.INSTANCE));
                total += Math.exp(yule.calculateTreeLogLikelihood(tree)) * h * h;
            }
        }
        assertEquals(1.0, 3 * total, 5e-3);
    }

    // double p = 0.0;
    // p = lambda^(n-1) * exp(-lambda*rootHeight);
    // for (int i = 1; i < n; i++) {
    //         p *= exp(-lambda*height[i])
    // }
    // p = lambda^(n-1) * exp(-lambda*rootHeight) * \prod_i=n^2n-1 exp(-lambda*nodeheight[i])
    private double calcAltYuleLogP(Tree tree, double lambda, double origin) {
        int n = tree.getLeafNodeCount();
        // conditioning on leafs only
        // double logP = (n - 1) * Math.log(lambda) - lambda * tree.getRoot().getHeight();

        // conditioning on leafs and origin
        double logP = (n-1) * Math.log(lambda * (1 + 1 / (Math.exp(lambda * origin) - 1)));
        // p =  (lambda * (1 + 1 / (exp(lambda * origin) - 1))) ^ (n-1) * exp(-lambda * L);

        // conditioning on leafs and root
        //double logP = (n-1) * Math.log(lambda * (1 + 1 / (Math.exp(lambda * tree.getRoot().getHeight()) - 1)));

        for (int i = 0; i < tree.getInternalNodeCount(); i++) {
            logP -= lambda * tree.getNode(n+i).getHeight();
        }
        return logP;
    }

}
