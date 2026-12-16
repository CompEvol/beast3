package beastfx.app.inputeditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import beast.base.spec.domain.Int;
import beast.base.spec.domain.NonNegativeInt;
import beast.base.spec.domain.NonNegativeReal;
import beast.base.spec.domain.PositiveInt;
import beast.base.spec.domain.PositiveReal;
import beast.base.spec.domain.Real;
import beast.base.spec.domain.UnitInterval;
import beast.base.spec.inference.distribution.Geometric;
import beast.base.spec.inference.distribution.IID;
import beast.base.spec.inference.distribution.Normal;
import beast.base.spec.inference.distribution.OffsetInt;
import beast.base.spec.inference.distribution.Poisson;
import beast.base.spec.inference.distribution.TruncatedInt;
import beast.base.spec.inference.distribution.TruncatedReal;
import beast.base.spec.inference.parameter.IntScalarParam;
import beast.base.spec.inference.parameter.BoolVectorParam;
import beast.base.spec.inference.parameter.RealScalarParam;
import beast.base.spec.inference.parameter.RealVectorParam;

/**
 * Tests for {@link PriorEditorUtil#valueToString}, which gives the value of a parameter in the
 * invalid initial value message, {@link PriorEditorUtil#supportOutsideDomainMessage}, and the
 * texts of a prior row: {@link PriorEditorUtil#initialValueText},
 * {@link PriorEditorUtil#rowTipText} and {@link PriorEditorUtil#innerDistributionText}. It is
 * in this package because the methods are package private.
 */
public class PriorEditorUtilTest {

	@Test
	void vectorHasNoTrailingSpace() {
		RealVectorParam<Real> freqs = new RealVectorParam<>(new double[]{0.3, 0.3, 0.3, 0.3}, Real.INSTANCE);
		freqs.setID("freqParameter.s:anolis");
		// toString() (ParameterUtils.paramToString) is left as it is, trailing space included
		assertTrue(freqs.toString().endsWith(" "), "toString() is not changed: «" + freqs + "»");
		assertEquals("freqParameter.s:anolis{4}: 0.3 0.3 0.3 0.3", PriorEditorUtil.valueToString(freqs, 5));
		assertEquals("The value of freqParameter.s:anolis{4}: 0.3 0.3 0.3 0.3 is not valid.",
				"The value of " + PriorEditorUtil.valueToString(freqs, 5) + " is not valid.");
	}

	@Test
	void longVectorIsShortened() {
		double[] values = new double[10];
		Arrays.fill(values, 1.0);
		RealVectorParam<Real> rates = new RealVectorParam<>(values, Real.INSTANCE);
		rates.setID("rates");
		// the shape still gives the full size
		assertEquals("rates{10}: 1.0 1.0 1.0 1.0 1.0 ...", PriorEditorUtil.valueToString(rates, 5));
		// as many values as shown, or fewer: all of them, no "..."
		assertEquals("rates{10}: 1.0 1.0 1.0 1.0 1.0 1.0 1.0 1.0 1.0 1.0", PriorEditorUtil.valueToString(rates, 10));
		assertEquals(rates.toString().trim(), PriorEditorUtil.valueToString(rates, 20));
	}

	@Test
	void boolVectorIsShortened() {
		BoolVectorParam selected = new BoolVectorParam(new boolean[]{true, false, true});
		selected.setID("isSelected");
		assertEquals("isSelected{3}: true false ...", PriorEditorUtil.valueToString(selected, 2));
	}

	@Test
	void scalarIsUnchanged() {
		RealScalarParam<Real> mu = new RealScalarParam<>(5.0, Real.INSTANCE);
		mu.setID("mu");
		assertEquals("mu: 5.0", PriorEditorUtil.valueToString(mu, 1));
	}

	/** the "initial = [...]" button separates values by commas, so it must not use a decimal comma **/
	@Test
	void initialValueTextDoesNotDependOnLocale() {
		Locale saved = Locale.getDefault();
		try {
			Locale.setDefault(Locale.GERMANY);
			RealVectorParam<Real> p = new RealVectorParam<>(new double[]{0.123456, 0.354321}, Real.INSTANCE);
			assertEquals("initial = [0.12, 0.35]", PriorEditorUtil.initialValueText(p));
		} finally {
			Locale.setDefault(saved);
		}
	}

	@Test
	void initialValueTextShortensLongVector() {
		double[] values = new double[10];
		Arrays.fill(values, 1.0);
		RealVectorParam<Real> p = new RealVectorParam<>(values, Real.INSTANCE);
		assertEquals("initial = [1.0, 1.0, 1.0, 1.0, ...] ; dim=10", PriorEditorUtil.initialValueText(p));
	}

	/** values of ordinary size are written without exponent, and keep their integer part **/
	@Test
	void initialValueTextHasNoExponentForOrdinaryValues() {
		RealVectorParam<Real> p = new RealVectorParam<>(new double[]{380.1234, 123456.5, 0.0333333}, Real.INSTANCE);
		assertEquals("initial = [380, 123457, 0.033]", PriorEditorUtil.initialValueText(p));
	}

	/** a Normal prior on a parameter with ID "kappa.s:test" **/
	private static Normal normalPriorOnKappa() {
		RealScalarParam<Real> kappa = new RealScalarParam<>(2.0, Real.INSTANCE);
		kappa.setID("kappa.s:test");
		Normal normal = new Normal();
		normal.initByName("param", kappa,
				"mean", new RealScalarParam<>(0.0, Real.INSTANCE),
				"sigma", new RealScalarParam<>(1.0, PositiveReal.INSTANCE));
		normal.setID("KappaPrior.s:test");
		return normal;
	}

	/** an editor has no document before it is attached to a panel **/
	@Test
	void rowTipTextWithoutDoc() {
		assertEquals("Prior on kappa.s:test", PriorEditorUtil.rowTipText(null, normalPriorOnKappa(), "kappa"));
	}

	@Test
	void rowTipTextAddsTemplateDescription() {
		Normal normalPrior = normalPriorOnKappa();
		BeautiDoc doc = new BeautiDoc();
		doc.tipTextMap.put(normalPrior.getID(), "transition/transversion ratio");
		assertEquals("Prior on kappa.s:test: transition/transversion ratio",
				PriorEditorUtil.rowTipText(doc, normalPrior, "kappa"));
	}

	/** an IID that no template creates, like BDMM-Prime's ZeroExcludingRealIID **/
	@SuppressWarnings("rawtypes")
	static class ZeroSkippingIID extends IID {
	}

	/** IID(Normal(0, 1)) on a 2-dimensional real vector **/
	@SuppressWarnings({"rawtypes", "unchecked"})
	private static IID normalIID(IID iid) {
		Normal normal = new Normal();
		normal.initByName(
				"mean", new RealScalarParam<>(0.0, Real.INSTANCE),
				"sigma", new RealScalarParam<>(1.0, PositiveReal.INSTANCE));
		iid.initByName("param", new RealVectorParam<>(new double[]{0.5, 0.5}, Real.INSTANCE), "distr", normal);
		return iid;
	}

	/** a row without a dropdown names its prior by its class, followed by what it is built from **/
	@Test
	void priorTextNamesThePriorAndWhatIsInside() {
		// not built from distributions: the name only
		assertEquals("Normal", PriorEditorUtil.priorText(normalPriorOnKappa()));
		assertEquals("IID: Normal[0.0,1.0]", PriorEditorUtil.priorText(normalIID(new IID<>())));
		// words are separated, capitals at the end are kept together
		assertEquals("Zero Skipping IID: Normal[0.0,1.0]", PriorEditorUtil.priorText(normalIID(new ZeroSkippingIID())));
		assertEquals("", PriorEditorUtil.priorText(null));
	}

	private static BeautiSubTemplate templateFor(Class<?> c) {
		BeautiSubTemplate template = new BeautiSubTemplate();
		template.classInput.setValue(c.getName(), template);
		template._class = c;
		return template;
	}

	/** a template for a superclass does not create the class, so it is not a match **/
	@Test
	void templateOfMatchesTheExactClassOnly() {
		BeautiSubTemplate forNormal = templateFor(Normal.class);
		BeautiSubTemplate forIID = templateFor(IID.class);
		List<BeautiSubTemplate> templates = List.of(forNormal, forIID);

		assertSame(forIID, PriorEditorUtil.templateOf(new IID<>(), templates));
		assertSame(forNormal, PriorEditorUtil.templateOf(new Normal(), templates));
		assertNull(PriorEditorUtil.templateOf(new ZeroSkippingIID(), templates), "a subclass of a templated class");
		assertNull(PriorEditorUtil.templateOf(new Poisson(), templates), "a class without a template");
		assertNull(PriorEditorUtil.templateOf(null, templates));
		assertNull(PriorEditorUtil.templateOf(new IID<>(), null));
	}

	/** IID with Normal(0, 1) inside, as in PriorReplacementTest.IIDFixture **/
	@Test
	void innerDistributionTextOfIID() {
		RealVectorParam<Real> rates = new RealVectorParam<>(new double[]{0.5, 0.5}, Real.INSTANCE);
		Normal normal = new Normal();
		normal.initByName(
				"mean", new RealScalarParam<>(0.0, Real.INSTANCE),
				"sigma", new RealScalarParam<>(1.0, PositiveReal.INSTANCE));
		IID<?,?,?> iid = new IID<>();
		iid.initByName("param", rates, "distr", normal);
		assertEquals("Normal[0.0,1.0]", PriorEditorUtil.innerDistributionText(iid));
		// in the dropdown of the row it follows the name of the prior
		assertEquals("IID: Normal[0.0,1.0]", PriorEditorUtil.distrLabel("IID", iid));
	}

	/**
	 * BEAUti's check that a prior's support fits the parameter's domain compares integer
	 * domains with their inclusive bounds, as the runtime does: Bounded(Poisson, [0, 10]) on
	 * a PositiveInt parameter is reported, [1, 10] is not.
	 */
	@Test
	void boundedPoissonOnPositiveInt() {
		for (int lower : new int[] {0, 1}) {
			IntScalarParam<PositiveInt> k = new IntScalarParam<>(3, PositiveInt.INSTANCE);
			k.setID("k");
			Poisson poisson = new Poisson(null, new RealScalarParam<>(2.0, NonNegativeReal.INSTANCE));
			TruncatedInt bounded = new TruncatedInt();
			bounded.initByName("distribution", poisson, "lower", new IntScalarParam<>(lower, Int.INSTANCE),
					"upper", new IntScalarParam<>(10, Int.INSTANCE), "param", k);
			String message = PriorEditorUtil.supportOutsideDomainMessage(bounded);
			if (lower == 0) {
				assertNotNull(message, "a prior from 0 on PositiveInt must be reported");
				assertTrue(message.contains("at least 1"), message);
			} else {
				assertNull(message);
			}
		}
	}

	/** real domains keep their bound as it is: a prior from 0 fits PositiveReal, one from -1 does not */
	@Test
	void boundedNormalOnPositiveReal() {
		for (double lower : new double[] {0.0, -1.0}) {
			RealScalarParam<PositiveReal> kappa = new RealScalarParam<>(2.0, PositiveReal.INSTANCE);
			kappa.setID("kappa");
			Normal normal = new Normal(null, new RealScalarParam<>(0.0, Real.INSTANCE),
					new RealScalarParam<>(1.0, PositiveReal.INSTANCE));
			TruncatedReal bounded = new TruncatedReal();
			bounded.initByName("distribution", normal, "lower", new RealScalarParam<>(lower, Real.INSTANCE),
					"upper", new RealScalarParam<>(10.0, Real.INSTANCE), "param", kappa);
			String message = PriorEditorUtil.supportOutsideDomainMessage(bounded);
			if (lower < 0) {
				assertNotNull(message);
			} else {
				assertNull(message, message);
			}
		}
	}

	/** a template for the given class, enough for closestDomainPerClass (not initialised) */
	private static BeautiSubTemplate template(String id, String className) {
		BeautiSubTemplate t = new BeautiSubTemplate();
		t.setID(id);
		t.classInput.setValue(className, t);
		return t;
	}

	private static List<String> offered(Class<?> paramDomain, List<BeautiSubTemplate> templates, List<Class<?>> domains) {
		return PriorEditorUtil.closestDomainPerClass(paramDomain, templates, domains).stream().map(BeautiSubTemplate::getID).toList();
	}

	/**
	 * Geometric with p = 0 gives every count probability 0: the initial value is within the
	 * prior's range, but BEAUti reports it, as MCMC cannot start from it.
	 */
	@Test
	void geometricWithPZeroIsReported() {
		RealScalarParam<UnitInterval> p = new RealScalarParam<>(0.3, UnitInterval.INSTANCE);
		IntScalarParam<NonNegativeInt> k = new IntScalarParam<>(2, NonNegativeInt.INSTANCE);
		k.setID("k");
		Geometric geometric = new Geometric(k, p);
		assertNull(PriorEditorUtil.invalidInitialValueMessage(geometric));
		p.set(0.0);
		String message = PriorEditorUtil.invalidInitialValueMessage(geometric);
		assertNotNull(message, "p = 0 not reported");
		assertTrue(message.contains("probability 0") && message.contains("k"), message);
	}

	/**
	 * Offset Int for a PositiveInt parameter starts as Poisson + 1. When the user then sets the
	 * offset to 0, the priors panel reports it (BEAST would stop at start, #291).
	 */
	@Test
	void offsetSetBackToZeroOnPositiveIntIsReported() {
		IntScalarParam<PositiveInt> k = new IntScalarParam<>(1, PositiveInt.INSTANCE);
		k.setID("k");
		IntScalarParam<Int> offset = new IntScalarParam<>(1, Int.INSTANCE);
		OffsetInt<PositiveInt> prior = new OffsetInt<>();
		prior.initByName("param", k, "domain", PositiveInt.INSTANCE, "offset", offset,
				"distribution", new Poisson(null, new RealScalarParam<>(0.693, NonNegativeReal.INSTANCE)));
		assertNull(PriorEditorUtil.supportOutsideDomainMessage(prior));
		offset.set(0);
		String message = PriorEditorUtil.supportOutsideDomainMessage(prior);
		assertNotNull(message, "offset 0 on a PositiveInt parameter not reported");
		assertTrue(message.contains("down to 0"), message);
	}

	/**
	 * Of several templates for the same class, the one whose domain is closest to the
	 * parameter's is offered: the same domain, then a narrower one, then a broader one.
	 * Other classes are not affected.
	 */
	@Test
	void closestDomainPerClass() {
		BeautiSubTemplate iid = template("IID", "IID");
		BeautiSubTemplate iidNonNegative = template("IID.nonNegative", "IID");
		BeautiSubTemplate iidUnit = template("IID.unitInterval", "IID");
		BeautiSubTemplate dirichlet = template("Dirichlet", "Dirichlet");
		List<BeautiSubTemplate> all = List.of(iid, dirichlet, iidNonNegative, iidUnit);
		List<Class<?>> domains = List.of(Real.class, UnitInterval.class, NonNegativeReal.class, UnitInterval.class);

		assertEquals(List.of("IID", "Dirichlet"), offered(Real.class, all, domains));
		assertEquals(List.of("Dirichlet", "IID.nonNegative"), offered(NonNegativeReal.class, all, domains));
		// broader: NonNegativeReal is one step from PositiveReal, Real two
		assertEquals(List.of("IID.nonNegative"), offered(PositiveReal.class,
				List.of(iid, iidNonNegative), List.of(Real.class, NonNegativeReal.class)));
		assertEquals(List.of("Dirichlet", "IID.unitInterval"), offered(UnitInterval.class, all, domains));
		// narrower before broader: for a NonNegativeReal parameter, UnitInterval before Real
		assertEquals(List.of("IID.unitInterval"), offered(NonNegativeReal.class,
				List.of(iid, iidUnit), List.of(Real.class, UnitInterval.class)));
		// equally close templates are all offered
		BeautiSubTemplate iid2 = template("IID.normal", "IID");
		assertEquals(List.of("IID", "IID.normal"), offered(Real.class,
				List.of(iid, iid2), List.of(Real.class, Real.class)));
	}
}
