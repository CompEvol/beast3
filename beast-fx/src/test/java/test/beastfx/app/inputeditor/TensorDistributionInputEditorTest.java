package test.beastfx.app.inputeditor;


import beast.base.core.BEASTInterface;
import beast.base.core.Input;
import beast.base.inference.CompoundDistribution;
import beast.base.inference.Distribution;
import beast.base.spec.domain.*;
import beast.base.spec.inference.distribution.*;
import beast.base.spec.inference.parameter.*;
import beast.pkgmgmt.BEASTClassLoader;
import beastfx.app.inputeditor.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;


/**
 * Regression tests for the "distr" combo box in the Priors panel (issue #160, and the
 * domain-inherited-from-Real / Boolean-vector bugs found alongside it):
 * <ul>
 * <li>a vector param declared with the generic, unconstrained {@code domain="Real"} --
 * e.g. Bayesian Skyline's popSizes -- must offer IID but not Dirichlet;</li>
 * <li>a Simplex-valued param (elements in [0,1] summing to 1) must offer Dirichlet but
 * not IID;</li>
 * <li>a vector param declared with a domain narrower than Real (e.g. PositiveReal) must
 * still offer IID -- IID's own template declares the unconstrained "Real" domain, so
 * the compatibility check must recognise that an unconstrained template covers every
 * narrower Real-family domain, not just an exact {@code domain="Real"} match;</li>
 * <li>a Boolean vector param must not be offered every template indiscriminately --
 * {@code getParameterDomain} previously had no case for {@code BoolVector}, so it fell
 * through to a sentinel the compatibility check also didn't recognise, and treated as
 * "compatible with anything".</li>
 * </ul>
 * Note: the editor actually behind an IID row is {@link IIDInputEditor}, not the more
 * generic {@link TensorDistributionInputEditor} (used for other TensorDistribution rows,
 * e.g. Dirichlet, that have no dedicated editor) -- both classes had the same bug.
 */
@ExtendWith(ApplicationExtension.class)
public class TensorDistributionInputEditorTest {

	@Start
	public void start(Stage stage) {
		// nothing to show, only the JavaFX toolkit is required
	}

	/** both editors cache templates in static fields, so do not leak them into other tests **/
	@BeforeEach
	@AfterEach
	public void clearTemplateCache() throws Exception {
		for (Class<?> editorClass : new Class<?>[] {TensorDistributionInputEditor.class, IIDInputEditor.class}) {
			for (String name : new String[] {"tensorTemplates", "templateInstances", "templateDomains"}) {
				Field field = editorClass.getDeclaredField(name);
				field.setAccessible(true);
				field.set(null, null);
			}
		}
		// the scalar editor's cache serves the inner distribution of an expanded IID row
		for (String name : new String[] {"scalarTemplates", "templateInstances", "templateDomains"}) {
			Field field = ScalarDistributionInputEditor.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(null, null);
		}
	}


	@Test
	public void realDomainVectorDoesNotOfferDirichletButOffersIID() throws Exception {
		// Bug (#160): a vector param declared with the generic, unconstrained "Real"
		// domain -- BEAUti's default when no domain is given, e.g. Bayesian Skyline's
		// popSizes: <parameter spec="RealVectorParam" domain="Real" .../> -- used to
		// have Dirichlet offered as a compatible prior in the "distr" combo box.
		// Dirichlet actually requires a Simplex (elements in [0,1] that sum to 1),
		// which "Real" does not guarantee, so offering it there would let a user build
		// an invalid model.
		RealVectorParam<Real> popSizes = new RealVectorParam<>(
				new double[] {380.0, 380.0, 380.0, 380.0, 380.0}, Real.INSTANCE);

		Set<String> distrNames = distrNamesOfferedFor(popSizes, "bPopSizes.t:anolis");

		// Dirichlet must not appear: it needs a Simplex-valued param, not a plain Real vector.
		assertFalse(distrNames.contains("Dirichlet"),
				"Dirichlet requires a Simplex, so it must not be offered for a domain=\"Real\" vector: " + distrNames);
		// IID must still appear: it legitimately applies a scalar distribution
		// independently to each element of any Real-domain vector, so the fix must not
		// over-correct and hide it too.
		assertTrue(distrNames.contains("IID"),
				"IID legitimately applies to a domain=\"Real\" vector, so it should still be offered: " + distrNames);
	}


	@Test
	public void positiveRealDomainVectorOffersIID() throws Exception {
		// a domain narrower than the generic "Real" (PositiveReal "inherits" from Real)
		// must still offer IID: IID's own template declares domain="Real", and the
		// compatibility check must accept an unconstrained template for any narrower
		// Real-family param, not just an exact domain match.
		RealVectorParam<PositiveReal> rates = new RealVectorParam<>(
				new double[] {0.5, 0.5}, PositiveReal.INSTANCE);

		Set<String> distrNames = distrNamesOfferedFor(rates, "rates.s:anolis");

		assertTrue(distrNames.contains("IID"),
				"IID should still be offered for a PositiveReal (Real-family) vector: " + distrNames);
	}


	@Test
	public void intVectorOffersNoCompatiblePriorYet() throws Exception {
		// IID's only registered template targets domain="Real"; there is no Int-domain
		// IID template yet, so an Int vector currently has no compatible entry in the
		// "distr" combo box at all. This documents the current (safe) behaviour --
		// registering an Int-domain IID template would need createComboBox()'s "restore
		// selected template" match-by-class-name loop to also disambiguate by domain
		// first, since it would then share IID's class name with the Real-domain one.
		IntVectorParam<NonNegativeInt> counts = new IntVectorParam<>(new int[] {1, 2}, NonNegativeInt.INSTANCE);
		counts.setID("counts.s:anolis");

		IntUniform intUniform = new IntUniform(
				new IntScalarParam(0, Int.INSTANCE),
				new IntScalarParam(0, Int.INSTANCE),
				new IntScalarParam(10, Int.INSTANCE));

		IID iid = new IID();
		iid.initByName("param", counts, "distr", intUniform);
		iid.setID("counts.prior");

		Set<String> distrNames = distrNamesOfferedFor(iid, counts, intUniform);

		assertTrue(distrNames.isEmpty(),
				"no Int-domain prior template is registered yet, so none should be offered for an Int vector: " + distrNames);
	}


	@Test
	public void boolVectorDoesNotOfferEveryTemplate() throws Exception {
		// getParameterDomain() had no case for BoolVector, so it fell back to a domain
		// class the compatibility check also didn't recognise, and that fell through to
		// "don't know how to handle -- accept anything", offering every real/int-typed
		// prior (including IID) for a Boolean vector. The only prior template for a
		// Boolean vector is Count Prior, so the fix must show that one, not all of them.
		BoolVectorParam flags = new BoolVectorParam(new boolean[] {true, false});
		flags.setID("flags.s:anolis");

		Bernoulli bernoulli = new Bernoulli();
		bernoulli.initByName(
				"param", new BoolScalarParam(false),
				"p", new RealScalarParam<>(0.5, UnitInterval.INSTANCE));

		IID iid = new IID();
		iid.initByName("param", flags, "distr", bernoulli);
		iid.setID("flags.prior");

		Set<String> distrNames = distrNamesOfferedFor(iid, flags, bernoulli);

		assertEquals(Set.of("Count Prior"), distrNames,
				"only the prior template for a Boolean vector should be offered for a Boolean vector");
	}


	@Test
	public void simplexOffersDirichletButNotIID() throws Exception {
		// Reverse/positive-control case: a true Simplex-valued param (elements in [0,1]
		// that sum to 1) is exactly what Dirichlet requires, so it should be offered
		// here. IID's default template targets a plain "Real" domain, not a Simplex, so
		// it should be excluded -- this proves the fix actually distinguishes the two
		// cases both ways, rather than just suppressing Dirichlet unconditionally.
		// dimension 4, like DNA base frequencies (A, C, G, T)
		SimplexParam freqs = new SimplexParam(new double[] {0.3, 0.2, 0.25, 0.25});

		Set<String> distrNames = distrNamesOfferedFor(freqs, "bFreqs.s:anolis");

		assertTrue(distrNames.contains("Dirichlet"),
				"Dirichlet should be offered for a Simplex-valued vector: " + distrNames);
		assertFalse(distrNames.contains("IID"),
				"IID's default template targets domain=\"Real\", not Simplex, so it should not be offered: " + distrNames);
	}


	@Test
	public void markovChainDistributionRowOffersNoDistrPicker() throws Exception {
		// Bayesian Skyline wraps its popSizes (a PositiveReal vector) in a
		// MarkovChainDistribution ("Markov chained prior on population sizes"), connected
		// to the same "distribution" list the Priors panel renders -- see
		// TreePriors.xml's CoalescentBayesianSkyline subtemplate. MarkovChainDistribution
		// requires specific wiring (jeffreys/initialMean) that a domain-only compatibility
		// check can't validate, and has no registered subtemplate to switch back to, so
		// swapping it via a generic "distr" combo box (which would offer IID, since IID's
		// "Real" template covers any Real-family domain including PositiveReal) would be
		// unsafe and irreversible. MarkovChainDistributionInputEditor -- registered for
		// MarkovChainDistribution.class specifically, taking priority over the generic
		// TensorDistributionInputEditor -- fixes this by never offering a picker at all,
		// without adding any MarkovChainDistribution-specific logic to the generic editor.
		RealVectorParam<PositiveReal> popSizes = new RealVectorParam<>(
				new double[] {380.0, 380.0, 380.0, 380.0, 380.0}, PositiveReal.INSTANCE);
		popSizes.setID("bPopSizes.t:anolis");

		MarkovChainDistribution mcd = new MarkovChainDistribution();
		mcd.initByName("param", popSizes, "jeffreys", true);
		mcd.setID("MarkovChainedPopSizes.t:anolis");

		Set<String> distrNames = distrNamesOfferedFor(mcd, popSizes, null);

		assertTrue(distrNames.isEmpty(),
				"MarkovChainDistributionInputEditor should never offer a distr picker: " + distrNames);
	}


	@Test
	public void markovChainDistributionNeverOffersItselfAsAlternative() throws Exception {
		// MarkovChainDistribution must not appear as a swap-to option in some other,
		// unrelated PositiveReal vector's row either (unlike IID, which legitimately
		// applies to any such vector) -- it has no registered subtemplate at all, so it
		// can never be scanned as a candidate regardless of domain compatibility.
		RealVectorParam<PositiveReal> rates = new RealVectorParam<>(
				new double[] {0.5, 0.5}, PositiveReal.INSTANCE);

		Set<String> distrNames = distrNamesOfferedFor(rates, "rates.s:anolis");

		assertFalse(distrNames.contains("Markov Chain Distribution"),
				"MarkovChainDistribution has no registered subtemplate, so it must never be offered as an alternative for an unrelated vector: " + distrNames);
	}


	@Test
	public void intSumWiresIntoNewSpecPoissonWithoutPrior() throws Exception {
		// EBSP's "indicatorsPrior.alltrees" needs a Poisson prior on a *computed* count
		// (how many of indicators.alltrees are true), not on a StateNode directly. The
		// deprecated beast.base.spec.inference.distribution.Prior wrapper used to do this,
		// but Prior is unusable (its own "distr" input is typed to the legacy
		// ParametricDistribution hierarchy, incompatible with every spec-package
		// distribution) and must not be used. IntSum -- unlike Sum, which always exposes a
		// RealScalar -- exposes an IntScalar, so it wires directly into the spec-package
		// Poisson's "param" input (IntScalar<NonNegativeInt>) with no wrapper at all:
		// Poisson itself, being a TensorDistribution, is a Distribution and can go straight
		// into the "distribution" list.
		BoolVectorParam indicators = new BoolVectorParam(new boolean[] {true, false, true});
		indicators.setID("indicators.alltrees");

		beast.base.spec.evolution.IntSum indsSum = new beast.base.spec.evolution.IntSum();
		indsSum.initByName("arg", List.of(indicators));
		indsSum.setID("indsSum.alltrees");

		beast.base.spec.inference.distribution.Poisson poisson =
				new beast.base.spec.inference.distribution.Poisson();
		poisson.initByName("param", indsSum,
				"lambda", new RealScalarParam<>(0.69314718056, PositiveReal.INSTANCE));
		poisson.setID("indicatorsPrior.alltrees");

		assertEquals(2, indsSum.get(), "IntSum should count the 2 true indicators");
		assertTrue(Double.isFinite(poisson.calculateLogP()),
				"Poisson.calculateLogP() should compute a finite logP directly from IntSum, with no Prior wrapper");
	}


	/** a vector prior on a Simplex that no template creates, as a package may wire up in its own template **/
	public static class SimplexPriorWithoutTemplate extends Dirichlet {
	}

	/** an IID that no template creates, like BDMM-Prime's ZeroExcludingRealIID **/
	@SuppressWarnings("rawtypes")
	public static class ZeroSkippingIID extends IID {
	}

	private static final String SIMPLEX_PRIOR_LABEL = "Simplex Prior Without Template";
	private static final String ZERO_SKIPPING_LABEL = "Zero Skipping IID: Normal[0.0,1.0]";


	@Test
	public void vectorPriorWithoutTemplateShowsLabelInsteadOfPicker() throws Exception {
		// A package can put a vector prior of its own class on a parameter in its template
		// (e.g. ORC's BranchRatePrior on the branch rates) without registering a template that
		// creates that class. Its row used to get a blank "distr" combo box offering the
		// templates that fit the domain: choosing one replaced the package's prior, with no
		// way to choose it again. Such a row now has no combo box and says what the prior is.
		Row row = rowsFor(null, List.of(simplexPriorWithoutTemplate("freqs.s:anolis"))).get(0);

		assertFalse(row.hasPicker(), "a prior no template creates must not be swappable: " + row);
		assertTrue(row.labels().contains(SIMPLEX_PRIOR_LABEL), "the row should name its prior: " + row);
	}


	@Test
	public void iidSubclassWithoutTemplateShowsLabelInsteadOfPicker() throws Exception {
		// The same for a subclass of IID, which IIDInputEditor handles: the IID template
		// creates a plain IID, not the subclass, so choosing "IID" would lose what the
		// subclass adds.
		Row row = rowsFor(null, List.of(zeroSkippingIID("rates.s:anolis"))).get(0);

		assertFalse(row.hasPicker(), "an IID subclass no template creates must not be swappable: " + row);
		assertTrue(row.labels().contains(ZERO_SKIPPING_LABEL), "the row should name its prior and what is inside: " + row);
	}


	@Test
	public void iidSubclassWithoutTemplateKeepsInnerPickerWhenExpanded() throws Exception {
		// Only the prior itself cannot be swapped: the distribution inside it can still be
		// changed in the expanded row.
		AtomicReference<Throwable> error = new AtomicReference<>();
		List<List<String>> pickers = new ArrayList<>();
		runOnFXThread(() -> {
			BeautiDoc doc = new BeautiDoc();
			doc.loadTemplate(doc.processTemplate(BeautiConfig.TEMPLATE_DIR + "/Standard.xml"));
			IID<?,?,?> iid = zeroSkippingIID("rates.s:anolis");
			CompoundDistribution prior = new CompoundDistribution();
			prior.initByName("distribution", iid);
			prior.setID("prior");
			doc.registerPlugin((BEASTInterface) iid.paramInput.get());
			doc.registerPlugin((BEASTInterface) iid.distInput.get());
			doc.registerPlugin(iid);
			doc.registerPlugin(prior);

			// the priors list, expanded as in the Priors panel
			InputEditor editor = doc.getInputEditorFactory().createInputEditor(
					(Input<?>) prior.pDistributions, (BEASTInterface) prior, true,
					InputEditor.ExpandOption.TRUE, InputEditor.ButtonStatus.ALL, null, doc);
			Parent root = editor.getComponent();
			new Scene(root);
			root.applyCss();
			root.layout();
			collectPickers(root, pickers);
		}, error);
		rethrow(error);

		// the parameter is positive, so the distributions offered are those for a positive value
		assertTrue(pickers.stream().anyMatch(ids -> ids.contains("LogNormal")),
				"the distribution inside the IID should still be selectable: " + pickers);
		assertTrue(pickers.stream().noneMatch(ids -> ids.stream().anyMatch(id -> id.startsWith("IID"))),
				"the IID itself must not be swappable: " + pickers);
	}


	@Test
	public void iidRowSelectsTheTemplateForItsDomain() throws Exception {
		// Several templates create an IID, one per domain. The row must keep its combo box
		// and show the one offered for its domain as the current choice, not a blank.
		RealVectorParam<PositiveReal> rates = new RealVectorParam<>(new double[] {0.5, 0.5}, PositiveReal.INSTANCE);

		Row row = rowsFor(null, List.of(iidOn(rates, "rates.s:anolis"))).get(0);

		assertTrue(row.hasPicker(), "an IID row should have a picker: " + row);
		assertEquals("IID.nonNegative", row.selected(), "the IID template for a non-negative vector should be selected");
	}


	@Test
	public void dirichletRowSelectsDirichlet() throws Exception {
		Row row = rowsFor(null, List.of(dirichletOn("freqs.s:anolis", new Dirichlet()))).get(0);

		assertTrue(row.hasPicker(), "a Dirichlet row should have a picker: " + row);
		assertEquals("Dirichlet", row.selected());
	}


	@Test
	public void iidOnBoolVectorKeepsPickerThoughItsTemplateIsNotOffered() throws Exception {
		// "No template creates the prior" must be judged over all registered templates, not
		// only those offered for the domain: no IID template fits a Boolean vector, but IID
		// has templates, and Count Prior can be switched to.
		BoolVectorParam flags = new BoolVectorParam(new boolean[] {true, false});
		flags.setID("flags.s:anolis");
		Bernoulli bernoulli = new Bernoulli();
		bernoulli.initByName("param", new BoolScalarParam(false), "p", new RealScalarParam<>(0.5, UnitInterval.INSTANCE));
		IID iid = new IID();
		iid.initByName("param", flags, "distr", bernoulli);
		iid.setID("flags.prior");

		Row row = rowsFor(null, List.of(iid)).get(0);

		assertEquals(List.of("CountPrior"), row.offered(), "the picker should stay and offer Count Prior");
		assertNull(row.selected(), "IID is not among the offered templates, so nothing is selected");
	}


	@Test
	public void priorWithoutTemplateInFirstRowDoesNotSpoilTheTemplateCache() throws Exception {
		// The editors collect the templates once, when the first row is built, and create an
		// instance of each from that row's prior. A row whose prior no template creates must
		// not leave the cache in a state that takes the picker away from the rows after it.
		RealVectorParam<PositiveReal> rates = new RealVectorParam<>(new double[] {0.5, 0.5}, PositiveReal.INSTANCE);
		List<Row> iidRows = rowsFor(null, List.of(zeroSkippingIID("skipped.s:anolis"), iidOn(rates, "rates.s:anolis")));

		assertFalse(iidRows.get(0).hasPicker(), "first row: " + iidRows.get(0));
		assertEquals("IID.nonNegative", iidRows.get(1).selected(), "the IID row after it should keep its picker: " + iidRows.get(1));

		clearTemplateCache();
		List<Row> simplexRows = rowsFor(null, List.of(
				simplexPriorWithoutTemplate("skipped.s:anolis"), dirichletOn("freqs.s:anolis", new Dirichlet())));

		assertFalse(simplexRows.get(0).hasPicker(), "first row: " + simplexRows.get(0));
		assertEquals("Dirichlet", simplexRows.get(1).selected(), "the Dirichlet row after it should keep its picker: " + simplexRows.get(1));
	}


	@Test
	public void templateForThePriorBringsThePickerBack() throws Exception {
		// The rule is about templates, not about classes: once a template creates the class
		// (here a copy of the Dirichlet template, as a package would merge into
		// parametricDistributions), the same row has a picker with that template selected.
		String className = SimplexPriorWithoutTemplate.class.getName();
		// a template can only create a class BEAST knows as a service, as a package's version.xml declares
		BEASTClassLoader.addService(BEASTInterface.class.getName(), className, "TestFixturePackage");
		UnaryOperator<String> addTemplate = xml -> {
			Matcher m = Pattern.compile("<subtemplate[^>]*id=(['\"])Dirichlet\\1.*?</subtemplate>", Pattern.DOTALL).matcher(xml);
			assertTrue(m.find(), "no Dirichlet template to copy");
			String copy = m.group()
					.replaceFirst("id=(['\"])Dirichlet\\1", "id=$1TestSimplexPrior$1")
					.replace(Dirichlet.class.getName(), className);
			return xml.substring(0, m.end()) + "\n" + copy + xml.substring(m.end());
		};

		Row row = rowsFor(addTemplate, List.of(simplexPriorWithoutTemplate("freqs.s:anolis"))).get(0);

		assertTrue(row.hasPicker(), "a prior with a template should have a picker: " + row);
		assertEquals("TestSimplexPrior", row.selected());
		assertTrue(row.offered().contains("Dirichlet"), "Dirichlet should be offered too: " + row);
	}


	@Test
	public void rowsWithoutPickerNameTheirPrior() throws Exception {
		// Every row without a picker says what its prior is, whatever the reason there is
		// no picker: the Markov chain prior of the Bayesian Skyline (its own editor never
		// offers one), and an IID on an integer vector (no template fits the domain).
		RealVectorParam<PositiveReal> popSizes = new RealVectorParam<>(new double[] {380.0, 380.0}, PositiveReal.INSTANCE);
		popSizes.setID("bPopSizes.t:anolis");
		MarkovChainDistribution mcd = new MarkovChainDistribution();
		mcd.initByName("param", popSizes, "jeffreys", true);
		mcd.setID("MarkovChainedPopSizes.t:anolis");

		IntVectorParam<NonNegativeInt> counts = new IntVectorParam<>(new int[] {1, 2}, NonNegativeInt.INSTANCE);
		counts.setID("counts.s:anolis");
		IntUniform intUniform = new IntUniform(
				new IntScalarParam(0, Int.INSTANCE), new IntScalarParam(0, Int.INSTANCE), new IntScalarParam(10, Int.INSTANCE));
		IID iid = new IID();
		iid.initByName("param", counts, "distr", intUniform);
		iid.setID("counts.prior");

		Row markovRow = rowsFor(null, List.of(mcd)).get(0);
		clearTemplateCache();
		Row intRow = rowsFor(null, List.of(iid)).get(0);

		assertFalse(markovRow.hasPicker(), "Markov chain row: " + markovRow);
		assertTrue(markovRow.labels().contains("Markov Chain Distribution"), "Markov chain row: " + markovRow);
		assertFalse(intRow.hasPicker(), "IID on an integer vector: " + intRow);
		assertTrue(intRow.labels().stream().anyMatch(text -> text.startsWith("IID: Int Uniform")),
				"IID on an integer vector: " + intRow);
	}


	/** a prior no template creates, on a new Simplex parameter with the given id **/
	private static Dirichlet simplexPriorWithoutTemplate(String paramID) {
		return dirichletOn(paramID, new SimplexPriorWithoutTemplate());
	}

	/** initialises dirichlet as a prior on a new Simplex parameter with the given id **/
	private static Dirichlet dirichletOn(String paramID, Dirichlet dirichlet) {
		SimplexParam freqs = new SimplexParam(new double[] {0.3, 0.2, 0.25, 0.25});
		freqs.setID(paramID);
		dirichlet.initByName("param", freqs,
				"alpha", new RealVectorParam<>(new double[] {1.0, 1.0, 1.0, 1.0}, PositiveReal.INSTANCE));
		dirichlet.setID(paramID + ".prior");
		return dirichlet;
	}

	/** an IID(Normal(0, 1)) no template creates, on a new positive vector with the given id **/
	private static IID<?,?,?> zeroSkippingIID(String paramID) {
		return initIID(new ZeroSkippingIID(), new RealVectorParam<>(new double[] {0.5, 0.5}, PositiveReal.INSTANCE), paramID);
	}

	/** an IID(Normal(0, 1)) prior on param, which gets the given id **/
	private static IID<?,?,?> iidOn(RealVectorParam<?> param, String paramID) {
		return initIID(new IID(), param, paramID);
	}

	@SuppressWarnings({"rawtypes"})
	private static IID<?,?,?> initIID(IID iid, RealVectorParam<?> param, String paramID) {
		param.setID(paramID);
		Normal normal = new Normal();
		normal.initByName(
				"mean", new RealScalarParam<>(0.0, Real.INSTANCE),
				"sigma", new RealScalarParam<>(1.0, PositiveReal.INSTANCE));
		normal.setID(paramID + ".distr");
		iid.initByName("param", param, "distr", normal);
		iid.setID(paramID + ".prior");
		return iid;
	}


	/**
	 * What a row of the Priors panel shows: the ids of the templates its "distr" combo box
	 * offers and of the one selected (both null if the row has no combo box; selected is also
	 * null if the box is blank), and the texts of its labels.
	 */
	private record Row(List<String> offered, String selected, List<String> labels) {
		boolean hasPicker() {
			return offered != null;
		}
	}

	/**
	 * Builds the rows of the Priors panel for the given priors, in that order and in one
	 * document, as PriorListInputEditor does. The priors must be initialised and have ids, as
	 * must their parameters and the distributions inside them.
	 *
	 * @param templateEdit applied to the standard template before it is loaded, e.g. to add
	 *                     a template as a package would; null to load it as it is
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private List<Row> rowsFor(UnaryOperator<String> templateEdit, List<? extends TensorDistribution> priors) throws Exception {
		AtomicReference<Throwable> error = new AtomicReference<>();
		List<Row> rows = new ArrayList<>();
		runOnFXThread(() -> {
			BeautiDoc doc = new BeautiDoc();
			String template = doc.processTemplate(BeautiConfig.TEMPLATE_DIR + "/Standard.xml");
			doc.loadTemplate(templateEdit == null ? template : templateEdit.apply(template));

			List<Distribution> distributions = new ArrayList<>();
			for (TensorDistribution prior : priors) {
				doc.registerPlugin((BEASTInterface) prior.paramInput.get());
				for (Object inner : prior.listActiveBEASTObjects()) {
					if (inner instanceof TensorDistribution) {
						doc.registerPlugin((BEASTInterface) inner);
					}
				}
				doc.registerPlugin(prior);
				distributions.add(prior);
			}
			Input<List<Distribution>> listInput =
					new Input<>("distribution", "priors", distributions, Distribution.class);

			for (int i = 0; i < priors.size(); i++) {
				InputEditor editor = doc.getInputEditorFactory().createInputEditor(
						listInput, i, (BEASTInterface) priors.get(i), false, InputEditor.ExpandOption.FALSE,
						InputEditor.ButtonStatus.NONE, null, doc);
				assertNotNull(editor, "no input editor created for row " + i);

				ComboBox<?> comboBox = findComboBox(editor.getComponent());
				List<String> labels = new ArrayList<>();
				collectLabels(editor.getComponent(), labels);
				rows.add(new Row(
						comboBox == null ? null : comboBox.getItems().stream().map(item -> ((BeautiSubTemplate) item).getID()).toList(),
						comboBox == null || comboBox.getValue() == null ? null : ((BeautiSubTemplate) comboBox.getValue()).getID(),
						labels));
			}
		}, error);
		rethrow(error);
		return rows;
	}

	/** texts of the labels in the node tree rooted at node **/
	private static void collectLabels(Node node, List<String> labels) {
		if (node instanceof Label label) {
			labels.add(label.getText());
		}
		if (node instanceof Parent parent) {
			for (Node child : parent.getChildrenUnmodifiable()) {
				collectLabels(child, labels);
			}
		}
	}

	/** for each combo box of templates in the node tree rooted at node, the ids of the templates it offers **/
	private static void collectPickers(Node node, List<List<String>> pickers) {
		if (node instanceof ComboBox<?> comboBox) {
			pickers.add(comboBox.getItems().stream()
					.filter(item -> item instanceof BeautiSubTemplate)
					.map(item -> ((BeautiSubTemplate) item).getID()).toList());
		}
		if (node instanceof Parent parent) {
			for (Node child : parent.getChildrenUnmodifiable()) {
				collectPickers(child, pickers);
			}
		}
	}

	/** fail with the error of the task that ran on the JavaFX thread, if there was one **/
	private static void rethrow(AtomicReference<Throwable> error) {
		if (error.get() instanceof AssertionError e) {
			throw e;
		}
		if (error.get() != null) {
			error.get().printStackTrace();
			fail("test could not be run: " + error.get());
		}
	}


	/**
	 * Convenience overload for the common case: wraps {@code param} in a fresh IID(Normal)
	 * prior, just like {@link #distrNamesOfferedFor(TensorDistribution, BEASTInterface,
	 * BEASTInterface)} but without the caller having to build that prior by hand.
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private Set<String> distrNamesOfferedFor(RealVectorParam<?> param, String paramID) throws Exception {
		param.setID(paramID);

		Normal normal = new Normal();
		normal.initByName(
				"mean", new RealScalarParam<>(0.0, Real.INSTANCE),
				"sigma", new RealScalarParam<>(1.0, PositiveReal.INSTANCE));

		// wrap param in a valid prior so there is a TensorDistribution to hang the
		// "distr" editor off, just like a row already in the Priors panel
		IID iid = new IID();
		iid.initByName("param", param, "distr", normal);
		iid.setID(paramID + ".prior");

		return distrNamesOfferedFor(iid, param, normal);
	}


	/**
	 * Builds a single-item "distribution" list (as PriorListInputEditor does for the
	 * Priors panel) around the already-initialised {@code prior} (with IDs already set
	 * on {@code prior}, {@code param} and {@code distr}), creates the "distr" combo box
	 * editor for it exactly the way BEAUti does, and returns the display names of the
	 * distributions offered in its combo box (empty if none are compatible -- BEAUti
	 * shows no combo box at all in that case, rather than an empty one). {@code distr}
	 * may be {@code null} for a TensorDistribution with no separate nested distribution
	 * object of its own (e.g. MarkovChainDistribution, unlike IID/Dirichlet's "distr"/
	 * "alpha").
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private Set<String> distrNamesOfferedFor(TensorDistribution<?, ?> prior, BEASTInterface param, BEASTInterface distr) throws Exception {
		AtomicReference<Throwable> error = new AtomicReference<>();
		AtomicReference<Set<String>> result = new AtomicReference<>();
		runOnFXThread(() -> {
			BeautiDoc doc = new BeautiDoc();
			doc.loadTemplate(doc.processTemplate(BeautiConfig.TEMPLATE_DIR + "/Standard.xml"));

			doc.registerPlugin(param);
			if (distr != null) {
				doc.registerPlugin(distr);
			}
			doc.registerPlugin((BEASTInterface) prior);

			List<Distribution> distributions = new ArrayList<>(List.of((Distribution) prior));
			Input<List<Distribution>> listInput =
					new Input<>("distribution", "priors", distributions, Distribution.class);

			// this is what PriorListInputEditor.addPluginItem does for every row shown
			// in the Priors panel
			InputEditor editor = doc.getInputEditorFactory().createInputEditor(
					listInput, 0, (BEASTInterface) prior, false, InputEditor.ExpandOption.FALSE,
					InputEditor.ButtonStatus.NONE, null, doc);
			assertNotNull(editor, "no input editor created for the distr list item");

			ComboBox<?> comboBox = findComboBox(editor.getComponent());
			result.set(comboBox == null ? Set.of() : comboBox.getItems().stream()
					.map(item -> ((BeautiSubTemplate) item).toString())
					.collect(Collectors.toSet()));
		}, error);

		if (error.get() != null) {
			error.get().printStackTrace();
			fail("test could not be run: " + error.get());
		}
		return result.get();
	}


	/** first combo box in the node tree rooted at node, or null if there is none **/
	private static ComboBox<?> findComboBox(Node node) {
		if (node instanceof ComboBox<?> comboBox) {
			return comboBox;
		}
		if (node instanceof Parent parent) {
			for (Node child : parent.getChildrenUnmodifiable()) {
				ComboBox<?> comboBox = findComboBox(child);
				if (comboBox != null) {
					return comboBox;
				}
			}
		}
		return null;
	}


	/** run task on the JavaFX application thread, recording any exception in error **/
	private static void runOnFXThread(FXTask task, AtomicReference<Throwable> error) throws InterruptedException {
		CountDownLatch latch = new CountDownLatch(1);
		Platform.runLater(() -> {
			try {
				task.run();
			} catch (Throwable e) {
				error.set(e);
			} finally {
				latch.countDown();
			}
		});
		if (!latch.await(120, TimeUnit.SECONDS)) {
			throw new AssertionError("timed out waiting for JavaFX thread");
		}
	}

	private interface FXTask {
		void run() throws Exception;
	}
}
