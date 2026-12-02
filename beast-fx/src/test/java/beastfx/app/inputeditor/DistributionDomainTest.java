package beastfx.app.inputeditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import beast.base.evolution.tree.TraitSet;
import beast.base.evolution.tree.Tree;
import beast.base.spec.domain.Int;
import beast.base.spec.domain.NonNegativeInt;
import beast.base.spec.domain.NonNegativeReal;
import beast.base.spec.domain.PositiveReal;
import beast.base.spec.domain.Real;
import beast.base.spec.evolution.branchratemodel.UCRelaxedClockModel;
import beast.base.spec.evolution.tree.MRCAPrior;
import beast.base.spec.inference.distribution.CountPrior;
import beast.base.spec.inference.distribution.OffsetInt;
import beast.base.spec.inference.distribution.OffsetReal;

/** The domain a distribution drop-down is filtered by when there is no parameter (#346, #347). */
class DistributionDomainTest {

	/** read from the declared type of the input, for a distribution that has no parameter */
	@Test
	void declaredDomainOfDistributionInputs() {
		CountPrior countPrior = new CountPrior();
		assertEquals(NonNegativeInt.class, ScalarDistributionInputEditor.declaredDomain(countPrior, countPrior.countInput));
		OffsetInt<?> offsetInt = new OffsetInt<>();
		assertEquals(Int.class, ScalarDistributionInputEditor.declaredDomain(offsetInt, offsetInt.distributionInput));
		OffsetReal<?> offsetReal = new OffsetReal<>();
		assertEquals(Real.class, ScalarDistributionInputEditor.declaredDomain(offsetReal, offsetReal.distributionInput));
		UCRelaxedClockModel clock = new UCRelaxedClockModel();
		assertEquals(NonNegativeReal.class, ScalarDistributionInputEditor.declaredDomain(clock, clock.rateDistInput));
		// a raw type tells nothing
		MRCAPrior mrca = new MRCAPrior();
		assertNull(ScalarDistributionInputEditor.declaredDomain(mrca, mrca.distInput));
		// nor does an input of another object
		assertNull(ScalarDistributionInputEditor.declaredDomain(mrca, countPrior.countInput));
	}

	/** an MRCA prior is on the age of the node, or on its date when the tips have forward dates */
	@Test
	void nodeTimeDomainFollowsTheTimeScale() {
		assertEquals(PositiveReal.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn(null)));
		assertEquals(PositiveReal.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn("age")));
		assertEquals(PositiveReal.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn("date-backward")));
		assertEquals(Real.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn("date")));
		assertEquals(Real.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn("date-forward")));
		// another trait is not a time
		assertEquals(PositiveReal.class, MRCAPriorInputEditor.nodeTimeDomain(mrcaOn("location")));
	}

	private static MRCAPrior mrcaOn(String traitName) {
		Tree tree = new Tree();
		if (traitName != null) {
			TraitSet trait = new TraitSet();
			trait.traitNameInput.setValue(traitName, trait);
			tree.m_traitList.setValue(trait, tree);
		}
		MRCAPrior prior = new MRCAPrior();
		prior.treeInput.setValue(tree, prior);
		return prior;
	}
}
