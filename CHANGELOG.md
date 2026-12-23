# BEAST 3 Changelog (vs BEAST 2)

This is a high-level summary of what changed between BEAST 2 and BEAST 3 and why.
For class-by-class migration mappings and step-by-step porting instructions, see
[`scripts/migration-guide.md`](scripts/migration-guide.md).

---

## Build & Tooling

- **Ant replaced by Maven** — multi-module POM (`beast-pkgmgmt`, `beast-base`, `beast-fx`). Dependencies are declared in `pom.xml` and resolved automatically; no manual JAR management.
- **Java 25 required** — target release is Java 25 (was Java 8 / 11 in BEAST 2). A bundled JavaFX JDK is no longer needed.
- **JPMS modules** — each subproject has a `module-info.java`. The core inference engine (`beast.base`) has no JavaFX dependency and can run headlessly; the GUI (`beast.fx`) is a separate module. All three modules are declared as `open module` for reflection-based XML unmarshalling.
- **Project structure** — `beast3/` root contains `beast-pkgmgmt/`, `beast-base/`, and `beast-fx/`. BEAGLE is resolved from [Maven Central](https://repo1.maven.org/maven2/io/github/beagle-dev/beagle/).

## Strongly Typed Spec System

- **New `beast.base.spec` hierarchy** — replaces loosely-typed `Input<RealParameter>` / `Input<Function>` with compile-time-checked typed inputs (e.g., `Input<RealScalar<PositiveReal>>`).
- **Scalar / Vector / Tensor parameter types** — `RealScalarParam`, `RealVectorParam`, `IntScalarParam`, `IntVectorParam`, `BoolScalarParam`, `BoolVectorParam`, `SimplexParam` replace the old `RealParameter`, `IntegerParameter`, `BooleanParameter`.
- **Domain types replace explicit bounds** — `PositiveReal`, `UnitInterval`, `Real`, `PositiveInt`, `NonNegativeInt`, etc. replace `lower="0"` / `upper="1"` XML attributes. Domains propagate through the model graph at initialization time.
- **"Distribution IS the prior" pattern** — in BEAST 2, a prior is `Prior(x=parameter, distr=distribution)`. In BEAST 3, each distribution has a `param` input directly (inherited from `TensorDistribution`); no separate `Prior` wrapper needed.
- **Declared domains of inputs: a mismatch is deprecated** — a typed input such as Gamma's `alpha` (`RealScalar<PositiveReal>`) still accepts a parameter whose domain does not fit, e.g. `domain="Real"`, but BEAST now logs a warning naming the input, the parameter and both domains, and saying how to fix it. A parameter whose domain is the declared one or a sub-domain of it fits (e.g. `PositiveReal` where `NonNegativeReal` is declared). This will be an error in a future version, so set the domain the input declares on each parameter. See [#226](https://github.com/CompEvol/beast3/issues/226).
- **Spec classes coexist with legacy** — deprecated legacy classes remain, linking to their spec replacements. Packages can migrate incrementally.

## New Distributions & Operators

Genuinely new components not present in BEAST 2:

**Distributions:**
- `Cauchy` — location/scale parameterization
- `Bernoulli` — discrete boolean distribution with probability `p`
- `IntUniform` — discrete uniform over integer range
- `CountPrior` — prior on a vector of indicators: a distribution (e.g. `Poisson`) on the number that are on, with every placement of that number equally probable. Used by the random local clock and EBSP templates in place of `Poisson` on `IntSum(indicators)`, so that the whole prior is in the model rather than half of it in `BitFlipOperator`'s Hastings ratio. With `CountPrior`, use `BitFlipOperator` with `uniform="false"`; `uniform="true"` would apply the correction twice, and BEAST stops with an error if the two are combined. XML with `Poisson` on `IntSum` and the default `uniform="true"` keeps its meaning. See [#231](https://github.com/CompEvol/beast3/issues/231).
- `GammaMean` — mean parameterization of Gamma (alpha + mean, alternative to alpha + scale/rate)
- `IID` — applies a `ScalarDistribution` independently to each element of a vector parameter
- `OffsetReal` — wraps a distribution with an additive offset
- `TruncatedReal` — wraps a distribution with lower/upper truncation bounds

**Operators:**
- `IntervalScaleOperator` — scales intervals between consecutive node heights (preserves topology, changes relative branch lengths)
- `ScaleTreeOperator` — split from the old `ScaleOperator`; dedicated tree-scaling operator
- `UpDownOperator` (spec version) — `up`/`down` take `List<Scalable>`; uses Bactrian kernel by default
- `BactrianSubtreeScale` — subtree slide that scales the gap above the moved subtree in log space instead of adding a step in tree-height units, so its tuning parameter is unitless and one default works for substitution-scale and time-scaled trees ([#214](https://github.com/CompEvol/beast3/pull/214)). Ported from beast-phylonco

**Default tree operator set simplified** — BICEPS `EpochFlexOperator` / `TreeStretchOperator` replaced by spec `UpDownOperator` as the tree scaler. `BactrianSubtreeSlide` is replaced by `BactrianSubtreeScale`, with no size. The rest of the set (BactrianNodeOperator, Exchange, WilsonBalding) is unchanged.

## API Removals & Breaking Changes

- **Deprecated, to be removed in 3.0.0** — the BEAST 2 ("legacy") classes kept in BEAST 3 (about 100, marked `@Deprecated`: the old distributions, substitution models, speciation and coalescent models, operators and `RealParameter`-style parameters), and the `Function` interface. They exist so that BEAST 2 XML and packages keep working in 2.8; 3.0.0 will remove them. Package authors should move to the spec classes during the 2.8 series; [`scripts/migration-guide.md`](scripts/migration-guide.md) gives the class-by-class mappings. See [#211](https://github.com/CompEvol/beast3/issues/211) and [#210](https://github.com/CompEvol/beast3/issues/210).
- **`StateNode` is no longer a `Function`** — classes that relied on `StateNode` implementing `Function` must either use the typed spec parameter or explicitly implement `Function`.
- **`StateNode.scale()` removed** — implement the `Scalable` interface instead if your `StateNode` needs to support scaling.
- **`Evaluator` removed** — `beast.base.inference.Evaluator` is gone; impacts MCMC-derived classes that used it for custom acceptance logic.
- **`AscertainedAlignment` removed** — use the standard `Alignment` class instead.
- **`SliceOperator` removed** — the univariate slice sampler needed the removed `Evaluator` and evaluated the posterior several times per move. No BEAUti template used it. Use a scale or random-walk operator instead.
- **Alignment `taxon=sequence` shorthand removed** — `Alignment` is no longer a name/value map (`Map` and `TreeTipData` are gone), so sequences can't be given as one attribute or key per taxon (`Carp="ATGG…"` in XML, `Carp: "ATGG…"` in JSON). List them explicitly: `<sequence taxon="Carp" value="ATGG…"/>` in XML, `sequence: [{spec: "Sequence", taxon: "Carp", value: "ATGG…"}]` in JSON. BEAUti always wrote the explicit form.
- **Vector parameters refuse values that do not fit the dimension** — a spec vector parameter (`RealVectorParam`, `IntVectorParam`, `BoolVectorParam`, `SimplexParam`, `IntSimplexParam`) must have either 1 value, used for every element (`value="1.0" dimension="4"`), or one value per element. Without `dimension`, the number of values is the dimension, as before. XML such as `value="0.1 0.2" dimension="3"` used to become `[0.1, 0.2, 0.1]` without warning, and now gives an error. BEAUti shows the same error in a prior's inline field and in the dialog of its "initial" button. `setDimension()` keeps the `value` input consistent with the new dimension. See [#244](https://github.com/CompEvol/beast3/issues/244).
- **Operator input types narrowed** — spec operators accept typed parameters (e.g., `RealVectorParam` instead of `RealParameter`), `Scalable` instead of raw `StateNode`.
- **`DeltaExchangeOperator`** — adds typed inputs (`rvparameter`, `ivparameter`, `rsparameter`, `isparameter`) alongside the legacy untyped input.

- **`YuleModel` and `BirthDeathGernhard08Model` are densities of the labelled tree by default** — `type` now defaults to `labeled` (was `unscaled`) and `YuleModel` has the `type` input too. With `labeled` the density is that of the labelled tree, topology and node ages, and integrates to 1 over labelled trees, as the coalescent priors do; before, the default was the density of the node ages alone without its `n!`, which exceeds the labelled density by `(n-1)!/2^(n-1)`, so a marginal likelihood under Yule or birth-death could not be compared with one under a coalescent prior. Inference under one prior with a fixed number of taxa is unchanged; logged prior and posterior values shift by that constant. `type="unscaled"` gives the old values (#408).

## Package System

- **`module-info.java` service discovery** (primary) — packages declare `provides beast.base.core.BEASTInterface with ...` in their module descriptor. BEAST scans module descriptors in the boot layer and plugin layers at startup.
- **`version.xml` service discovery** (fallback) — still supported for non-modular JARs. Deployed JARs without `module-info` are treated as automatic modules.
- **Packages loaded as JPMS module layers, decided by one planner** — before anything is loaded, a planner decides from everything installed (ZIP folders, the archive, Maven packages) which copy of each package and which jar of each module is loaded, with a reason for everything left out (`packagemanager -plan`). Rules: BEAST's own core and JavaFX come only from BEAST, never from a package's dependencies; of several installed copies the first that works is used; library versions with the same major version share one copy, and incompatible versions get their own copy in a separate layer; each Java package is in exactly one module; versions are ordered as Maven orders them, for ZIP and Maven packages alike. See `beast-pkgmgmt/README.md` and [#298](https://github.com/CompEvol/beast3/issues/298).
- **Maven Central distribution** — packages can be published as plain Maven Central JARs. Users install via BEAUti's "Install from Maven" button or `packagemanager -maven groupId:artifactId:version`. Resolution uses Apache Maven Resolver; JARs are cached in `~/.beast/2.8/maven-repo/`.
- **Core versions a package works with** — a ZIP package states them in `version.xml` (`<depends on="BEAST.base" atleast=...>`), a Maven package in its POM, preferably as a range such as `[2.8.0-rc3,2.9.0-alpha)`. A version without an upper bound accepts only that minor version (2.8.x). BEAST.base and BEAST.app can be upgraded as packages within the installer's major version.
- **Installs take effect at the next start** — `packagemanager -maven` and BEAUti's Maven install download the package, check that it would load, and record it; they no longer load it into the running BEAST. An install that would not load is refused with the reason.
- **`-strictversions` works** — `beast -strictversions` loads exactly the package versions in the analysis's `required` attribute, from the archive (`packagemanager -add NAME -version V`); a missing version stops the run with the command that installs it.
- **Custom Maven repositories** — `packagemanager -addMavenRepository <url>` for organization-hosted repositories.
- **`maven-packages.xml`** — new config file (alongside `beauti.cfg`) tracks installed Maven packages.
- **Package locations** — `BEAST_PACKAGE_PATH` and the user package directory (`~/.beast/2.8/`) are the main ones. The system and BEAST installation directories are still read, after the user directory, and may be removed in a future release. The archive (`~/.beast/2.8/archive/<name>/<version>/`) holds versions installed for `-strictversions`.

## Release Packaging

- **macOS DMG with shared JRE** — `jpackage` builds a single `BEAST.app` with a bundled JRE; BEAUti, TreeAnnotator, LogCombiner, and AppLauncher are lightweight shell-script wrapper `.app` bundles that share the runtime. DMG size reduced from ~1.1 GB to ~113 MB.

## Other Changes

- **Trace utilities moved** — `beast.base.trace` package extracted from the test tree into main source; these are general-purpose classes that downstream packages depend on.

## Dependency Updates

| Dependency | BEAST 2 | BEAST 3 |
|---|---|---|
| Java | 8 / 11 | 25 |
| Build system | Ant | Maven 3.9+ |
| Math library | commons-math3 3.6.1 | commons-math4-legacy 4.0-beta1, commons-numbers 1.2, commons-rng 1.6, commons-statistics 1.2 |
| ANTLR | 4.x (bundled) | antlr4-runtime 4.13.2 (Maven dependency) |
| JavaFX | Bundled with JDK | 25.0.2 (Maven dependency) |
| JUnit | JUnit 4 | JUnit 5 (Jupiter 5.8.2), JUnit 4 retained for compatibility |
| GUI testing | — | TestFX 4.0.18 + openjfx-monocle 21.0.2 (headless) |
| Maven Resolver | — | maven-resolver-supplier-mvn4 2.0.16 (for package manager) |

## BEAUti & Templates

- **New default tree operator set** — spec `UpDownOperator` replaces BICEPS epoch operators as the tree scaler, and `BactrianSubtreeScale` replaces `BactrianSubtreeSlide`, in BEAUti-generated XML.
- **GTR rates have a Dirichlet prior** — in BEAUti, GTR now has its six rates (AC, AG, AT, CG, CT, GT) as one vector of proportions that sum to 1, with a Dirichlet(1,1,1,1,1,1) prior, instead of six separate rates with Gamma priors and the CT rate fixed to 1. The trace log has the columns `gtrRates.AC` ... `gtrRates.GT` instead of `rateAC` ... `rateGT`. The `GTR` class has a new `rates` input for this; the separate inputs `rateAC` ... `rateGT` still work in XML, so existing files are unaffected. A GTR analysis set up in BEAUti therefore has a different prior from the same analysis set up in BEAST 2.7 (#146). XML saved by BEAUti from earlier BEAST 3 builds with GTR still runs in BEAST, but should be set up again in BEAUti rather than reopened there, because its six separate rates no longer match the GTR template.
- **More weight on the substitution model operators** — in BEAUti-generated XML the operator on the base frequencies has weight 0.2 (was 0.05), for HKY, TN93 and GTR, and the operator on the GTR rates has weight 1 (was 0.25 over five operators). With the old weights these parameters had an ESS five to ten times lower than the rest of the analysis. They are still meant to be the slowest to mix, because their proposals are the most expensive, but not by that much.
- **fxtemplates namespacing** — `beast-fx` templates moved to `beast.fx/fxtemplates/` (module-unique resource path) to avoid JPMS split-package conflicts. External packages use their own namespace (e.g., `beast.morph.models.fx/fxtemplates/`).
- **Module resource scanning** — `BeautiDoc.processTemplate()` scans JPMS module resources in addition to filesystem directories, enabling templates to be discovered from JARs on the module path.
- **"Install from Maven" UI** — new button in the BEAUti package manager dialog for installing packages by Maven coordinates.

## Testing

- **JUnit 5** — primary test framework (JUnit Jupiter 5.8.2). JUnit 4 tests still compile via the vintage engine.
- **TestFX headless testing** — BEAUti GUI tests run headlessly via Monocle Glass platform (`openjfx-monocle`). No display server needed.
- **Slow-test profile** — operator and BEAUti tests that run long MCMC chains (1M–11M iterations) are tagged `@Tag("slow")` and excluded from the default build. Run with `mvn test -Pslow-tests`.
