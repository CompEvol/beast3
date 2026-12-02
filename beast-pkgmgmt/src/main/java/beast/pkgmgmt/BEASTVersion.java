package beast.pkgmgmt;

/**
 * Version information for the beast-pkgmgmt module (package manager).
 * <p>
 * To cut a final release, set {@code PRERELEASE} to {@code null}.
 *
 * @author Alexei Drummond
 * @author Andrew Rambaut
 */
public class BEASTVersion extends Version {

    /**
     * Version string: assumed to be in format x.x.x
     */
    private static final String VERSION = "2.8.0";

    private static final String DATE_STRING = "2002-2026";

    /**
     * Pre-release label appended to the version string (e.g. "beta1", "rc1").
     * Set to {@code null} for a final release.
     */
    private static final String PRERELEASE = "rc4";

    private static final String PROGRAM_NAME = "BEAST";

    private static final String BEAST_WEBPAGE = "http://beast2.org/";

    private static final String BEAST_SOURCE = "https://github.com/CompEvol/beast3";

    @Override
	public String getVersion() {
        return VERSION;
    }

    @Override
    public boolean isPrerelease() {
        return PRERELEASE != null && !PRERELEASE.isEmpty();
    }

    @Override
    public String getPrereleaseDescription() {
        return PRERELEASE;
    }

	@Override
	public String getVersionString() {
        return "v" + VERSION + (isPrerelease() ? " " + PRERELEASE : "");
    }

    /**
     * Major.minor of {@link #getVersion()}, e.g. {@code "2.8"} from {@code "2.8.0"}.
     */
    public String getMajorMinorVersion() {
        String version = getVersion();
        int first = version.indexOf('.');
        if (first < 0) {
            return version;
        }
        int second = version.indexOf('.', first + 1);
        return second < 0 ? version : version.substring(0, second);
    }

    @Override
	public String getDateString() {
        return DATE_STRING;
    }

    @Override
	public String[] getCredits() {
        return new String[]{
                "Designed and developed by",
                "Remco Bouckaert, Alexei J. Drummond, Andrew Rambaut & Marc A. Suchard",
                "",
                "Centre for Computational Evolution",
                "University of Auckland",
                "r.bouckaert@auckland.ac.nz",
                "alexei@cs.auckland.ac.nz",
                "",
                "Institute of Evolutionary Biology",
                "University of Edinburgh",
                "a.rambaut@ed.ac.uk",
                "",
                "David Geffen School of Medicine",
                "University of California, Los Angeles",
                "msuchard@ucla.edu",
                "",
                "Downloads, Help & Resources:",

                BEAST_WEBPAGE,
                "",
                "Source code distributed under the GNU Lesser General Public License:",
                BEAST_SOURCE,
                "",
                "BEAST developers:",
                "Alex Alekseyenko, Trevor Bedford, Erik Bloomquist, Joseph Heled, ",
                "Sebastian Hoehna, Denise Kuehnert, Philippe Lemey, Wai Lok Sibon Li, ",
                "Gerton Lunter, Sidney Markowitz, Vladimir Minin, Michael Defoin Platel, ",
                "Oliver Pybus, Tim Vaughan, Chieh-Hsi Wu, Walter Xie",
                "",
                "Thanks to:",
                "Roald Forsberg, Beth Shapiro and Korbinian Strimmer"};
    }

    @Override
	public String getHTMLCredits() {
        return
                "<p>Designed and developed by<br>" +
                        "Remco Bouckaert, Alexei J. Drummond, Andrew Rambaut and Marc A. Suchard</p>" +
                        "<p>Centre for Computational Evolution, University of Auckland<br>" +
                        "<a href=\"mailto:r.bouckaert@auckland.ac.nz\">r.bouckaert@auckland.ac.nz</a><br>" +
                        "<a href=\"mailto:alexei@cs.auckland.ac.nz\">alexei@cs.auckland.ac.nz</a></p>" +
                        "<p>Institute of Evolutionary Biology, University of Edinburgh<br>" +
                        "<a href=\"mailto:a.rambaut@ed.ac.uk\">a.rambaut@ed.ac.uk</a></p>" +
                        "<p>David Geffen School of Medicine, University of California, Los Angeles<br>" +
                        "<a href=\"mailto:msuchard@ucla.edu\">msuchard@ucla.edu</a></p>" +
                        "<p><a href=\"" + BEAST_WEBPAGE + "\">" + BEAST_WEBPAGE + "</a></p>" +
                        "<p>Source code distributed under the GNU LGPL:<br>" +
                        "<a href=\"" + BEAST_SOURCE + "\">" + BEAST_SOURCE + "</a></p>" +
                        "<p>BEAST developers:<br>" +
                        "Alex Alekseyenko, Erik Bloomquist, Joseph Heled, Sebastian Hoehna, Philippe Lemey,<br>" +
                        "Wai Lok Sibon Li, Gerton Lunter, Sidney Markowitz, Vladimir Minin,<br>" +
                        "Michael Defoin Platel, Oliver Pybus, Tim Vaughan, Chieh-Hsi Wu, Walter Xie,<br>" +
                        "Denise Kuehnert</p>" +
                        "<p>Thanks to Roald Forsberg, Beth Shapiro and Korbinian Strimmer</p>";
    }

	public String getProgramName() {
        return PROGRAM_NAME;
    }

	public static BEASTVersion INSTANCE = new BEASTVersion();
	
	
}
