package beastfx.app.inputeditor;

import beast.base.core.BEASTInterface;
import beast.base.core.Input;
import beast.base.inference.Distribution;
import beast.base.parser.PartitionContext;
import beast.base.spec.Bounded;
import beast.base.spec.domain.Int;
import beast.base.spec.inference.distribution.TensorDistribution;
import beast.base.spec.type.Tensor;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Code shared by the prior input editors ({@link ScalarDistributionInputEditor},
 * {@link IIDInputEditor} and {@link TensorDistributionInputEditor}), so that
 * the three editors replace a prior, label their distribution combo box and
 * report an out-of-range initial value in the same way. A script's prior command
 * (BeautiScript) replaces a prior with the same function.
 */
public final class PriorEditorUtil {

	private PriorEditorUtil() {
	}

	/** style used to mark the "initial = ..." button when the value is outside the prior's range **/
	static final String INVALID_STYLE = "-fx-text-fill: red;";

	/**
	 * Replace the prior at position itemNr of list by a new prior created from template,
	 * and attach the parameter of the old prior to the new one.
	 *
	 * @return the new prior
	 */
	public static TensorDistribution<?,?> replacePrior(BeautiDoc doc, BeautiSubTemplate template,
			PartitionContext context, List<Distribution> list, int itemNr) {
		TensorDistribution<?,?> oldPrior = (TensorDistribution<?,?>) list.get(itemNr);
		String id = oldPrior.getID();
		BEASTInterface param = (BEASTInterface) oldPrior.paramInput.get();

		// Detach the old prior from the parameter. The effective bounds of a parameter are
		// computed from the priors in its outputs (see RealScalar.getLower), so a replaced
		// prior left there would keep restricting the parameter until the panel is rebuilt.
		if (param != null) {
			param.getOutputs().remove(oldPrior);
		}

		// createSubNet needs an input to put the new prior in; a dummy one is used, since
		// the prior goes in the list below rather than in an input of oldPrior
		Input<TensorDistribution<?,?>> dummyInput = new Input<>("param", "dummy input");
		dummyInput.setType(TensorDistribution.class);
		TensorDistribution<?,?> newPrior = (TensorDistribution<?,?>) template.createSubNet(context, oldPrior, dummyInput, true);

		// Attach the parameter. setValue also adds newPrior to the parameter's outputs.
		// initAndValidate() is not called again. The parameter bounds do not need it: they read
		// paramInput (TensorDistribution.getArguments) and call refresh(). An initial value
		// outside the new prior's range is reported by the editor (checkInitialValue below).
		// The field `param` that initAndValidate() caches for the MCMC hot path (calculateLogP,
		// dimension) stays unset, which is safe because BEAUti never evaluates a prior's
		// density, and the model is parsed again from XML for a run.
		newPrior.paramInput.setValue(param, newPrior);

		list.set(itemNr, newPrior);
		newPrior.setID(id);
		doc.pluginmap.remove(id);
		doc.registerPlugin(newPrior);
		return newPrior;
	}

	/**
	 * Of the templates compatible with a parameter's domain, keep for each distribution class
	 * only those whose domain is closest to the parameter's. Template sets can then give the
	 * same distribution different defaults for different domains, e.g. an IID with a Uniform
	 * base for Real vectors and one with a LogNormal base for non-negative vectors, and a
	 * parameter is offered the one meant for it.
	 * <p>
	 * Closest is, in order: the same domain; a narrower one (the template's support then stays
	 * within the parameter's domain), fewest steps away first; a broader one, fewest steps
	 * away first. Templates that are equally close are all kept, as are templates of a class
	 * offered only once.
	 *
	 * @param paramDomain the domain class of the parameter, e.g. PositiveReal
	 * @param templates   the compatible templates
	 * @param domains     the domain class of each template, in the same order
	 * @return the templates to offer, in their original order
	 */
	static List<BeautiSubTemplate> closestDomainPerClass(Class<?> paramDomain, List<BeautiSubTemplate> templates,
			List<Class<?>> domains) {
		Map<String, Integer> best = new HashMap<>();
		int[] distance = new int[templates.size()];
		for (int i = 0; i < templates.size(); i++) {
			distance[i] = domainDistance(paramDomain, domains.get(i));
			best.merge(templates.get(i).classInput.get(), distance[i], Math::min);
		}
		List<BeautiSubTemplate> closest = new ArrayList<>();
		for (int i = 0; i < templates.size(); i++) {
			if (distance[i] == best.get(templates.get(i).classInput.get())) {
				closest.add(templates.get(i));
			}
		}
		return closest;
	}

	/**
	 * @return 0 for the same domain, the number of subclass steps for a narrower template
	 * domain, and 1000 plus the number of superclass steps for a broader one (unrelated
	 * domains, which are not compatible, last)
	 */
	private static int domainDistance(Class<?> paramDomain, Class<?> templateDomain) {
		if (paramDomain == null || templateDomain == null) {
			return Integer.MAX_VALUE;
		}
		int steps = superclassSteps(templateDomain, paramDomain);
		if (steps >= 0) {
			return steps;
		}
		steps = superclassSteps(paramDomain, templateDomain);
		if (steps >= 0) {
			return 1000 + steps;
		}
		return Integer.MAX_VALUE;
	}

	/** @return how many superclass steps lead from sub to sup, or -1 if sup is not a superclass of sub */
	private static int superclassSteps(Class<?> sub, Class<?> sup) {
		int steps = 0;
		for (Class<?> c = sub; c != null; c = c.getSuperclass()) {
			if (c == sup) {
				return steps;
			}
			steps++;
		}
		return -1;
	}

	/**
	 * Button cell of the distribution combo box. The text is produced by a function
	 * given by the editor, and refresh() re-renders the cell, so the label rule is
	 * defined once and used both for drawing and for refreshing.
	 */
	static class DistrButtonCell extends ListCell<BeautiSubTemplate> {
		private final Function<BeautiSubTemplate, String> label;

		DistrButtonCell(Function<BeautiSubTemplate, String> label) {
			this.label = label;
		}

		@Override
		protected void updateItem(BeautiSubTemplate item, boolean empty) {
			super.updateItem(item, empty);
			setText(empty || item == null ? null : label.apply(item));
		}

		/** redraw the label, e.g. after a parameter of the distribution was edited **/
		void refresh() {
			updateItem(getItem(), isEmpty());
		}
	}

	/** re-render the button cell of a combo box created with a {@link DistrButtonCell} **/
	static void refreshLabel(ComboBox<BeautiSubTemplate> comboBox) {
		if (comboBox != null && comboBox.getButtonCell() instanceof DistrButtonCell cell) {
			cell.refresh();
		}
	}

	/** the number of values of a vector parameter shown in {@link #invalidInitialValueMessage} */
	static final int MAX_VALUES_IN_MESSAGE = 5;

	/**
	 * @return a message saying why the initial value of the parameter of prior is not valid,
	 * e.g. outside the range allowed by its domain and the prior, or a simplex that does not
	 * sum to 1; or null if it is valid or there is no parameter.
	 */
	static String invalidInitialValueMessage(TensorDistribution<?,?> prior) {
		if (prior == null || !(prior.paramInput.get() instanceof Tensor<?,?> param)) {
			return null;
		}
		try {
			// isValid() checks the value against the effective bounds, which include the bounds
			// of the prior (via TensorDistribution.getArguments)
			if (param.isValid()) {
				return zeroProbabilityMessage(prior, param);
			}
		} catch (RuntimeException e) {
			return "Initial value of " + ((BEASTInterface) param).getID() + " could not be checked: " + e.getMessage();
		}
		// say why it is not valid, as TensorDistribution.initAndValidate() does: e.g. a
		// simplex whose values are all in range but do not sum to 1 (issue #281)
		String why = param.whyNotValid();
		if (why == null) {
			why = param instanceof Bounded<?> b ? "The range allowed by its domain and its prior "
					+ prior.getClass().getSimpleName() + " is " + b.boundsToString() + "." : "";
		}
		return "The value of " + valueToString(param, MAX_VALUES_IN_MESSAGE) + " is not valid. " + why
				+ " Change the initial value or the prior.";
	}

	/**
	 * @return a message when the prior gives the initial value, which is within its range,
	 * probability 0 all the same, e.g. Geometric with p = 0, or Binomial with fewer trials than
	 * the count; MCMC cannot start from such a state. Null otherwise, also when the density
	 * cannot be computed (nothing more to say than the editor already shows).
	 */
	private static String zeroProbabilityMessage(TensorDistribution<?,?> prior, Tensor<?,?> param) {
		double logP;
		try {
			logP = prior.calculateLogP();
		} catch (RuntimeException e) {
			return null;
		}
		if (logP != Double.NEGATIVE_INFINITY) {
			return null;
		}
		return "The prior " + prior.getClass().getSimpleName() + " gives " + valueToString(param, MAX_VALUES_IN_MESSAGE)
				+ " probability 0, so MCMC cannot start from it. Change the initial value or the parameters of the prior.";
	}

	/**
	 * @return the ID, the shape and the value of param as {@code param.toString()} gives them,
	 * e.g. {@code freqs{4}: 0.25 0.25 0.25 0.25}, without its trailing space, and with only the
	 * first maxValues values of a longer vector followed by {@code ...}, e.g. for per-branch
	 * rates, to keep a tooltip short. Not for parsing: use {@code param.toString()} for that.
	 */
	static String valueToString(Tensor<?,?> param, int maxValues) {
		// param.get() fails on a vector; toString() puts a space after each vector value
		String str = param.toString().trim();
		int colon = str.lastIndexOf(": ");
		if (colon < 0) {
			return str;
		}
		String[] values = str.substring(colon + 2).split(" ");
		if (values.length <= maxValues) {
			return str;
		}
		return str.substring(0, colon + 2)
				+ String.join(" ", Arrays.copyOf(values, maxValues)) + " ...";
	}

	/**
	 * @return a message if the prior gives probability to values outside the domain of its
	 * parameter, e.g. a Normal bounded to [-1, 1] on a PositiveReal parameter, or null if its
	 * support lies within the domain. Such a prior is not a proper density on the values the
	 * parameter can take: BEAST samples the right values, but its normalising constant is wrong,
	 * which matters for marginal likelihoods, and sampling from the prior gives invalid values.
	 */
	static String supportOutsideDomainMessage(TensorDistribution<?,?> prior) {
		if (prior == null || !(prior.paramInput.get() instanceof Tensor<?,?> param)
				|| !(param.getDomain() instanceof Bounded<?> domain)) {
			return null;
		}
		Object lower, upper;
		try {
			lower = prior.getLowerBoundOfParameter();
			upper = prior.getUpperBoundOfParameter();
		} catch (RuntimeException e) {
			// the support cannot be determined: nothing to report
			return null;
		}
		String id = ((BEASTInterface) param).getID();
		String domainName = param.getDomain().getClass().getSimpleName();
		// integer domains are compared with their inclusive bounds, as the parameter's
		// getLower()/getUpper() and the runtime check are: PositiveInt starts at 1, not 0
		Object domainLower = domain instanceof Int i ? i.getInclusiveLower() : domain.getLower();
		Object domainUpper = domain instanceof Int i ? i.getInclusiveUpper() : domain.getUpper();
		if (lower instanceof Number l && domainLower instanceof Number dl && l.doubleValue() < dl.doubleValue()) {
			return "The prior allows values of " + id + " down to " + l + ", but " + id + " is " + domainName
					+ " (lower bound " + dl + "). Raise the lower bound of the prior to at least " + dl
					+ ", or choose another prior.";
		}
		if (upper instanceof Number u && domainUpper instanceof Number du && u.doubleValue() > du.doubleValue()) {
			return "The prior allows values of " + id + " up to " + u + ", but " + id + " is " + domainName
					+ " (upper bound " + du + "). Lower the upper bound of the prior to at most " + du
					+ ", or choose another prior.";
		}
		return null;
	}

	/**
	 * Show an out-of-range initial value in the editor: the validation label (if the editor
	 * has one) turns red, the "initial = ..." button turns red with the message as tooltip,
	 * and validation listeners are told the input is invalid.
	 * <p>
	 * Called from validateInput(), which runs again whenever the panel is rebuilt or a value
	 * changes, so the error stays visible until the user fixes it, and then goes away.
	 *
	 * @return true if the initial value is valid
	 */
	static boolean checkInitialValue(InputEditor.Base editor, TensorDistribution<?,?> prior,
			Button initialValueButton, String initialValueTooltip) {
		String initialValueMessage = invalidInitialValueMessage(prior);
		if (initialValueButton != null) {
			initialValueButton.setStyle(initialValueMessage == null ? "" : INVALID_STYLE);
			initialValueButton.setTooltip(new Tooltip(initialValueMessage == null ? initialValueTooltip : initialValueMessage));
		}
		// a prior that reaches outside the parameter's domain is reported first: fixing it
		// may also make the initial value valid
		String supportMessage = supportOutsideDomainMessage(prior);
		String message = supportMessage != null ? supportMessage : initialValueMessage;
		if (message == null) {
			return true;
		}
		if (editor.m_validateLabel != null) {
			editor.m_validateLabel.setTooltip(new Tooltip(message));
			editor.m_validateLabel.setColor("red");
			editor.m_validateLabel.setVisible(true);
		}
		editor.notifyValidationListeners(InputEditor.ValidationStatus.IS_INVALID);
		return false;
	}
}
