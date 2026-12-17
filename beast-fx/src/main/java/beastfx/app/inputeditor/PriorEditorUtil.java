package beastfx.app.inputeditor;

import beast.base.core.BEASTInterface;
import beast.base.core.Input;
import beast.base.inference.Distribution;
import beast.base.parser.PartitionContext;
import beast.base.spec.Bounded;
import beast.base.spec.domain.Int;
import beast.base.spec.inference.distribution.ScalarDistribution;
import beast.base.spec.inference.distribution.TensorDistribution;
import beast.base.spec.type.Scalar;
import beast.base.spec.type.Tensor;
import beast.base.spec.type.Vector;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Code shared by the prior input editors ({@link ScalarDistributionInputEditor},
 * {@link IIDInputEditor} and {@link TensorDistributionInputEditor}), so that
 * the three editors replace a prior, label their distribution combo box and
 * report an out-of-range initial value in the same way.
 */
final class PriorEditorUtil {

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
	static TensorDistribution<?,?> replacePrior(BeautiDoc doc, BeautiSubTemplate template,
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
	 * @return a message if the bounds of the prior leave no values, e.g. a Normal bounded to
	 * lower 10 and upper 1, or null if there are values or the bounds are not known.
	 */
	static String impossibleBoundsMessage(TensorDistribution<?,?> prior) {
		if (prior == null) {
			return null;
		}
		Object lower, upper;
		try {
			lower = prior.getLowerBoundOfParameter();
			upper = prior.getUpperBoundOfParameter();
		} catch (RuntimeException e) {
			// the bounds cannot be determined: nothing to report
			return null;
		}
		if (!(lower instanceof Number l) || !(upper instanceof Number u)) {
			return null;
		}
		// an integer prior can have a single value, a real one needs an interval
		boolean possible = lower instanceof Integer ? l.intValue() <= u.intValue() : l.doubleValue() < u.doubleValue();
		return possible ? null : "The prior allows no values: its lower bound " + l
				+ " is not below its upper bound " + u + ". Change the bounds.";
	}

	/**
	 * For a prior without a parameter, e.g. that on the age of an MRCA prior. For a prior on a
	 * parameter {@link #zeroProbabilityMessage} checks its initial value.
	 *
	 * @return a message if the bounds of the prior are so far out in the tail of the distribution
	 * inside it that the probability between them is 0 in double precision, e.g. a Normal(0,1)
	 * bounded to lower 50, so MCMC cannot start; null if there is some, or if that is not known.
	 */
	static String noProbabilityMessage(TensorDistribution<?,?> prior) {
		if (!(prior instanceof ScalarDistribution<?,?> scalarPrior)) {
			return null;
		}
		try {
			scalarPrior.inverseCumulativeProbability(0.5);
			return null;
		} catch (IllegalStateException e) {
			// a truncated distribution without probability has no quantiles and says so
			return "The prior has no probability between its bounds " + prior.getLowerBoundOfParameter()
					+ " and " + prior.getUpperBoundOfParameter()
					+ ": they are too far from the values its distribution expects."
					+ " Change the bounds or the parameters of the distribution.";
		} catch (RuntimeException e) {
			// the distribution has no quantile function: nothing to report
			return null;
		}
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
		// with impossible bounds no initial value is valid, so report the bounds instead
		String boundsMessage = impossibleBoundsMessage(prior);
		String initialValueMessage = boundsMessage != null ? boundsMessage : invalidInitialValueMessage(prior);
		if (initialValueButton != null) {
			initialValueButton.setStyle(initialValueMessage == null ? "" : INVALID_STYLE);
			initialValueButton.setTooltip(new Tooltip(initialValueMessage == null ? initialValueTooltip : initialValueMessage));
		}
		// a prior that reaches outside the parameter's domain is reported first: fixing it
		// may also make the initial value valid
		String supportMessage = boundsMessage != null ? null : supportOutsideDomainMessage(prior);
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

	/** space between the controls of a prior row, the same as FXUtils.newHBox() **/
	static void spaceRow(Pane pane) {
		if (pane instanceof HBox box) {
			box.setSpacing(5);
		}
	}

	/**
	 * tooltip of a prior row: "Prior on <parameter id>", followed by ": " and the description the
	 * template gives for the prior, if there is one. The name of the row is not repeated, since
	 * the row shows it; it is the tooltip only if there is nothing else to say.
	 **/
	static String rowTipText(BeautiDoc doc, BEASTInterface prior, String name) {
		// an editor has no document before it is attached to a panel
		String tipText = prior == null || doc == null ? null : doc.tipTextMap.get(prior.getID());
		String description = tipText == null ? "" : tipText;
		if (prior instanceof TensorDistribution<?,?> distr
				&& distr.paramInput.get() instanceof BEASTInterface param && param.getID() != null) {
			String text = "Prior on " + param.getID();
			return description.isEmpty() ? text : text + ": " + description;
		}
		return description.isEmpty() ? name : description;
	}

	/**
	 * tooltip of the label of a prior editor: that of the row ({@link #rowTipText}) if the editor
	 * is a row of a list of priors, as on the Priors tab. Otherwise the editor is for an input of
	 * another object, e.g. the distribution inside a prior in an expanded row, and the tooltip is
	 * the description of that input.
	 **/
	static String labelTipText(BeautiDoc doc, Input<?> input, BEASTInterface prior, String name) {
		return input.get() instanceof List ? rowTipText(doc, prior, name) : input.getTipText();
	}

	/**
	 * the text of the dropdown of a prior row: the name of the distribution with its parameter
	 * values, followed by the distributions it is built from, if any, e.g. "IID: Gamma[0.5,2.0]",
	 * so that these are visible without expanding the row
	 **/
	static String distrLabel(String nameAndParameters, BEASTInterface prior) {
		String inner = innerDistributionText(prior);
		return inner.isEmpty() ? nameAndParameters : nameAndParameters + ": " + inner;
	}

	/**
	 * the distributions a prior is built from, with their parameter values in the format of the
	 * dropdown of a scalar prior, e.g. "Poisson[0.5]"; empty if the prior is not built from
	 * distributions. Shown after the name of the prior in its dropdown, or alone when the prior
	 * has no dropdown.
	 **/
	static String innerDistributionText(BEASTInterface prior) {
		StringBuilder b = new StringBuilder();
		if (prior == null) {
			return "";
		}
		for (Input<?> input : prior.listInputs()) {
			if (input.get() instanceof TensorDistribution<?,?> inner) {
				List<String> values = new ArrayList<>();
				for (Input<?> innerInput : inner.listInputs()) {
					if (innerInput != inner.paramInput && innerInput.get() instanceof Scalar<?,?> scalar) {
						values.add(String.valueOf(scalar.get()));
					}
				}
				String name = inner.getClass().getSimpleName().replaceAll("([a-z])([A-Z])", "$1 $2");
				b.append(b.length() == 0 ? "" : ", ").append(name);
				if (!values.isEmpty()) {
					b.append('[').append(String.join(",", values)).append(']');
				}
			}
		}
		return b.toString();
	}

	/** the number of values of a vector shown on the "initial = ..." button **/
	static final int MAX_VALUES_ON_BUTTON = 4;

	/**
	 * @return the text of the "initial = ..." button of a prior row. Of a vector the first
	 * MAX_VALUES_ON_BUTTON values are shown, and its dimension if it has more, e.g.
	 * {@code initial = [0.1, 0.2, 0.3, 0.4, ...] ; dim=10}; the dialog the button opens has
	 * them all. Real values with many digits are shortened ({@link #shortValue}), unless the
	 * vector is not valid: the digits that were cut off may be the reason, e.g. in a simplex
	 * that does not sum to 1. No bounds: see issue #230.
	 */
	static String initialValueText(Tensor<?,?> param) {
		if (param instanceof Vector<?,?> vector) {
			boolean shorten;
			try {
				shorten = param.isValid();
			} catch (RuntimeException e) {
				shorten = false;
			}
			List<?> elements = vector.getElements();
			StringBuilder b = new StringBuilder("initial = [");
			for (int i = 0; i < Math.min(elements.size(), MAX_VALUES_ON_BUTTON); i++) {
				b.append(i == 0 ? "" : ", ").append(shorten ? shortValue(elements.get(i)) : String.valueOf(elements.get(i)));
			}
			return elements.size() <= MAX_VALUES_ON_BUTTON ? b + "]"
					: b + ", ...] ; dim=" + elements.size();
		}
		return "initial = " + (param instanceof Scalar<?,?> scalar ? scalar.get() : param);
	}

	/**
	 * a value of a vector. A real number that takes more than 6 characters is rounded to 2
	 * significant digits, but never to fewer digits than its integer part has, and written
	 * without exponent, e.g. 0.12, 0.033, 380, 123457. Only numbers below 0.001 or from a million
	 * up are written with an exponent, e.g. 1.2e-05. Always with a decimal point, whatever the
	 * locale of the computer, since a decimal comma would read as a separator of values.
	 **/
	static String shortValue(Object value) {
		String str = String.valueOf(value);
		if (!(value instanceof Double d) || str.length() <= 6 || d.isNaN() || d.isInfinite()) {
			return str;
		}
		double abs = Math.abs(d);
		if (abs < 1e-3 || abs >= 1e6) {
			return String.format(Locale.ROOT, "%.1e", d);
		}
		int decimals = Math.max(0, 1 - (int) Math.floor(Math.log10(abs)));
		return String.format(Locale.ROOT, "%." + decimals + "f", d);
	}
}
