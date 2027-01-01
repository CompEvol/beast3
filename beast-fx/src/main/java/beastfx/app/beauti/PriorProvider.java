package beastfx.app.beauti;

import java.util.List;

import beastfx.app.inputeditor.BeautiDoc;
import beast.base.inference.Distribution;

/** packages can implement a PriorProvider. The PrioListInputEditor will
 * pick up these PriorProviders by introspection. When a user selects the +
 * button, the user can check whichever PriorProvider to add a new Distribution
 * to the list of priors.
 */
public interface PriorProvider {
	
	/** create a distribution, but do not add to the prior -- this is handled
	 * by the PrioListInputEditor. If null is returned, the operator is canceled.
	 * @param doc useful to get information about the model being edited
	 * @return Distribution to be added to prior, or null if nothing should 
	 * be done.
	 */
	public List<Distribution> createDistribution(BeautiDoc doc);
	
	default public List<Distribution> createDistribution(BeautiDoc doc, List<Object> args) {
		return createDistribution(doc);
	}
	
	/** return description to be used in drop-down box for selecting among PriorProviders **/
	public String getDescription();
	
	/** 
	 * A provider can check that the document contains components it can provide
	 * a prior for, e.g. a prior over a geographical region can only be provided
	 * if there is a partition with geographical info in it. 
	 * @return true if a prior can be provided for this document, false otherwise.
	 **/
	default public boolean canProvidePrior(BeautiDoc doc) {
		return true;
	}

	/**
	 * What ticking or clearing the tips-only checkbox of a prior of this provider does to the analysis, besides
	 * setting the input of the prior: by default the operator on the dates of the tips of its taxon set
	 * (TipDatesRandomWalker) is added or removed, as for an MRCA prior. A provider whose trees need another
	 * operator, such as trees with sampled ancestors, overrides this, so that a script (BeautiScript) adds
	 * what the checkbox of its editor adds.
	 * @param prior a prior that createDistribution of this provider made
	 * @param tipsOnly whether the checkbox is ticked
	 */
	default public void setTipsOnly(Distribution prior, boolean tipsOnly, BeautiDoc doc) {
		if (prior instanceof beast.base.spec.evolution.tree.MRCAPrior mrca) {
			if (tipsOnly) {
				beastfx.app.inputeditor.MRCAPriorInputEditor.enableTipSampling(mrca, doc);
			} else {
				beastfx.app.inputeditor.MRCAPriorInputEditor.disableTipSampling(mrca, doc);
			}
		}
	}
}
