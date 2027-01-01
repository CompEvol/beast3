package beastfx.app.inputeditor;


import beast.base.core.*;
import beast.base.core.Input.Validate;
import beast.base.evolution.alignment.Alignment;
import beast.base.evolution.alignment.FilteredAlignment;
import beast.base.evolution.alignment.Taxon;
import beast.base.evolution.alignment.TaxonSet;
import beast.base.evolution.branchratemodel.BranchRateModel;
import beast.base.evolution.operator.TipDatesRandomWalker;
import beast.base.evolution.substitutionmodel.SubstitutionModel;
import beast.base.evolution.tree.TraitSet;
import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeInterface;
import beast.base.inference.CompoundDistribution;
import beast.base.inference.Distribution;
import beast.base.inference.MCMC;
import beast.base.evolution.sitemodel.SiteModelInterface;
import beast.base.inference.State;
import beast.base.spec.evolution.sitemodel.SiteModel;
import beast.base.inference.StateNode;
import beast.base.inference.distribution.Prior;
import beast.base.inference.parameter.Parameter;
import beast.base.parser.*;
import beast.base.parser.XMLParser.RequiredInputProvider;
import beast.base.spec.evolution.branchratemodel.Base;
import beast.base.spec.evolution.branchratemodel.StrictClockModel;
import beast.base.spec.evolution.likelihood.GenericTreeLikelihood;
import beast.base.spec.evolution.tree.MRCAPrior;
import beast.base.spec.inference.distribution.Normal;
import beast.base.spec.inference.distribution.ScalarDistribution;
import beast.base.spec.inference.parameter.RealScalarParam;
import beast.base.spec.inference.parameter.RealVectorParam;
import beast.pkgmgmt.BEASTClassLoader;
import beast.pkgmgmt.PackageManager;
import beast.pkgmgmt.launcher.BeastLauncher;
import beastfx.app.beauti.BeautiTabPane;
import beastfx.app.inputeditor.spec.SiteModelInputEditor;
import beastfx.app.util.Alert;
import beastfx.app.util.FXUtils;
import beastfx.app.util.PartitionContextUtil;
import javafx.scene.control.ButtonType;
import javafx.stage.Stage;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.lang.module.ModuleReader;
import java.lang.module.ResolvedModule;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

//import beast.base.inference.parameter.RealParameter;


@Description("Beauti document in doc-view pattern, not useful in models")
public class BeautiDoc extends BEASTObject implements RequiredInputProvider {
    final static String STANDARD_TEMPLATE = BeautiConfig.TEMPLATE_DIR +"/Standard.xml";

    final public static int ALIGNMENT_PARTITION = 3;
    final public static int SITEMODEL_PARTITION = 0;
    final public static int CLOCKMODEL_PARTITION = 1;
    final public static int TREEMODEL_PARTITION = 2;

    public enum ActionOnExit {
        UNKNOWN, SHOW_DETAILS_USE_TEMPLATE, SHOW_DETAILS_USE_XML_SPEC, WRITE_XML, MERGE_AND_WRITE_XML
    }

    public List<Alignment> alignments = new ArrayList<>();

    final public Input<beast.base.inference.Runnable> mcmc = new Input<>("runnable", "main entry of analysis",
            Validate.REQUIRED);

    /** mcmc.get() is usually an MCMC, but a Runnable such as a path-sampling/stepping-stone
     *  driver can wrap its own MCMC as an input named "mcmc" instead of extending MCMC directly
     *  (see modelselection.inference.PathSampler). Use this instead of hard-casting mcmc.get()
     *  to MCMC, so picking such a Runnable in the MCMC panel doesn't crash BEAUti with a
     *  ClassCastException. Returns null if no MCMC can be found either way. */
    public MCMC getMCMC() {
        return getMCMC(mcmc.get());
    }

    /** Same unwrap as {@link #getMCMC()}, for a Runnable obtained from somewhere other than
     *  this doc's own mcmc input -- e.g. a freshly parsed XML file (parser.parseFile(...) also
     *  returns a plain Runnable, not necessarily an MCMC). */
    public static MCMC getMCMC(beast.base.inference.Runnable runnable) {
        if (runnable instanceof MCMC mcmc) {
            return mcmc;
        }
        // getInputValue("mcmc") would throw IllegalArgumentException if "mcmc" is not a
        // registered input name, so check containsKey first rather than relying on a catch.
        Object inner = (runnable != null && runnable.getInputs().containsKey("mcmc"))
                ? runnable.getInputValue("mcmc") : null;
        return (inner instanceof MCMC mcmc) ? mcmc : null;
    }

    public List<BranchRateModel> clockModels;
    // protected List<TreeDistribution> treePriors;
    /**
     * contains all loggers from the template *
     */

    public boolean autoSetClockRate = true;

    public boolean autoUpdateFixMeanSubstRate = true;
    /**
     * flags for whether parameters can be linked.
     * Once a parameter is linked, (un)linking in the alignment editor should be disabled
     */
    public boolean allowLinking = false;
    public boolean hasLinkedAtLeastOnce = false;

    /**
     * [0] = sitemodel [1] = clock model [2] = tree *
     */
    List<BEASTInterface>[] pPartitionByAlignments;
    List<BEASTInterface>[] pPartition;
    private List<Integer>[] currentPartitions;
    // partition names
    public List<PartitionContext> partitionNames = new ArrayList<>();
    Set<PartitionContext> possibleContexts = new HashSet<>();

    public BeautiConfig beautiConfig;
    public BeautiTabPane beauti;

    private String templateName = null;
    private String templateFileName = STANDARD_TEMPLATE;

    public Map<String, String> tipTextMap = new HashMap<>();

    /**
     * list of all beastObjects in the model, mapped by its ID *
     */
    public HashMap<String, BEASTInterface> pluginmap = null;
    private Map<BEASTInterface, String> reversePluginmap;
    /**
     * list of all beastObjects in the model that have an impact on the posterior
     */
    public List<BEASTInterface> posteriorPredecessors = null;
    List<BEASTInterface> likelihoodPredecessors = null;

    /**
     * set of all taxa in the model *
     */
    public Map<String,Taxon> taxaset = null;

    private boolean isExpertMode = false;

    public Set<InputEditor> currentInputEditors = new HashSet<>();

    /**
     * name of current file, used for saving (as opposed to saveAs) *
     */
    private String fileName = "";


    public Set<Input<?>> linked;

    public InputEditorFactory inputEditorFactory;

    /** used to capture Stdout and Stderr **/
    public static ByteArrayOutputStream baos = null;


    public InputEditorFactory getInputEditorFactory() {
        return inputEditorFactory;
    }

    public BeautiDoc() {
        // g_doc = this;
        setID("BeautiDoc");
        clear();
        inputEditorFactory = new InputEditorFactory(this);
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getFileName() {
        return fileName;
    }

    public String getTemplateName() {
        return templateName;
    }

    /**
     * Process the command line arguments of BEAUti.
     * <p>
     * An argument that cannot be processed is reported with an exception. This method
     * does not show a dialog and does not exit: at start up it runs outside the JavaFX
     * application thread, where a dialog cannot be shown, and the caller knows whether
     * there is a user to show one to (see {@code Beauti.start}).
     *
     * @throws IllegalArgumentException for an unknown argument, or one without its value
     */
    public ActionOnExit parseArgs(String[] args) throws XMLParserException, SAXException, IOException, ParserConfigurationException  {
        ActionOnExit endState = ActionOnExit.UNKNOWN;
        String outputFileName = "beast.xml";
        String xml = null;
        String templateXML = null;
        TraitSet traitset = null;

        int i = 0;
        while (i < args.length) {
            int old = i;
            if (args[i].equals("")) {
                i += 1;
            } else if (args[i].equals("-capture")) {
                // capture stderr and stdout
                // already done in beastfx.app.beauti.Beauti
                i += 1;
            } else if (args[i].equals("-xml")) {
                String fileName = value(args, i);
                xml = load(fileName);
                // XMLParser parser = new XMLParser();
                // m_doc.m_mcmc.setValue(parser.parseFile(fileName),
                // m_doc);
                this.fileName = nameFromFile(fileName);
                i += 2;
            } else if (args[i].equals("-template")) {
                String fileName = value(args, i);
                templateXML = processTemplate(fileName);
                templateFileName = fileName;
                templateName = nameFromFile(fileName);
                i += 2;
            } else if (args[i].equals("-nex")) {
                // NB: multiple -nex/-xmldata commands can be processed!
                String fileName = value(args, i);
                NexusParser parser = new NexusParser();
                parser.parseFile(new File(fileName));
                if (parser.filteredAlignments.size() > 0) {
                    for (Alignment data : parser.filteredAlignments) {
                        alignments.add(data);
                    }
                } else {
                    alignments.add(parser.m_alignment);
                }
                i += 2;
                traitset = parser.traitSet;
            } else if (args[i].startsWith("-fasta_")) {
                FastaImporter fastaImporter = new FastaImporter();
                if (args[i].equals("-fasta_nucleotide"))
                    fastaImporter.datatype = FastaImporter.dtype.nucleotide;
                else if (args[i].equals("-fasta_aminoacid"))
                    fastaImporter.datatype = FastaImporter.dtype.aminoacid;
                else
                    throw new IllegalArgumentException("Unknown command line argument " + args[i]);
                String fileName = value(args, i);
                List<BEASTInterface> results = fastaImporter.loadFile(new File(fileName));
				for (BEASTInterface o : results) {
					if (o.getID() != null && o.getID().contains(":")) {
						o.setID(o.getID().replaceAll(":", "-"));
					}
				}
                if (results != null && results.size()==1 && results.get(0) instanceof Alignment)
                    alignments.add((Alignment) results.get(0));
                i += 2;
            } else if (args[i].equals("-xmldata")) {
                // NB: multiple -xmldata/-nex commands can be processed!
                String fileName = value(args, i);
                Alignment alignment = (Alignment) BeautiAlignmentProvider.getXMLData(new File(fileName));
                alignments.add(alignment);
                i += 2;
            } else if (args[i].equals("-exitaction")) {
                if (value(args, i).equals("writexml")) {
                    endState = ActionOnExit.WRITE_XML;
                } else if (value(args, i).equals("usetemplate")) {
                    endState = ActionOnExit.SHOW_DETAILS_USE_TEMPLATE;
                } else if (value(args, i).equals("usexml")) {
                    endState = ActionOnExit.SHOW_DETAILS_USE_XML_SPEC;
                } else if (value(args, i).equals("merge")) {
                    endState = ActionOnExit.MERGE_AND_WRITE_XML;
                } else {
                    throw new IllegalArgumentException("Expected one of 'writexml','usetemplate' or 'usexml', not " + value(args, i));
                }
                i += 2;
            } else if (args[i].equals("-out")) {
                outputFileName = value(args, i);
                i += 2;
            } else if (args[i].equals("-noerr")) {
                System.setErr(new PrintStream(new OutputStream() {
                    @Override
                    public void write(int b) {
                    }
                }));
                i += 1;
            }

            if (i == old) {
                throw new IllegalArgumentException("Wrong argument: " + args[i]);
            }
        }

        initialize(endState, xml, templateXML, outputFileName);
        addTraitSet(traitset);
        return endState;
    } // parseArgs

    /** @return the value of argument i, which is the next argument */
    private static String value(String[] args, int i) {
        if (i + 1 >= args.length) {
            throw new IllegalArgumentException("Argument " + args[i] + " needs a value");
        }
        return args[i + 1];
    }

    public String nameFromFile(String fileName) {
        if (fileName.contains("/")) {
            return fileName.substring(fileName.lastIndexOf("/") + 1, fileName.length() - 4);
        } else if (fileName.contains("\\")) {
            return fileName.substring(fileName.lastIndexOf("\\") + 1, fileName.length() - 4);
        }
        return fileName.substring(0, fileName.length() - 4);
    }



    private Set<BeautiDocListener> listeners = new HashSet<>();

    public void addBeautiDocListener(BeautiDocListener listener) {
        listeners.add(listener);
    }

    @SuppressWarnings("unchecked")
    public void clear() {
        clockModels = new ArrayList<>();
        // treePriors = new ArrayList<>();
        alignments = new ArrayList<>();

        pPartitionByAlignments = new List[3];
        pPartition = new List[3];
        currentPartitions = new List[3];
        partitionNames = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            pPartitionByAlignments[i] = new ArrayList<>();
            pPartition[i] = new ArrayList<>();
            currentPartitions[i] = new ArrayList<>();
        }
        tipTextMap = new HashMap<>();

        pluginmap = new HashMap<>();
        reversePluginmap = new HashMap<>();
        taxaset = new HashMap<>();
        fileName = "";
        linked = new HashSet<>();
    }

    public void registerPlugin(BEASTInterface beastObject) {
        // first make sure to remove plug-ins when the id of a beastObject changed
        unregisterPlugin(beastObject);

        pluginmap.put(beastObject.getID(), beastObject);
        reversePluginmap.put(beastObject, beastObject.getID());
        if (beastObject instanceof Taxon) {
            Taxon taxon = (Taxon) beastObject;
            taxaset.put(taxon.getID(), taxon);
        }
    }

    public void unregisterPlugin(BEASTInterface beastObject) {
        taxaset.remove(beastObject.getID());
        // directly remove beast object from HashMap
        // relies on hashes of String being unique (which they should be).
        // is much more efficient (O(1)) than lookup in keySet (O(n)),
        // which matter when a lot of partitions are loaded
        // but less reliable since ID may have changed.
        String id = reversePluginmap.get(beastObject);
        if (id != null && pluginmap.containsKey(id)) {
            pluginmap.remove(id);
        }

//        String oldID = null;
//        for (String id : pluginmap.keySet()) {
//            if (pluginmap.get(id).equals(beastObject)) {
//                oldID = id;
//                break;
//            }
//        }
//        if (oldID != null) {
//            pluginmap.remove(oldID);
//        }
    }

    /**
     * remove all alignment data and model, and reload Standard template *
     */
    public void newAnalysis() {
        try {
            clear();
            BEASTObjectPanel.init();
            beautiConfig.clear();
            String xml = processTemplate(templateFileName);
            loadTemplate(xml);

            for (BeautiDocListener listener : listeners) {
                listener.docHasChanged();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void loadXML(File file) throws IOException, XMLParserException, SAXException, ParserConfigurationException  {
        String xml = load(file);
        extractSequences(xml);
        scrubAll(true, false);
        fireDocHasChanged();
    }

    /**
     * Check whether a file is a BEAST analysis XML file as produced by BEAUti, that is,
     * an XML file with a beautitemplate attribute on its top level element. This is the
     * same marker {@link #extractSequences(String)} uses to decide which template to load.
     * Used to tell a complete analysis apart from an alignment file when files are dropped
     * on BEAUti: analyses are loaded (model and MCMC settings included), anything else is
     * handed to the alignment importers.
     */
    static public boolean isBeautiAnalysisFile(File file) {
        if (!file.getName().toLowerCase().endsWith(".xml")) {
            return false;
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            Document doc = factory.newDocumentBuilder().parse(file);
            doc.normalize();
            NodeList nodes = doc.getElementsByTagName("*");
            Node topNode = nodes.item(0);
            return topNode != null && XMLParser.getAttribute(topNode, "beautitemplate") != null;
        } catch (Exception e) {
            // not XML, or XML that cannot be parsed: leave it to the alignment importers
            return false;
        }
    }

    public void loadNewTemplate(String fileName)  {
        templateFileName = fileName;
        newAnalysis();
    }

    public void importNexus(File file) throws IOException  {
        NexusParser parser = new NexusParser();
        parser.parseFile(file);
        if (parser.filteredAlignments.size() > 0) {
            for (Alignment data : parser.filteredAlignments) {
                addAlignmentWithSubnet(data, beautiConfig.partitionTemplate.get());
            }
        } else {
            addAlignmentWithSubnet(parser.m_alignment, beautiConfig.partitionTemplate.get());
        }
//      connectModel();
        addTraitSet(parser.traitSet);
//      fireDocHasChanged();
    }

//    public void importXMLAlignment(File file)  {
//        Alignment data = (Alignment) BeautiAlignmentProvider.getXMLData(file);
//        data.initAndValidate();
//        addAlignmentWithSubnet(data, beautiConfig.partitionTemplate.get());
////      connectModel();
////      fireDocHasChanged();
//    }

    public void fireDocHasChanged()  {
        for (BeautiDocListener listener : listeners) {
            try {
                listener.docHasChanged();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public void initialize(ActionOnExit endState, String xml, String template, String fileName) throws XMLParserException, SAXException, IOException, ParserConfigurationException {
        // beautiConfig.clear();
        switch (endState) {
            case UNKNOWN:
            case SHOW_DETAILS_USE_TEMPLATE: {
                mergeSequences(template);
                // scrubAll(true, );
                connectModel();
                break;
            }
            case SHOW_DETAILS_USE_XML_SPEC: {
                if (template == null) {
                    template = processTemplate(STANDARD_TEMPLATE);
                }
                loadTemplate(template);
                extractSequences(xml);
                connectModel();
                break;
            }
            case WRITE_XML: {
                mergeSequences(template);
                connectModel();
                save(fileName);
                break;
            }
            case MERGE_AND_WRITE_XML: {
                // merge alignment with XML
//	        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
//	        Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
//	        doc.normalize();
//	        NodeList nodes = doc.getElementsByTagName("data");
//
//			XMLProducer producer = new XMLProducer();
//			producer.toRawXML(alignments.get(0));
//
//			Pplugin beastObject =  parser.parseFragment(xml, false);
//			int i = xml.indexOf("<data");
//			for (BEASTObject beastObject : pluginmap.values()) {
//				if (beastObject instanceof Alignment) {
//
//				}
//			}
//			save(fileName);
                throw new IllegalArgumentException("-exitaction merge is not implemented");
            }
            // // load standard template
            // String templateXML =
            // BeautiInitDlg.processTemplate(STANDARD_TEMPLATE);
            // loadTemplate(templateXML);
            // connectModel();
        }
    }

    /**
     * public to allow access for unit test
     * @throws IOException *
     */
    public String processTemplate(String fileName) throws IOException {
        final String MERGE_ELEMENT = "mergepoint";
        // gather the set of potential directories with templates
        Set<String> dirs = getTemplateDirs();
        String fileSep = System.getProperty("file.separator");
        if (fileSep.equals("\\")) {
            fileSep = "\\\\";
        }

        // read main template, try all template directories if necessary
        File mainTemplate = new File(fileName);
        for (String dirName : dirs) {
            if (!mainTemplate.exists()) {
                mainTemplate = new File(dirName + fileSep + fileName);
            }
            if (!mainTemplate.exists()) {
                mainTemplate = new File(dirName + fileSep + "beast.fx" + fileSep + fileName);
            }
        }
        String templateXML;
        if (mainTemplate.exists()) {
            Log.warning.println("Loading template " + mainTemplate.getAbsolutePath());
            templateXML = load(mainTemplate.getAbsolutePath());
        } else {
            // try loading from module resources (JAR)
            String baseName = new File(fileName).getName();
            String resourcePath = BeautiConfig.TEMPLATE_DIR + "/" + baseName;
            templateXML = loadResourceFromModules(resourcePath);
            if (templateXML == null) {
                throw new IOException("Cannot find template: " + fileName);
            }
            Log.warning.println("Loading template from module resource: " + resourcePath);
        }

        // find merge points
        int i = 0;
        HashMap<String, String> mergePoints = new HashMap<>();
        while (i >= 0) {
            i = templateXML.indexOf("<" + MERGE_ELEMENT, i + 1);
            if (i > 0) {
                int j = templateXML.indexOf('>', i);
                String str = templateXML.substring(i, j);
                str = str.replaceAll(".*id=", "");
                char c = str.charAt(0);
                str = str.replaceAll(c + "[^" + c + "]*$", "");
                str = str.substring(1);
                mergePoints.put(str, "");
            }
        }
        
        // find namespace of main template
        List<String> namespaces = new ArrayList<>();
        for (String s :"beastfx.app.beauti:beastfx.app.inputeditor:beast.pkgmgmt:beast.base.core:beast.base.inference:beast.base.evolution.branchratemodel:beast.base.evolution.speciation:beast.base.evolution.tree.coalescent:beast.base.util:beast.base.math:beast.evolution.nuc:beast.base.evolution.operator:beast.base.inference.operator:beast.base.evolution.sitemodel:beast.base.evolution.substitutionmodel:beast.base.evolution.likelihood:beast.evolution:beast.base.inference.distribution".split(":")) {
        	namespaces.add(s);
        }
        processNamespace(templateXML, namespaces);
        int mainNamespaceCount = namespaces.size();

        // find XML to merge
        // ensure processed templates are unique in name.
        // This prevents loading templates twice, once from the development area
        // and once from .beast2-package area
        Set<String> loadedTemplates = new HashSet<>();
        loadedTemplates.add(new File(fileName).getName());

        // Scan every available template (filesystem dirs and package JARs) for
        // sub-templates to merge. getTemplateSources() already dedups by file
        // name; loadedTemplates additionally skips the main template itself.
        for (TemplateSource src : getTemplateSources()) {
            if (loadedTemplates.contains(src.fileName)) {
                Log.warning.println("Skipping " + src.describe() + " since "
                        + src.fileName + " is already processed");
                continue;
            }
            loadedTemplates.add(src.fileName);
            try {
                String xml2 = src.readXML();
                Log.warning.println("Processing " + src.describe());
                FXUtils.logToSplashScreen("Processing " + src.fileName);
                processSubTemplate(src.fileName, xml2, mergePoints, loadedTemplates, namespaces);
            } catch (IOException e) {
                Log.warning.println("Failed to read template " + src.describe());
            }
        }

        // merge XML
        i = 0;
        while (i >= 0) {
            i = templateXML.indexOf("<" + MERGE_ELEMENT, i + 1);
            if (i > 0) {
                int j = templateXML.indexOf('>', i);
                String str = templateXML.substring(i, j);
                str = str.replaceAll(".*id=", "");
                char c = str.charAt(0);
                str = str.replaceAll(c + "[^" + c + "]*$", "");
                str = str.substring(1);
                String xml = mergePoints.get(str);
                templateXML = templateXML.substring(0, i) + xml + templateXML.substring(j + 1);
            }
        }
        templateName = nameFromFile(fileName);

        mergeNamespace(templateXML, mainNamespaceCount, namespaces);

        
        if (Boolean.valueOf(System.getProperty("beast.debug"))) {
            Writer out = new OutputStreamWriter(new FileOutputStream("/tmp/beast.xml"));
            try {
                out.write(templateXML);
            } finally {
                out.close();
            }
        }

        // flatten namespaces to string (for use in BeuatiSubTemplate.createSubNet())
        namespace = "";
        for (String s : namespaces) {
        	namespace += s + ":";
        }
    	namespace = namespace.substring(0, namespace.length()-1);
        
        return templateXML;
    }

    /** insert namespaces into main template
     * if there are any namespaces picked up from subtemplates 
     * (and thus mainNamespaceCount < namespaces.size()) **/
    private void mergeNamespace(String templateXML, int mainNamespaceCount, List<String> namespaces) {
        if (mainNamespaceCount < namespaces.size()) {
        	// only change if number of name spaces has changed when merging sub-templates
        	StringBuilder b = new StringBuilder();
        	for (String n : namespaces) {
        		b.append(n).append(':');
        	}
        	b.deleteCharAt(b.length()-1);
        	String namespace = b.toString();
        	
            int i = templateXML.indexOf("namespace=");
            if (i > 0) {
            	char c = templateXML.charAt(i + 10);
            	int j = templateXML.indexOf(c, i+11);
            	templateXML = templateXML.substring(0, i + 11) +
            			namespace +
            			templateXML.substring(j);
            }
        }
	}

	/** grab namespace from templateXML by string processing **/
    private void processNamespace(String templateXML, List<String> namespaces) {
        int i = templateXML.indexOf("namespace=");
        if (i > 0) {
        	char c = templateXML.charAt(i + 10);
        	int j = templateXML.indexOf(c, i+11);
        	String namespace = templateXML.substring(i+11, j);
        	for (String n : namespace.split(":")) {
        		if (!namespaces.contains(n)) {
        			namespaces.add(n);
        		}
        	}
        }		
	}

	public void processBeautiConfig(Document doc) throws XMLParserException, TransformerException  {
        // find configuration elements, process and remove
        NodeList nodes = doc.getElementsByTagName("beauticonfig");
        Node topNode = doc.getElementsByTagName("*").item(0);
        String nameSpaceStr = XMLParser.getAttribute(topNode, "namespace");
        for (int configElementIndex = 0; configElementIndex < nodes.getLength(); configElementIndex++) {
            Node configElement = nodes.item(configElementIndex);
            String xml = nodeToString(configElement);
            XMLParser parser = new XMLParser();
            parser.setNameSpace(nameSpaceStr);
            parser.parseBareFragment(xml, true);
            configElement.getParentNode().removeChild(configElement);
        }
    }

    public String nodeToString(Node node) throws TransformerException {
        TransformerFactory transFactory = TransformerFactory.newInstance();
        Transformer transformer = transFactory.newTransformer();
        StringWriter buffer = new StringWriter();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        transformer.transform(new DOMSource(node), new StreamResult(buffer));
        return buffer.toString();
    }

    static public String load(String fileName) throws IOException {
        return load(new File(fileName));
    }

    static public String load(File file) throws IOException {
        BufferedReader fin = new BufferedReader(new FileReader(file));
        StringBuffer buf = new StringBuffer();
        String str = null;
        while (fin.ready()) {
            str = fin.readLine();
            buf.append(str);
            buf.append('\n');
        }
        fin.close();
        return buf.toString();
    }

    /** Descriptor for a switchable BEAUti template, i.e. an fxtemplates entry
     *  carrying a {@code templateinfo} attribute. Returned by
     *  {@link #getAvailableTemplates()} and consumed by the BEAUti menu. */
    public static class TemplateInfo {
        /** Display name, e.g. "Standard". */
        public final String name;
        /** Value to pass to {@link #loadNewTemplate(String)} to load this template. */
        public final String loadName;
        /** The templateinfo text, used as the menu tooltip. */
        public final String info;

        public TemplateInfo(String name, String loadName, String info) {
            this.name = name;
            this.loadName = loadName;
            this.info = info;
        }
    }

    /** A template file/resource discovered on disk or inside a package JAR. */
    private abstract static class TemplateSource {
        /** Base file name, e.g. "Standard.xml". */
        final String fileName;

        TemplateSource(String fileName) {
            this.fileName = fileName;
        }

        /** The full XML content of the template. */
        abstract String readXML() throws IOException;

        /** Value to pass to {@link #loadNewTemplate(String)} to load this template. */
        abstract String loadName();

        /** Human-readable origin, for logging. */
        abstract String describe();
    }

    private static class FileTemplateSource extends TemplateSource {
        final File file;

        FileTemplateSource(File file) {
            super(file.getName());
            this.file = file;
        }

        @Override String readXML() throws IOException { return load(file.getAbsolutePath()); }
        @Override String loadName() { return file.getAbsolutePath(); }
        @Override String describe() { return file.getAbsolutePath(); }
    }

    private static class ModuleTemplateSource extends TemplateSource {
        final BEASTClassLoader.ModuleResource resource;

        ModuleTemplateSource(String fileName, BEASTClassLoader.ModuleResource resource) {
            super(fileName);
            this.resource = resource;
        }

        @Override String readXML() throws IOException {
            try (InputStream is = resource.open()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        @Override String loadName() { return fileName; }
        @Override String describe() { return "module resource " + resource.path + " in " + resource.moduleName; }
    }

    /** A template found by scanning the class path (see {@link #classpathTemplateSources}).
     *  Used when BEAUti runs with its dependencies on the class path rather than the
     *  module path -- e.g. embedded in another tool or under a test runner -- where the
     *  module-layer scan in {@link BEASTClassLoader#listResources} finds nothing. The
     *  content is still read from the jar (or classes dir) via the resource URL. */
    private static class UrlTemplateSource extends TemplateSource {
        final URL url;

        UrlTemplateSource(String fileName, URL url) {
            super(fileName);
            this.url = url;
        }

        @Override String readXML() throws IOException {
            try (InputStream is = url.openStream()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        @Override String loadName() { return fileName; }
        @Override String describe() { return "class-path resource " + url; }
    }

    /** Enumerate {@code fxtemplates/*.xml} on the class path by scanning the entries of
     *  {@code java.class.path} (jars and directories). This is the class-path counterpart
     *  to {@link BEASTClassLoader#listResources}, which only sees resources inside
     *  resolved module layers: when BEAUti is launched on the module path (the installed
     *  launcher, {@code -m beast.fx/...}) that scan already finds every template and this
     *  method's results are dropped as duplicates by name; it only contributes when the
     *  dependencies are on the class path instead.
     *
     *  <p>Templates are namespaced by module, e.g. {@code beast.fx/fxtemplates/Standard.xml}
     *  or {@code bmodeltest/fxtemplates/bModelTest.xml}, so we match any path ending in
     *  {@code fxtemplates/<name>.xml}. Reading a fragment of the class path this way does
     *  not follow a manifest-only {@code Class-Path} (as some launchers use for very long
     *  class paths); in that case the module-layer scan is expected to have covered it. */
    private static List<TemplateSource> classpathTemplateSources() {
        List<TemplateSource> sources = new ArrayList<>();
        String classpath = System.getProperty("java.class.path");
        if (classpath == null || classpath.isEmpty()) {
            return sources;
        }
        String needle = "/" + BeautiConfig.TEMPLATE_DIR + "/"; // "/fxtemplates/"
        for (String entry : classpath.split(System.getProperty("path.separator"))) {
            File f = new File(entry);
            if (!f.exists()) {
                continue;
            }
            try {
                if (f.isDirectory()) {
                    collectTemplateFilesInDir(new File(f, BeautiConfig.TEMPLATE_DIR), sources);
                    // module-namespaced layout: <dir>/<module>/fxtemplates/*.xml
                    File[] subdirs = f.listFiles(File::isDirectory);
                    if (subdirs != null) {
                        for (File sub : subdirs) {
                            collectTemplateFilesInDir(new File(sub, BeautiConfig.TEMPLATE_DIR), sources);
                        }
                    }
                } else if (entry.toLowerCase().endsWith(".jar")) {
                    try (ZipFile zip = new ZipFile(f)) {
                        Enumeration<? extends ZipEntry> en = zip.entries();
                        while (en.hasMoreElements()) {
                            String name = en.nextElement().getName();
                            if (name.toLowerCase().endsWith(".xml")
                                    && (name.contains(needle) || name.startsWith(BeautiConfig.TEMPLATE_DIR + "/"))) {
                                String base = name.substring(name.lastIndexOf('/') + 1);
                                URL url = new URL("jar:" + f.toURI().toURL() + "!/" + name);
                                sources.add(new UrlTemplateSource(base, url));
                            }
                        }
                    }
                }
            } catch (IOException e) {
                // skip unreadable class-path entry
            }
        }
        return sources;
    }

    /** Add every {@code *.xml} directly inside {@code dir} as a template source. */
    private static void collectTemplateFilesInDir(File dir, List<TemplateSource> sources) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isFile() && f.getName().toLowerCase().endsWith(".xml")) {
                sources.add(new UrlTemplateSource(f.getName(), f.toURI().toURL()));
            }
        }
    }

    /** Candidate directories that may hold an {@code fxtemplates/} folder: the
     *  classpath-derived directories (covering IDE/dev and jpackage layouts) plus
     *  the installed BEAST package directories. Insertion order is preserved so
     *  classpath entries take precedence over installed packages. */
    private static Set<String> getTemplateDirs() {
        Set<String> dirs = new LinkedHashSet<>();
        String pathSep = System.getProperty("path.separator");
        String classpath = "";
        try {
            classpath = BeastLauncher.getPath(false, null);
            classpath = classpath.substring(1, classpath.length() - 1);
        } catch (NoSuchMethodException | SecurityException | ClassNotFoundException | IllegalAccessException
                | IllegalArgumentException | InvocationTargetException | IOException e1) {
            e1.printStackTrace();
        }
        // The package classpath above only covers installed packages; the app's
        // own JARs (containing fxtemplates) are on java.class.path when launched
        // via jpackage or bin/ scripts.
        String javaClassPath = System.getProperty("java.class.path");
        if (javaClassPath != null && !javaClassPath.isEmpty()) {
            classpath = classpath.isEmpty() ? javaClassPath : classpath + pathSep + javaClassPath;
        }
        String fileSep = System.getProperty("file.separator");
        if (fileSep.equals("\\")) {
            fileSep = "\\\\";
        }
        dirs.add(".");
        for (String path : classpath.split(pathSep)) {
            path = path.replaceAll(fileSep, "/");
            if (path.endsWith(".jar")) {
                path = path.substring(0, path.lastIndexOf("/"));
            }
            if (path.indexOf("/") >= 0) {
                path = path.substring(0, path.lastIndexOf("/"));
            }
            dirs.add(path);
        }
        // only the packages that are loaded: the templates of one that is installed but not
        // loaded refer to classes that do not exist, and stop BEAUti from starting (#343)
        dirs.addAll(PackageManager.getLoadedPackageDirectories());
        return dirs;
    }

    /** Enumerate every {@code fxtemplates/*.xml} available on the filesystem and
     *  inside package JARs. Filesystem entries take precedence; a JAR entry whose
     *  file name is already present on disk is skipped, so a template is never
     *  loaded twice (e.g. once from the dev area and once from a package). */
    private static List<TemplateSource> getTemplateSources() {
        LinkedHashMap<String, TemplateSource> byName = new LinkedHashMap<>();
        // 1. filesystem: <dir>/fxtemplates (deployed packages) and
        //    <dir>/beast.fx/fxtemplates (module-namespaced, IDE development)
        for (String dirName : getTemplateDirs()) {
            for (String sub : new String[] {BeautiConfig.TEMPLATE_DIR, "beast.fx/" + BeautiConfig.TEMPLATE_DIR}) {
                File[] files = new File(dirName + "/" + sub).listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.getName().toLowerCase().endsWith(".xml") && !byName.containsKey(f.getName())) {
                            byName.put(f.getName(), new FileTemplateSource(f));
                        }
                    }
                }
            }
        }
        // 2. package JARs: any module resource at .../fxtemplates/*.xml
        String fxDir = BeautiConfig.TEMPLATE_DIR + "/";
        for (BEASTClassLoader.ModuleResource res : BEASTClassLoader.listResources(fxDir)) {
            if (!res.path.toLowerCase().endsWith(".xml")) {
                continue;
            }
            String base = res.path.substring(res.path.lastIndexOf(fxDir) + fxDir.length());
            if (!byName.containsKey(base)) {
                byName.put(base, new ModuleTemplateSource(base, res));
            }
        }
        // 3. class path: covers launches where dependencies are on the class path rather
        //    than in a module layer, which (1) and (2) miss. Added last so filesystem and
        //    module entries keep precedence when the same template is visible both ways.
        for (TemplateSource src : classpathTemplateSources()) {
            if (!byName.containsKey(src.fileName)) {
                byName.put(src.fileName, src);
            }
        }
        return new ArrayList<>(byName.values());
    }

    /** The switchable templates available to BEAUti: every fxtemplates entry, on
     *  disk or inside a package JAR, that carries a {@code templateinfo} attribute.
     *  This is the single source of truth shared by the loader and the menu. */
    public static List<TemplateInfo> getAvailableTemplates() {
        List<TemplateInfo> templates = new ArrayList<>();
        for (TemplateSource src : getTemplateSources()) {
            try {
                String xml = src.readXML();
                if (xml.contains("templateinfo=")) {
                    String name = src.fileName.substring(0, src.fileName.length() - 4);
                    templates.add(new TemplateInfo(name, src.loadName(), templateInfoFromXML(xml, name)));
                }
            } catch (IOException e) {
                Log.warning.println("Failed to read template " + src.describe());
            }
        }
        return templates;
    }

    /** Read the {@code templateinfo} attribute from a template's root element,
     *  falling back to a generated description if absent or unparseable. */
    private static String templateInfoFromXML(String xml, String name) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            doc.normalize();
            String info = doc.getDocumentElement().getAttribute("templateinfo");
            if (info != null && info.length() > 0) {
                return info;
            }
        } catch (Exception e) {
            // ignore, fall through to default
        }
        return "switch to " + name + " template";
    }

    /** All module layers: boot + external packages. */
    private static List<ModuleLayer> getAllModuleLayers() {
        List<ModuleLayer> layers = new ArrayList<>();
        layers.add(ModuleLayer.boot());
        layers.addAll(BEASTClassLoader.getPluginLayers());
        return layers;
    }

    /** Load a resource from the first module that contains it.
     *  For each module, tries the module-namespaced path first (e.g. beast.fx/fxtemplates/Standard.xml),
     *  then falls back to the legacy path (e.g. fxtemplates/Standard.xml). */
    private static String loadResourceFromModules(String resourcePath) {
        for (ModuleLayer layer : getAllModuleLayers()) {
            for (ResolvedModule rm : layer.configuration().modules()) {
                try (ModuleReader reader = rm.reference().open()) {
                    // Try module-namespaced path first
                    String namespacedPath = rm.name() + "/" + resourcePath;
                    Optional<InputStream> ois = reader.open(namespacedPath);
                    if (ois.isEmpty()) {
                        // Fall back to legacy path
                        ois = reader.open(resourcePath);
                    }
                    if (ois.isPresent()) {
                        try (InputStream is = ois.get()) {
                            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                        }
                    }
                } catch (IOException e) {
                    // skip unreadable modules
                }
            }
        }
        // Class-path fallback: when BEAUti's dependencies are on the class path rather
        // than in a module layer, the scan above finds nothing. The template still lives
        // in the jar and is reachable by its namespaced resource name (e.g.
        // beast.fx/fxtemplates/Standard.xml), with the un-namespaced name as a fallback.
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = BeautiDoc.class.getClassLoader();
        }
        for (String candidate : new String[] {"beast.fx/" + resourcePath, resourcePath}) {
            try (InputStream is = cl.getResourceAsStream(candidate)) {
                if (is != null) {
                    return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                // try next candidate
            }
        }
        return null;
    }

    /**
     * Process a sub-template: parse its XML, handle BeautiConfig elements,
     * and merge {@code <mergewith>} content into the merge points.
     */
    private void processSubTemplate(String name, String xml2,
            HashMap<String, String> mergePoints, Set<String> loadedTemplates,
            List<String> namespaces) {
        if (!xml2.contains("<mergepoint ")) {
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                Document doc = factory.newDocumentBuilder()
                        .parse(new InputSource(new StringReader(xml2)));
                doc.normalize();

                processBeautiConfig(doc);

                // find mergewith elements
                NodeList nodes = doc.getElementsByTagName("mergewith");
                for (int mergeElementIndex = 0; mergeElementIndex < nodes.getLength(); mergeElementIndex++) {
                    Node mergeElement = nodes.item(mergeElementIndex);
                    String mergePoint = mergeElement.getAttributes().getNamedItem("point")
                            .getNodeValue();
                    if (!mergePoints.containsKey(mergePoint)) {
                        Log.warning.println("Cannot find merge point named " + mergePoint
                                + " from " + name
                                + " in template. MergeWith ignored.");
                    } else {
                        String xml = "";
                        NodeList children = mergeElement.getChildNodes();
                        for (int childIndex = 0; childIndex < children.getLength(); childIndex++) {
                            xml += nodeToString(children.item(childIndex));
                        }
                        String str = mergePoints.get(mergePoint);
                        str += xml;
                        mergePoints.put(mergePoint, str);

                        // find namespace of sub template
                        processNamespace(xml2, namespaces);
                    }
                }
            } catch (Exception e) {
                if (e.getMessage() != null) {
                    if (!e.getMessage().contains("beastfx.app.beauti.InputConstraint")) {
                    }
                    Log.warning.println(e.getMessage());
                } else {
                    e.printStackTrace();
                }
            }
        }
    }

    public Alignment getPartition(BEASTInterface beastObject) {
        String partition = beastObject.getID();
        partition = parsePartition(partition);
        for (Alignment data : alignments) {
            if (data.getID().equals(partition)) {
                return data;
            }
        }
        return null;
    }

    /**
     * see whether we have a valid model that can be saved at this point in time
     */
    public enum DOC_STATUS {
        NO_DOCUMENT, SAVED, DIRTY
    }

    public DOC_STATUS validateModel() {
        if (mcmc == null || (mcmc.get().hasPartitions() && partitionNames.size() == 0)) {
            return DOC_STATUS.NO_DOCUMENT;
        }
        try {
            // check if file is already saved and not changed wrt file on disk
            if (fileName != null && fileName.length() > 0) {
                String fileXML = load(fileName);
                String xml = toXML();
                if (fileXML.equals(xml)) {
                    return DOC_STATUS.SAVED;
                }
            }
        } catch (Exception e) {
            // ignore
        }
        return DOC_STATUS.DIRTY;
    } // validateModel

    /**
     * save specification in file
     * @throws IOException *
     */
    public void save(String fileName) throws IOException  {
        save(new File(fileName));
    } // save

    /**
     * save specification in file
     * @throws IOException *
     */
    public void save(File file) throws IOException  {
        determinePartitions();
        scrubAll(false, false);

        // String xml = new XMLProducer().toXML(mcmc.get(), );
        String spec = null;
        if (file.getPath().toLowerCase().endsWith(".json")) {
            spec = toJSON();
        } else {
            spec = toXML();
        }
        FileWriter outfile = new FileWriter(file);
        outfile.write(spec);
        outfile.close();
    } // save

    private String toJSON() {
        Set<BEASTInterface> beastObjects = new HashSet<>();
        String json = new JSONProducer().toJSON(mcmc.get(), beastObjects);

        json = json.replaceFirst("\\{", "{ beautitemplate:\"" + templateName + "\", beautistatus:\"" + getBeautiStatus() + "\", ");
        return json + "\n";
    }

    public String toXML() {
        Set<BEASTInterface> beastObjects = new HashSet<>();
//		for (BEASTObject beastObject : pluginmap.values()) {
//			String name = beastObject.getClass().getName();
//			if (!name.startsWith("beastfx.app.beauti")) {
//				beastObjects.add(beastObject);
//			}
//		}
        String xml = new XMLProducer().toXML(mcmc.get(), beastObjects);
        
        xml = xml.replaceFirst("<beast ", "<beast beautitemplate='" + templateName + "' beautistatus='" + getBeautiStatus() + "' ");
        return xml + "\n";
    }

    /** get status of mode-flags in BEAUti, so these can be restored when reloading an XML file **/
    public String getBeautiStatus() {
        String beautiStatus = "";
        if (!autoSetClockRate) {
            beautiStatus = "noAutoSetClockRate";
        }
        if (allowLinking) {
            beautiStatus += (beautiStatus.length() > 0 ? "|" : "") + "allowLinking";
        }
        if (!autoUpdateFixMeanSubstRate) {
            beautiStatus += (beautiStatus.length() > 0 ? "|" : "") + "noAutoUpdateFixMeanSubstRate";
        }
        return beautiStatus;
    }

    /**
     * Thrown when a file was written by BEAST 2.7 or earlier. BEAUti 2.8 builds analyses from
     * BEAST 3 (spec) classes and can't open BEAST 2 analyses, so it refuses them with a message
     * the user can act on rather than the parser's type errors.
     */
    public static class Beast2XMLException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public Beast2XMLException(String message) {
            super(message);
        }
    }

    /**
     * @param version the version attribute of a beast element, e.g. "2.7"
     * @return true if it names a version before 2.8. Returns false if it is missing or
     *         can't be read, so such files are loaded as before.
     */
    public static boolean isBeforeVersion2_8(String version) {
        if (version == null) {
            return false;
        }
        String[] parts = version.trim().split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return major < 2 || (major == 2 && minor < 8);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public void extractSequences(String xml) throws XMLParserException, SAXException, IOException, ParserConfigurationException  {

        // parse the XML fragment into a DOM document
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        doc.normalize();
        // find top level beast element
        NodeList nodes = doc.getElementsByTagName("*");
        Node topNode = nodes.item(0);
        String version = XMLParser.getAttribute(topNode, "version");
        if (isBeforeVersion2_8(version)) {
            // the running version comes from BEASTVersion2 (#357); 2.8 and 2.7 are the fixed
            // cutoff of isBeforeVersion2_8()
            String running = BEASTVersion2.INSTANCE.getMajorVersion();
            throw new Beast2XMLException("This file was made with BEAST " + version
                    + ". BEAUti " + running + " can only open analyses made with BEAST 2.8 or later.\n\n"
                    + "To use this analysis, either run the file with BEAST " + running + ", which can run "
                    + "most XML files made by BEAUti 2.7, or open it in BEAUti 2.7. "
                    + "To edit it in BEAUti " + running + ", build the analysis again there.");
        }
        String beautiTemplate = XMLParser.getAttribute(topNode, "beautitemplate");
        if (beautiTemplate == null) {
            String warning = "This file does not appear to be generated by BEAUti. If you load it, unexpected behaviour may follow";
            if (javafx.application.Platform.isFxApplicationThread()) {
                ButtonType choice = Alert.showConfirmDialog(null /*getFrame()*/, 
                		warning,
                		"Warning",
                		Alert.OK_CANCEL_OPTION);
                if (choice != Alert.OK_OPTION) {
                    return;
                }
            } else {
                // at start up (-xml on the command line) this runs on the splash screen's thread,
                // where a dialog cannot be shown: the file was asked for by name, so warn and load it
                Log.warning.println("Warning: " + warning);
            }
            // load standard template
            if (beautiConfig == null) {
                String templateXML = processTemplate(STANDARD_TEMPLATE);
                loadTemplate(templateXML);
            }
        } else {
            String templateXML = processTemplate(beautiTemplate + ".xml");
            loadTemplate(templateXML);
        }

        String beautiStatus = XMLParser.getAttribute(topNode, "beautistatus");
        if (beautiStatus == null) {
            beautiStatus = "";
        }
        autoSetClockRate = !beautiStatus.contains("noAutoSetClockRate");
        allowLinking = beautiStatus.contains("allowLinking");
        autoUpdateFixMeanSubstRate = !beautiStatus.contains("noAutoUpdateFixMeanSubstRate");
        // At start up (-xml on the command line) the window does not exist yet; its menu
        // items are set from these fields when it is created (#271)
        if (beauti != null) {
            beauti.autoSetClockRate(autoSetClockRate);
            beauti.allowLinking(allowLinking);
            beauti.autoUpdateFixMeanSubstRate(autoUpdateFixMeanSubstRate);
        }

        // parse file
        XMLParser parser = new XMLParser();
        BEASTInterface MCMC = parser.parseFragment(xml, true);
        mcmc.setValue(MCMC, this);
        BEASTObjectPanel.addPluginToMap(MCMC, this);

        // reconstruct all objects from templates
        try {
            CompoundDistribution posterior = (CompoundDistribution) ((beast.base.inference.MCMC) mcmc.get()).posteriorInput.get();
            for (Distribution distr : posterior.pDistributions.get()) {
                if (distr.getID().equals("likelihood")) {
                    for (Distribution likelihood : ((CompoundDistribution) distr).pDistributions.get()) {
                        if (likelihood instanceof GenericTreeLikelihood) {
                            GenericTreeLikelihood treeLikelihood = (GenericTreeLikelihood) likelihood;
                            PartitionContext context = PartitionContextUtil.newPartitionContext(treeLikelihood);
                            try {
                                beautiConfig.partitionTemplate.get().createSubNet(context, false);
                            } catch (Exception e) {
                                //e.printStackTrace();
                            }
                            for (BeautiSubTemplate subTemplate : beautiConfig.subTemplates) {
                                try {
                                    subTemplate.createSubNet(context, false);
                                } catch (Exception e) {
                                    //e.printStackTrace();
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            //e.printStackTrace();
        }

//		MCMC = parser.parseFragment(xml, true);
//		mcmc.setValue(MCMC, this);
//		PluginPanel.addPluginToMap(MCMC, this);

//		if (xml.indexOf(XMLProducer.DO_NOT_EDIT_WARNING) > 0) {
//			int start = xml.indexOf(XMLProducer.DO_NOT_EDIT_WARNING);
//			int end = xml.lastIndexOf("-->");
//			xml = xml.substring(start, end);
//			xml = xml.replaceAll(XMLProducer.DO_NOT_EDIT_WARNING, "");
//			xml = "<beast namespace='" + XMLProducer.DEFAULT_NAMESPACE + "'>" + xml + "</beast>";
//			List<BEASTObject> beastObjects = parser.parseBareFragments(xml, true);
//			for (BEASTObject beastObject : beastObjects) {
//				PluginPanel.addPluginToMap(beastObject, this);
//			}
//		}

        // extract alignments
        determinePartitions();
    }

    /**
     * Merge sequence data with xml specification.
     * @throws ParserConfigurationException
     * @throws IOException
     * @throws SAXException
     * @throws XMLParserException
     */
    public void mergeSequences(String xml) throws XMLParserException, SAXException, IOException, ParserConfigurationException {
        if (xml == null) {
            // processTemplate searches filesystem dirs and then module resources (JARs)
            xml = processTemplate(STANDARD_TEMPLATE);
        }
        loadTemplate(xml);
        // create XML for alignments
        if (beautiConfig != null) {
            for (Alignment alignment : alignments) {
                beautiConfig.partitionTemplate.get().createSubNet(alignment, this, true);
            }
        } else {
            // replace alignment
            for (BEASTInterface beastObject : pluginmap.values()) {
                if (beastObject instanceof Alignment) {
                    // use toArray to prevent ConcurrentModificationException
                    for (Object output : beastObject.getOutputs().toArray()) {
                        replaceInputs((BEASTInterface) output, beastObject, alignments.get(0));
                    }
                }
            }
            return;
        }
        determinePartitions();

    } // mergeSequences

    private void replaceInputs(BEASTInterface beastObject, BEASTInterface original, BEASTInterface replacement) {
        try {
            for (Input<?> input : beastObject.listInputs()) {
                if (input.get() != null) {
                    if (input.get() instanceof List) {
                        @SuppressWarnings("unchecked")
                        List<BEASTInterface> list = (List<BEASTInterface>) input.get();
                        if (list.contains(original)) {
                            list.remove(original);
                            list.add(replacement);
                        }
                    } else {
                        if (input.get().equals(original)) {
                            input.setValue(replacement, beastObject);
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void loadTemplate(String xml) throws XMLParserException, SAXException, IOException, ParserConfigurationException  {
//    	
//        FileWriter outfile = new FileWriter("/tmp/beauti.xml");
//        outfile.write(xml);
//        outfile.close();
        
        // load the template and its beauti configuration parts
        XMLParser parser = new XMLParser();
        BEASTObjectPanel.init();
        List<BEASTInterface> beastObjects = parser.parseTemplate(xml, new HashMap<>(), true);
        for (BEASTInterface beastObject : beastObjects) {
            if (beastObject instanceof beast.base.inference.Runnable) {
                mcmc.setValue(beastObject, this);
            } else if (beastObject instanceof BeautiConfig) {
                beautiConfig = (BeautiConfig) beastObject;
                beautiConfig.setDoc(this);
            } else {
                Log.warning.println("template item " + beastObject.getID() + " is ignored");
            }
            BEASTObjectPanel.addPluginToMap(beastObject, this);
        }
    }

    /**
     * assigns trait to first available tree *
     */
    public void addTraitSet(TraitSet trait) {
        if (trait != null) {
            CompoundDistribution likelihood = (CompoundDistribution) pluginmap.get("likelihood");
            for (Distribution d : likelihood.pDistributions.get()) {
                if (d instanceof GenericTreeLikelihood) {
                    try {
                        // TODO: this might not be a valid type conversion from TreeInterface to Tree
                        Tree tree = (Tree) ((GenericTreeLikelihood) d).treeInput.get();
                        tree.m_traitList.setValue(trait, tree);
                        List<TraitSet> list = new ArrayList<>();
                        list.add(trait);
                        tree.processTraits(list);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    scrubAll(true, false);
                    return;
                }
            }
        }
    }

    /**
     * Connect all inputs to the relevant ancestors of m_runnable.
     *
     * @ *
     */
    public void connectModel()  {
        scrubAll(true, true);
    }

    private void collectClockModels() {
        // collect branch rate models from model
        CompoundDistribution likelihood = (CompoundDistribution) pluginmap.get("likelihood");
        while (clockModels.size() < partitionNames.size()) {
            try {
                GenericTreeLikelihood treelikelihood = new GenericTreeLikelihood();
                treelikelihood.branchRateModelInput.setValue(new StrictClockModel(), treelikelihood);
                List<BeautiSubTemplate> availableBEASTObjects = inputEditorFactory.getAvailableTemplates(
                        treelikelihood.branchRateModelInput, treelikelihood, null, this);
                BEASTInterface beastObject = availableBEASTObjects.get(0).createSubNet(partitionNames.get(clockModels.size()), true);
                clockModels.add((Base) beastObject);
            } catch (Exception e) {
                // TODO Auto-generated catch block
                e.printStackTrace();
            }
        }
        int k = 0;
        for (Distribution d : likelihood.pDistributions.get()) {
            BranchRateModel clockModel = ((GenericTreeLikelihood) d).branchRateModelInput.get();
            // sanity check
            Tree tree = null;
            try {
                for (Input<?> input : ((BEASTInterface) clockModel).listInputs()) {
                    if (input.getName().equals("tree")) {
                        tree = (Tree) input.get();
                    }

                }
                if (tree != null && tree != ((GenericTreeLikelihood) d).treeInput.get()) {
                    clockModel = clockModels.get(k);
                    Log.warning.println("WARNING: unlinking clock model for " + d.getID());
                    // TODO #557: this should move to the event of clock model drop box
//                    Alert.showMessageDialog(beauti.getSelectedComponent(),
//                            "Cannot link all clock model(s) except strict clock with different trees !");
                    ((GenericTreeLikelihood) d).branchRateModelInput.setValue(clockModel, d);
                }
            } catch (Exception e) {
                // ignore
            }

            if (clockModel != null) {
                String id = ((BEASTInterface) clockModel).getID();
                id = parsePartition(id);
                String partition = alignments.get(k).getID();
                if (id.equals(partition)) {
                    clockModels.set(k, clockModel);
                }
                k++;
            }
        }
    }

    // private void collectTreePriors() {
    // // collect tree priors from model
    // CompoundDistribution prior = (CompoundDistribution)
    // pluginmap.get("prior");
    // while (treePriors.size() < partitionNames.size()) {
    // try {
    // CompoundDistribution distr = new CompoundDistribution();
    // distr.pDistributions.setValue(new YuleModel(), distr);
    // List<BeautiSubTemplate> availableBEASTObjects =
    // inputEditorFactory.getAvailableTemplates(distr.pDistributions, distr,
    // null, this);
    // for (int i = availableBEASTObjects.size() - 1; i >= 0; i--) {
    // if
    // (!TreeDistribution.class.isAssignableFrom(availableBEASTObjects.get(i)._class))
    // {
    // availableBEASTObjects.remove(i);
    // }
    // }
    // if (availableBEASTObjects.size() > 0) {
    // BEASTObject beastObject =
    // availableBEASTObjects.get(0).createSubNet(partitionNames.get(treePriors.size()));
    // treePriors.add((TreeDistribution) beastObject);
    // } else {
    // treePriors.add(null);
    // }
    // } catch (Exception e) {
    // // TODO Auto-generated catch block
    // e.printStackTrace();
    // }
    // }
    //
    // // find tree priors that are in the posterior somewhere
    // // by inspecting outputs of *[id=likelihood]/TreeLikelihood/Tree
    // // and match tree prior to partition of tree
    // CompoundDistribution likelihood = (CompoundDistribution)
    // pluginmap.get("likelihood");
    // for (Distribution distr : likelihood.pDistributions.get()) {
    // if (distr instanceof TreeLikelihood) {
    // TreeLikelihood tl = (TreeLikelihood) distr;
    // Tree tree = tl.m_tree.get();
    // int partition = getPartitionNr(tree);
    // for (BEASTObject beastObject : tree.outputs) {
    // if (beastObject instanceof TreeDistribution &&
    // posteriorPredecessors.contains(beastObject)) {
    // treePriors.set(partition, (TreeDistribution) beastObject);
    // }
    // }
    // }
    // }
    // }

    public BranchRateModel getClockModel(String partition) {
        int k = 0;
        for (Alignment data : alignments) {
            if (data.getID().equals(partition)) {
                return clockModels.get(k);
            }
            k++;
        }
        return null;
    }

    // TreeDistribution getTreePrior(String partition) {
    // int k = 0;
    // for (Alignment data : alignments) {
    // if (data.getID().equals(partition)) {
    // return treePriors.get(k);
    // }
    // k++;
    // }
    // return null;
    // }

    synchronized public void scrubAll(boolean useNotEstimatedStateNodes, boolean isInitial) {
        try {
            if (autoSetClockRate) {
                setClockRate();
            }
            if (autoUpdateFixMeanSubstRate) {
                SiteModelInputEditor.customConnector(this);
            }

            // set estimate flag on tree, only if tree occurs in a partition
//            for (BEASTInterface beastObject : pluginmap.values()) {
//                if (beastObject instanceof Tree) {
//                    Tree tree = (Tree) beastObject;
//                    tree.isEstimatedInput.setValue(false, tree);
//                }
//            }
//            for (BEASTInterface beastObject : pPartition[2]) {
//                // TODO: this might not be a valid type conversion from TreeInterface to Tree
//                Tree tree = (Tree) ((GenericTreeLikelihood) beastObject).treeInput.get();
//                tree.isEstimatedInput.setValue(true, tree);
//            }
            if (pluginmap.containsKey("Tree.t:Species")) {
                Tree tree = (Tree) pluginmap.get("Tree.t:Species");
                tree.isEstimatedInput.setValue(true, tree);
            }

            // go through all templates, and process connectors in relevant ones
            boolean progress = true;
            while (progress) {
                warning("============================ start scrubbing ===========================");
                progress = false;
                setUpActivePlugins();

                // process MRCA priors
                for (String id : pluginmap.keySet()) {
                    if (id != null && id.endsWith(".prior")) {
                        BEASTInterface beastObject = pluginmap.get(id);
                        if (beastObject instanceof MRCAPrior) {
                            MRCAPrior prior = (MRCAPrior) beastObject;
                            if (prior.treeInput.get().isEstimatedInput.get() == false) {
                                // disconnect
                                disconnect(beastObject, "prior", "distribution");
                            } else {
                                // connect
                                connect(beastObject, "prior", "distribution");
                            }
                        }
                    }
                }

                List<BeautiSubTemplate> templates = new ArrayList<>();
                templates.add(beautiConfig.partitionTemplate.get());
                templates.addAll(beautiConfig.subTemplates);

                for (PartitionContext context : possibleContexts) {
                    applyBeautiRules(templates, isInitial, context);
                }
                // add 'Species' as special partition name
                applyBeautiRules(templates, isInitial, new PartitionContext("Species"));

                // if the model changed, some rules that use inposterior() may
                // not have been triggered properly
                // so we need to check that the model changed, and if so,
                // revisit the BeautiConnectors
                List<BEASTInterface> posteriorPredecessors2 = new ArrayList<>();
                // getMCMC() unwraps a wrapper Runnable like PathSampler instead of throwing
                // ClassCastException on a plain (MCMC) mcmc.get() cast.
                collectPredecessors(getMCMC().posteriorInput.get(), posteriorPredecessors2);
                if (posteriorPredecessors.size() != posteriorPredecessors2.size()) {
                    progress = true;
                } else {
                    for (BEASTInterface beastObject : posteriorPredecessors2) {
                        if (!posteriorPredecessors.contains(beastObject)) {
                            progress = true;
                            break;
                        }
                    }
                }
            }

            List<BeautiSubTemplate> templates = new ArrayList<>();
            templates.add(beautiConfig.hyperPriorTemplate);
            for (BEASTInterface beastObject : pluginmap.values()) {
                if (beastObject instanceof StateNode) {
                    if (beastObject.getID() != null && beastObject.getID().startsWith("parameter.")) {
                        PartitionContext context = new PartitionContext(beastObject.getID().substring("parameter.".length()));
                        applyBeautiRules(templates, isInitial, context);
                    }
                }
            }


            collectClockModels();
            // collectTreePriors();

            Log.warning.println("PARTITIONS:\n");
            if (currentPartitions[0].size() < 25) {
            	Log.warning.println(Arrays.toString(currentPartitions));
            } else {
            	Log.warning.println(currentPartitions[0].size() + " partitions");
            	Log.debug.println(Arrays.toString(currentPartitions));
            }

            determineLinks();
        } catch (Exception e) {
            Log.err.println(e.getMessage());
        }
    } // scrubAll

    public void setUpActivePlugins() {
        posteriorPredecessors = new ArrayList<>();
        // getMCMC() unwraps a wrapper Runnable like PathSampler instead of throwing
        // ClassCastException on a plain (MCMC) mcmc.get() cast.
        collectPredecessors(getMCMC().posteriorInput.get(), posteriorPredecessors);
        likelihoodPredecessors = new ArrayList<>();
        if (pluginmap.containsKey("likelihood")) {
            collectPredecessors(pluginmap.get("likelihood"), likelihoodPredecessors);
        }


//        Log.trace.print("InPosterior=");
//        for (BEASTInterface o : posteriorPredecessors) {
//            pluginmap.put(o.getID(), o);
//            Log.trace.print(o.getID() + " ");
//            //if (!pluginmap.containsKey(o)) {
//            //	System.err.println("MISSING: " + o.getID());
//            //}
//        }
//        Log.trace.println();
    }

    public static String translatePartitionNames(String str, PartitionContext partition) {
//        str = str.replaceAll(".s:\\$\\(n\\)", ".s:" + partition.siteModel);
//        str = str.replaceAll(".c:\\$\\(n\\)", ".c:" + partition.clockModel);
//        str = str.replaceAll(".t:\\$\\(n\\)", ".t:" + partition.tree);
//        str = str.replaceAll("\\$\\(n\\)", partition.partition);
        // optimised code, based on (probably incorrect) profiler output
        StringBuilder sb = new StringBuilder();
        int len = str.length();
        for (int i = 0; i < len; i++) {
            char c = str.charAt(i);
            if (c == '.' && i < len - 6) {
                if (str.charAt(i + 2) == ':' && str.charAt(i + 3) == '$' &&
                        str.charAt(i + 4) == '(' && str.charAt(i + 5) == 'n' && str.charAt(i + 6) == ')') {
                    switch (str.charAt(i+1)) {
                        case 's': // .s:$(n)
                            sb.append(".s:").append(partition.siteModel);
                            i += 6;
                            break;
                        case 'c':
                            sb.append(".c:").append(partition.clockModel);
                            i += 6;
                            break;
                        case 't':
                            sb.append(".t:").append(partition.tree);
                            i += 6;
                            break;
                        default:
                            sb.append('.');
                    }
                } else {
                    sb.append('.');
                }
            } else if (c == '$' && i < len - 3) {
                if (str.charAt(i + 1) == '(' && str.charAt(i + 2) == 'n' && str.charAt(i + 3) == ')') {
                    sb.append(partition.partition);
                    i+= 3;
                } else {
                    sb.append(c);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public void applyBeautiRules(List<BeautiSubTemplate> templates, boolean isInitial, PartitionContext context) {
    	setUpActivePlugins();
    	// System.err.println(Arrays.toString(likelihoodPredecessors.toArray()));
        for (BeautiSubTemplate template : templates) {
            String templateID = translatePartitionNames(template.getMainID(), context);
            BEASTInterface beastObject = pluginmap.get(templateID);

            // check if template is in use
            if (beastObject != null) {
                // if so, run through all connectors
                for (BeautiConnector connector : template.connectors) {

                    if (connector.atInitialisationOnly()) {
                        if (isInitial) {
                            warning("connect: " + connector.toString(context) + "\n");
                            connect(connector, context);
                        }
                    } else if (connector.isActivated(context, posteriorPredecessors,
                            likelihoodPredecessors, this)) {
                        warning("connect: " + connector.toString(context) + "\n");
                        try {
                            connect(connector, context);
                        } catch (Exception e) {
                            warning(e.getMessage());
                        }

                    } else {
                        warning("DISconnect: " + connector.toString(context) + "\n");
                        try {
                            disconnect(connector, context);
                        } catch (Exception e) {
                            warning(e.getMessage() + "\n");
                        }
                    }
                }
            }
        }
    }

    public void setClockRate()  {
        boolean needsEstimationBySPTree = false;
        if (pluginmap.containsKey("Tree.t:Species")) {
            Tree sptree = (Tree) pluginmap.get("Tree.t:Species");
            // check whether there is a calibration
            for (Object beastObject : sptree.getOutputs()) {
                if (beastObject instanceof MRCAPrior) {
                    MRCAPrior prior = (MRCAPrior) beastObject;
                    if (prior.distInput.get() != null) {
                        needsEstimationBySPTree = true;
                    }
                }
            }
        }

        BEASTInterface likelihood = pluginmap.get("likelihood");
        Set<TreeInterface> treesSeen = new HashSet<>();
        if (likelihood instanceof CompoundDistribution) {
            int i = 0;
            StateNode firstClock = null;
            for (Distribution distr : ((CompoundDistribution) likelihood).pDistributions.get()) {
                if (distr instanceof GenericTreeLikelihood) {
                    GenericTreeLikelihood treeLikelihood = (GenericTreeLikelihood) distr;                    
                    TreeInterface currentTree = treeLikelihood.treeInput.get();
                    boolean needsEstimation = needsEstimationBySPTree;
                    if (i > 0) {
                        Base model = treeLikelihood.branchRateModelInput.get();
                        needsEstimation = (model.meanRateInput.get() != firstClock && treesSeen.contains(currentTree)) || firstClock.isEstimatedInput.get();
                    } else {
                        // TODO: this might not be a valid type conversion from TreeInterface to Tree
                        Tree tree = (Tree) treeLikelihood.treeInput.get();
                        // check whether there are tip dates
                        if (tree.hasDateTrait()) {
                            needsEstimation = true;
                        }
                        // check whether there is a calibration
                        for (Object beastObject : tree.getOutputs()) {
                            if (beastObject instanceof MRCAPrior) {
                                MRCAPrior prior = (MRCAPrior) beastObject;
                                if (prior.distInput.get() != null) {
                                    needsEstimation = true;
                                }
                            }
                        }
                    }
                    Base model = treeLikelihood.branchRateModelInput.get();
                    if (model != null && model.meanRateInput.get() instanceof StateNode) {
                    	StateNode clockRate = (StateNode) model.meanRateInput.get();
                        clockRate.isEstimatedInput.setValue(needsEstimation, clockRate);
                        if (firstClock == null) {
                            firstClock = clockRate;
                        }
                    }
                    treesSeen.add(currentTree);
                    i++;
                }
            }
        }
    }

    public void addPlugin(final BEASTInterface beastObject) { //  {
        // SwingUtilities.invokeLater(new Runnable() {
        // @Override
        // public void run() {
        //
        BEASTObjectPanel.addPluginToMap(beastObject, this);
        try {
            for (Input<?> input : beastObject.listInputs()) {
                if (input.get() != null) {
                    if (input.get() instanceof BEASTInterface) {
                        BEASTObjectPanel.addPluginToMap((BEASTInterface) input.get(), this);
                    }
                    if (input.get() instanceof List<?>) {
                        for (Object o : (List<?>) input.get()) {
                            if (o instanceof BEASTInterface) {
                                BEASTObjectPanel.addPluginToMap((BEASTInterface) o, this);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            // ignore
            Log.warning.println(e.getClass().getName() + " " + e.getMessage());
        }

        // }});

        // m_sIDMap.put(beastObject.getID(), beastObject);
        // for (BEASTObject beastObject2 : beastObject.listActivePlugins()) {
        // addPlugin(beastObject2);
        // }
    }

    /**
     * connect source beastObject with target beastObject
     *
     * @ *
     */
    public void connect(BeautiConnector connector, PartitionContext context) {
        if (!connector.isRegularConnector) {
            return;
        }
        String srcID = translatePartitionNames(connector.sourceID, context);
        BEASTInterface srcBEASTObject = pluginmap.get(srcID);
        if (srcBEASTObject == null) {
            throw new IllegalArgumentException("Could not find beastObject with id " + srcID + ". Typo in template perhaps?\n");
        }
        String targetID = translatePartitionNames(connector.targetID, context);
    	if (targetID.equals("mcmc")) {
    		targetID = mcmc.get().getID();
    	}
        connect(srcBEASTObject, targetID, connector.targetInput);
    }


    /**
     * A wrapper Runnable such as a path-sampling/stepping-stone driver (see
     * modelselection.inference.PathSampler) does not itself have MCMC's usual inputs
     * (logger, operator, state, ...) -- it holds its own MCMC via an input named "mcmc"
     * instead of extending MCMC directly. If the target lacks the requested input but has
     * one named "mcmc", redirect to that inner MCMC so <connect targetID='mcmc' .../> rules
     * written for a plain MCMC still work when such a wrapper is the active runnable.
     * Must be used by both connect() and disconnect(), otherwise objects can be connected
     * to the inner MCMC but never removed from it again.
     */
    private BEASTInterface redirectToInnerMCMC(BEASTInterface target, String inputName) {
        if (target != null && !target.getInputs().containsKey(inputName) && target.getInputs().containsKey("mcmc")) {
            Object inner = target.getInputValue("mcmc");
            if (inner instanceof BEASTInterface && ((BEASTInterface) inner).getInputs().containsKey(inputName)) {
                return (BEASTInterface) inner;
            }
        }
        return target;
    }


    public void connect(BEASTInterface srcBEASTObject, String targetID, String inputName) {
        try {
            BEASTInterface target = pluginmap.get(targetID);
            if (target == null) {
                Log.trace.println("BeautiDoc: Could not find object " + targetID);
                return;
            }
            target = redirectToInnerMCMC(target, inputName);
            // prevent duplication inserts in list
            Object o = target.getInputValue(inputName);
            if (o instanceof List) {
                // System.err.println("   " + ((List)o).size());
                if (((List<?>) o).contains(srcBEASTObject)) {
                    warning("   " + targetID + "/" + inputName + " already contains " + (srcBEASTObject == null ? "nulls" : srcBEASTObject.getID()) + "\n");
                    return;
                }
            }

            target.setInputValue(inputName, srcBEASTObject);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * disconnect source beastObject with target beastObject *
     */
    public void disconnect(BeautiConnector connector, PartitionContext context) {
        if (!connector.isRegularConnector) {
            return;
        }
        BEASTInterface srcBEASTObject = pluginmap.get(translatePartitionNames(connector.sourceID, context));
        String targetID = translatePartitionNames(connector.targetID, context);
        // same targetID translation as connect(BeautiConnector, PartitionContext) does, so that
        // <connect targetID='mcmc' .../> resolves for a runnable whose ID is not literally "mcmc"
    	if (targetID.equals("mcmc")) {
    		targetID = mcmc.get().getID();
    	}
        disconnect(srcBEASTObject, targetID, connector.targetInput);
    }

    public void disconnect(BEASTInterface srcBEASTObject, String targetID, String inputName) {
        try {
            BEASTInterface target = pluginmap.get(targetID);
            if (target == null) {
                return;
            }
            target = redirectToInnerMCMC(target, inputName);
            final Input<?> input = target.getInput(inputName);
            Object o = input.get();
            if (o instanceof List) {
                List<?> list = (List<?>) o;
                // System.err.println("   " + ((List)o).size());
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i) == srcBEASTObject) {
                        warning("  DEL " + targetID + "/" + inputName + " contains " + (srcBEASTObject == null ? "null" : srcBEASTObject.getID()) + "\n");
                        list.remove(i);
                    }
                }
                if (srcBEASTObject != null && srcBEASTObject.getOutputs() != null) {
                    srcBEASTObject.getOutputs().remove(target);
                }
            } else {
                if (input.get() != null && input.get() instanceof BEASTInterface &&
                        input.get() == srcBEASTObject) {
                    //((BEASTInterface) input.get()).getID().equals(targetID)) {
                    input.setValue(null, target);
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void addAlignmentWithSubnet(Alignment data, BeautiSubTemplate template) {
        alignments.add(data);
        template.createSubNet(data, this, true);
        // re-determine partitions
        determinePartitions();
    }


    public BEASTInterface addAlignmentWithSubnet(PartitionContext context, BeautiSubTemplate template)  {
        BEASTInterface data = template.createSubNet(context, true);
        alignments.add((Alignment) data);
        // re-determine partitions
        determinePartitions();
        return data;
    }

    public void delAlignmentWithSubnet(Alignment data) {
        alignments.remove(data);
        try {
            PartitionContext context = null;
            for (PartitionContext context2 : partitionNames) {
                if (context2.partition.equals(data.getID())) {
                    context = context2;
                    break;
                }
            }
            BeautiSubTemplate template = beautiConfig.partitionTemplate.get();
            template.removeSubNet(template, context);
            for (BeautiSubTemplate template2 : beautiConfig.subTemplates) {
                template2.removeSubNet(template2, context);
            }

            // remove from possible contexts
            PartitionContext[] contexts = possibleContexts.toArray(new PartitionContext[0]);
            determinePartitions();
            scrubAll(true, false);
            for (PartitionContext context2 : contexts) {
                if (context2.equals(context)) {
                    possibleContexts.remove(context2);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        // re-determine partitions
        determinePartitions();
        scrubAll(true, false);
    }

    public void determinePartitions() {
        CompoundDistribution likelihood = (CompoundDistribution) pluginmap.get("likelihood");
        if (likelihood == null) {
            return;
        }
        partitionNames.clear();
        possibleContexts.clear();
        for (Distribution distr : likelihood.pDistributions.get()) {
            if (distr instanceof GenericTreeLikelihood) {
                GenericTreeLikelihood treeLikelihood = (GenericTreeLikelihood) distr;
                alignments.add(treeLikelihood.dataInput.get());
                PartitionContext context = PartitionContextUtil.newPartitionContext(treeLikelihood);
                partitionNames.add(context);
                boolean found = false;
                for (PartitionContext context2 : possibleContexts) {
                    if (context.equals(context2)) {
                        found = true;
                    }
                }
                if (!found) {
                    possibleContexts.add(context);
                }
            }
        }

        alignments.clear();
        for (int i = 0; i < 3; i++) {
            pPartitionByAlignments[i].clear();
            pPartition[i].clear();
            currentPartitions[i].clear();
        }
        List<GenericTreeLikelihood> treeLikelihoods = new ArrayList<>();
        for (Distribution distr : likelihood.pDistributions.get()) {
            if (distr instanceof GenericTreeLikelihood) {
                GenericTreeLikelihood treeLikelihood = (GenericTreeLikelihood) distr;
                alignments.add(treeLikelihood.dataInput.get());
                treeLikelihoods.add(treeLikelihood);
            }
        }
        for (Distribution distr : likelihood.pDistributions.get()) {
            if (distr instanceof GenericTreeLikelihood) {
                GenericTreeLikelihood treeLikelihood = (GenericTreeLikelihood) distr;
                try {
                    // sync SiteModel, ClockModel and Tree to any changes that
                    // may have occurred
                    // this should only affect the clock model in practice
                    int partition = getPartitionNr((BEASTInterface) treeLikelihood.siteModelInput.get());
                    GenericTreeLikelihood treeLikelihood2 = treeLikelihoods.get(partition);
                    treeLikelihood.siteModelInput.setValue(treeLikelihood2.siteModelInput.get(), treeLikelihood);
                    currentPartitions[0].add(partition);

                    BranchRateModel rateModel = treeLikelihood.branchRateModelInput.get();
                    if (rateModel != null) {
                        partition = getPartitionNr((BEASTInterface) rateModel);
                        treeLikelihood2 = treeLikelihoods.get(partition);
                        treeLikelihood.branchRateModelInput.setValue(treeLikelihood2.branchRateModelInput.get(),
                                treeLikelihood);
                        currentPartitions[1].add(partition);
                    } else {
                        currentPartitions[1].add(0);
                    }

                    partition = getPartitionNr((BEASTInterface) treeLikelihood.treeInput.get());
                    treeLikelihood2 = treeLikelihoods.get(partition);
                    treeLikelihood.treeInput.setValue(treeLikelihood2.treeInput.get(), treeLikelihood);
                    currentPartitions[2].add(partition);
                } catch (Exception e) {
                    e.printStackTrace();
                }

                pPartitionByAlignments[0].add(treeLikelihood);
                pPartitionByAlignments[1].add(treeLikelihood);
                pPartitionByAlignments[2].add(treeLikelihood);
            }
        }

        int partitionCount = partitionNames.size();
        for (int i = 0; i < 3; i++) {
            boolean[] usedPartition = new boolean[partitionCount];
            for (int j = 0; j < partitionCount; j++) {
                int partitionIndex = currentPartitions[i].get(j);// getPartitionNr(m_pPartitionByAlignments[i].get(j));
                usedPartition[partitionIndex] = true;
            }
            for (int j = 0; j < partitionCount; j++) {
                if (usedPartition[j]) {
                    pPartition[i].add(pPartitionByAlignments[i].get(j));
                }
            }
        }
        Log.warning.println("PARTITIONS0:\n");
        Log.warning.println(Arrays.toString(currentPartitions));
    }

    /** @return the tree likelihoods of the partitions, in the order of the alignments */
    public GenericTreeLikelihood[] getTreeLikelihoods() {
        CompoundDistribution likelihood = (CompoundDistribution) pluginmap.get("likelihood");
        GenericTreeLikelihood[] likelihoods = new GenericTreeLikelihood[alignments.size()];
        for (int i = 0; i < likelihoods.length; i++) {
            likelihoods[i] = (GenericTreeLikelihood) likelihood.pDistributions.get().get(i);
        }
        return likelihoods;
    }

    /**
     * Gives a partition the site model, the clock model or the tree of a name: that of another partition, which
     * links the two, or, if no partition has a model of that name, a copy of its own under that name, which
     * unlinks it. This is what the Link and Unlink buttons of the Partitions panel do, and what the link and
     * unlink commands of a script do.
     *
     * @param partitionID SITEMODEL_PARTITION, CLOCKMODEL_PARTITION or TREEMODEL_PARTITION
     * @param rowNr       the number of the partition, in the order of the alignments
     * @param partition   the name of the model the partition is to have
     * @return the name of the model the partition has afterwards
     * @throws IllegalArgumentException if the models cannot be linked
     */
    public String setPartitionModel(int partitionID, int rowNr, String partition) {
        GenericTreeLikelihood[] likelihoods = getTreeLikelihoods();
		int partitionNr = getPartitionNr(partition, partitionID);
		GenericTreeLikelihood treeLikelihood = null;
		if (partitionNr >= 0) {
			// we ar linking
			treeLikelihood = likelihoods[partitionNr];
		}

		boolean needsRePartition = false;
		
		PartitionContext oldContext = PartitionContextUtil.newPartitionContext(likelihoods[rowNr]);
		// the names of the partition, with the new name of the model that changes
		PartitionContext names = partitionNames.get(rowNr);
		PartitionContext context = new PartitionContext(names.partition,
				partitionID == SITEMODEL_PARTITION ? partition : names.siteModel,
				partitionID == CLOCKMODEL_PARTITION ? partition : names.clockModel,
				partitionID == TREEMODEL_PARTITION ? partition : names.tree);

		switch (partitionID) {
		case SITEMODEL_PARTITION: {
			SiteModelInterface siteModel = null;
			if (treeLikelihood != null) { 
				siteModel = treeLikelihood.siteModelInput.get();
			} else {
				siteModel = (SiteModel) pluginmap.get("SiteModel.s:" + partition);
				if (siteModel != likelihoods[rowNr].siteModelInput.get()) {
					try {
					// getMCMC() (not a plain (MCMC) mcmc.get() cast) so this doesn't
					// throw ClassCastException when a wrapper Runnable like PathSampler is active.
					siteModel = (SiteModel.Base) BeautiDoc.deepCopyPlugin((BEASTInterface) likelihoods[rowNr].siteModelInput.get(),
							likelihoods[rowNr], getMCMC(), oldContext, context, this, null);
					} catch (RuntimeException e) {
						throw new IllegalArgumentException("Could not clone site model: " + e.getMessage(), e);
					}
				}
			}
			SiteModelInterface target = likelihoods[rowNr].siteModelInput.get();
			if (target instanceof SiteModel.Base && siteModel instanceof SiteModel.Base) {
				if (!((SiteModel.Base)target).substModelInput.canSetValue(((SiteModel.Base)siteModel).substModelInput.get(), (SiteModel.Base) target)) {
					throw new IllegalArgumentException("Cannot link site model: substitution models (" + 
							((SiteModel.Base)target).substModelInput.get().getClass().toString() + " and " +
							((SiteModel.Base)siteModel).substModelInput.get().getClass().toString() +
							") are incompatible");
				}
			} else {
				throw new IllegalArgumentException("Don't know how to link this site model");
			}
			needsRePartition = (likelihoods[rowNr].siteModelInput.get() != siteModel);
			likelihoods[rowNr].siteModelInput.setValue(siteModel, likelihoods[rowNr]);

			partition = ((BEASTInterface)likelihoods[rowNr].siteModelInput.get()).getID();
			partition = BeautiDoc.parsePartition(partition);
			setCurrentPartition(BeautiDoc.SITEMODEL_PARTITION, rowNr, partition);
		}
			break;
		case CLOCKMODEL_PARTITION: {
			BranchRateModel clockModel = null;
			if (treeLikelihood != null) { 
				clockModel = treeLikelihood.branchRateModelInput.get();
			} else {
				clockModel = getClockModel(partition);
				if (clockModel != likelihoods[rowNr].branchRateModelInput.get()) {
					try {
						clockModel = (BranchRateModel) BeautiDoc.deepCopyPlugin(likelihoods[rowNr].branchRateModelInput.get(),
							likelihoods[rowNr], getMCMC(), oldContext, context, this, null);
					} catch (RuntimeException e) {
						throw new IllegalArgumentException("Could not clone clock model: " + e.getMessage(), e);
					}
				}
			}
			// make sure that *if* the clock model has a tree as input, it is
			// the same as
			// for the likelihood
			TreeInterface tree = null;
			for (Input<?> input : ((BEASTInterface) clockModel).listInputs()) {
				if (input.getName().equals("tree")) {
					tree = (TreeInterface) input.get();
				}

			}
			if (tree != null && tree != likelihoods[rowNr].treeInput.get()) {
				throw new IllegalArgumentException("Cannot link clock model with different trees");
			}

			needsRePartition = (likelihoods[rowNr].branchRateModelInput.get() != clockModel);
			likelihoods[rowNr].branchRateModelInput.setValue(clockModel, likelihoods[rowNr]);
			partition = likelihoods[rowNr].branchRateModelInput.get().getID();
			partition = BeautiDoc.parsePartition(partition);
			setCurrentPartition(BeautiDoc.CLOCKMODEL_PARTITION, rowNr, partition);
		}
			break;
		case TREEMODEL_PARTITION: {
			TreeInterface tree = null;
			if (treeLikelihood != null) { 
				tree = treeLikelihood.treeInput.get();
			} else {
				tree = (TreeInterface) pluginmap.get("Tree.t:" + partition);
				if (tree != likelihoods[rowNr].treeInput.get()) {
					try {
						tree = (TreeInterface) BeautiDoc.deepCopyPlugin((BEASTInterface) likelihoods[rowNr].treeInput.get(), likelihoods[rowNr],
							getMCMC(), oldContext, context, this, null);
					} catch (RuntimeException e) {
						throw new IllegalArgumentException("Could not clone tree model: " + e.getMessage(), e);
					}
					
					State state = (getMCMC()).startStateInput.get();
					List<StateNode> stateNodes = new ArrayList<>();
					stateNodes.addAll(state.stateNodeInput.get());
					for (StateNode s : stateNodes) {
						if (s.getID().endsWith(".t:" + oldContext.tree) && !(s instanceof TreeInterface)) {
							try {
								@SuppressWarnings("unused")
								StateNode copy = (StateNode) BeautiDoc.deepCopyPlugin(s, likelihoods[rowNr], getMCMC(), oldContext, context, this, null);
							} catch (RuntimeException e) {
								throw new IllegalArgumentException("Could not clone tree model: " + e.getMessage(), e);
							}

						}
					}
				}
			}
			// sanity check: make sure taxon sets are compatible
			Taxon.assertSameTaxa(tree.getID(), tree.getTaxonset().getTaxaNames(),
					likelihoods[rowNr].dataInput.get().getID(), likelihoods[rowNr].dataInput.get().getTaxaNames());

			needsRePartition = (likelihoods[rowNr].treeInput.get() != tree);
			if (needsRePartition) {
				TreeInterface oldTree = likelihoods[rowNr].treeInput.get();
				List<TreeInterface> tModels = new ArrayList<>();
				for (GenericTreeLikelihood likelihood : likelihoods) {
					if (likelihood.treeInput.get() == oldTree) {
						tModels.add(likelihood.treeInput.get());
					}
				}
				if (tModels.size() == 1) {
					// remove old tree from model
					((BEASTInterface)oldTree).setInputValue("estimate", false);
                	// use toArray to prevent ConcurrentModificationException
					for (Object beastObject : BEASTInterface.getOutputs(oldTree).toArray()) { //.toArray(new BEASTInterface[0])) {
						// the starting tree of the old tree is not the starting tree of the tree it is linked to, which has its
						// own: moved there, which of the two stayed in the analysis depended on the order of a set
						if (beastObject instanceof beast.base.inference.StateNodeInitialiser) {
							continue;
						}
						for (Input<?> input : ((BEASTInterface)beastObject).listInputs()) {
							try {
							if (input.get() == oldTree) {
								if (input.getRule() != Input.Validate.REQUIRED) {
									input.setValue(tree/*null*/, (BEASTInterface) beastObject);
								//} else {
									//input.setValue(tree, (BEASTInterface) beastObject);
								}
							} else if (input.get() instanceof List) {
								@SuppressWarnings("unchecked")
								List<TreeInterface> list = (List<TreeInterface>) input.get();
								if (list.contains(oldTree)) { // && input.getRule() != Validate.REQUIRED) {
									list.remove(oldTree);
									if (!list.contains(tree)) {
										list.add(tree);
									}
								}
							}
							} catch (Exception e) {
								e.printStackTrace();
							}
						}
					}
				}
			}
			likelihoods[rowNr].treeInput.setValue(tree, likelihoods[rowNr]);
			partition = likelihoods[rowNr].treeInput.get().getID();
			partition = BeautiDoc.parsePartition(partition);
			setCurrentPartition(BeautiDoc.TREEMODEL_PARTITION, rowNr, partition);
		}
		}
		if (needsRePartition) {
			List<BeautiSubTemplate> templates = new ArrayList<>();
			templates.add(beautiConfig.partitionTemplate.get());
			templates.addAll(beautiConfig.subTemplates);
			// keep applying rules till model does not change
			setUpActivePlugins();
			int n;
			do {
				n = posteriorPredecessors.size();
				applyBeautiRules(templates, false, oldContext);
				setUpActivePlugins();
			} while (n != posteriorPredecessors.size());
			determinePartitions();
		}
        return partition;
    }

    public int getPartitionNr(String partition, int partitionID) {
        for (int i = 0; i < partitionNames.size(); i++) {
            PartitionContext context = partitionNames.get(i);
            switch (partitionID) {
                case ALIGNMENT_PARTITION:
                    if (context.partition.equals(partition)) {
                        return i;
                    }
                    break;
                case SITEMODEL_PARTITION:
                    if (context.siteModel.equals(partition)) {
                        return i;
                    }
                    break;
                case CLOCKMODEL_PARTITION:
                    if (context.clockModel.equals(partition)) {
                        return i;
                    }
                    break;
                case TREEMODEL_PARTITION:
                    if (context.tree.equals(partition)) {
                        return i;
                    }
                    break;
            }
        }
        return -1;
    }

    public int getPartitionNr(BEASTInterface beastObject) {
        String ID = beastObject.getID();
        String partition = ID;
        if (ID.indexOf('.') >= 0) {
            partition = ID.substring(ID.indexOf('.') + 1);
        }
        int partitionID = ALIGNMENT_PARTITION;
        if (ID.indexOf(':') >= 0) {
            char c = ID.charAt(ID.length() - partition.length());
            switch (c) {
                case 's':
                    partitionID = SITEMODEL_PARTITION;
                    break;
                case 'c':
                    partitionID = CLOCKMODEL_PARTITION;
                    break;
                case 't':
                    partitionID = TREEMODEL_PARTITION;
                    break;
            }
            partition = partition.substring(partition.indexOf(':') + 1);
        }
        return getPartitionNr(partition, partitionID);
    }

    public List<BEASTInterface> getPartitions(String typeName) {
        if (typeName == null) {
            return pPartition[2];
        }
        if (typeName.contains("Partitions")) {
            List<BEASTInterface> beastObjects = new ArrayList<>();
            beastObjects.addAll(alignments);
            return beastObjects;
        }
        if (typeName.contains("SiteModel")) {
            return pPartition[0];
        }
        if (typeName.contains("ClockModel")) {
            return pPartition[1];
        }
        return pPartition[2];
    }

    public void setCurrentPartition(int colNr, int rowNr, String partition) {
        int currentPartion = getPartitionNr(partition, colNr);
        currentPartitions[colNr].set(rowNr, currentPartion);
    }

    @Override
    public Object createInput(BEASTInterface beastObject, Input<?> input, PartitionContext context) {
        for (BeautiSubTemplate template : beautiConfig.subTemplates) {
            try {
                if (input.canSetValue(template.instance, beastObject)) {
                    String partition = beastObject.getID();
                    partition = parsePartition(partition);
                    Object o = template.createSubNet(context, beastObject, input, true);
                    return o;
                }
            } catch (Exception e) {
                // ignore, cannot set value
            }
        }
        return null;
    }

    private void warning(String s) {
        if (Boolean.valueOf(System.getProperty("beast.debug"))) {
            Log.warning.print(s);
        }
    }

    public boolean isExpertMode() {
        return isExpertMode;
    }

    public void setExpertMode(boolean expertMode) {
        isExpertMode = expertMode;
    }

    static public String parsePartition(String id) {
        String partition = id.substring(id.indexOf('.') + 1);
        if (partition.indexOf(':') >= 0) {
            partition = partition.substring(partition.indexOf(':') + 1);
        }
        return partition;
    }

    /**
     * Create a deep copy of a beastObject, but in a different partition context
     * First, find all beastObjects that are predecessors of the beastObject to be copied
     * that are ancestors of StateNodes
     *
     * @param beastObject
     * @param parent
     * @return
     */
    static public BEASTInterface deepCopyPlugin(BEASTInterface beastObject, BEASTInterface parent, MCMC mcmc,
                                                PartitionContext oldContext,
                                                PartitionContext newContext, BeautiDoc doc, List<BEASTInterface> tabooList)
    {
        /** taboo = list of beastObjects that should not be copied **/
        Set<BEASTInterface> taboo = new HashSet<>();
        taboo.add(parent);
        // add state
        taboo.add(mcmc.startStateInput.get());
        // add likelihood and prior
        if (mcmc.posteriorInput.get() instanceof CompoundDistribution) {
            for (Distribution distr : ((CompoundDistribution) mcmc.posteriorInput.get()).pDistributions.get()) {
                if (distr instanceof CompoundDistribution) {
                    taboo.add(distr);
                }
            }
        }
        // add posterior
        taboo.add(mcmc.posteriorInput.get());
        // parent of operators
        taboo.add(mcmc);
        // add loggers
        taboo.addAll(mcmc.loggersInput.get());
        taboo.addAll(doc.alignments);
        // add trees
        for (StateNode node : mcmc.startStateInput.get().stateNodeInput.get()) {
            if (node instanceof Tree) {
                taboo.add(node);
            }
        }
        // add MRCAPriors
        for (String id : doc.pluginmap.keySet()) {
            BEASTInterface o = doc.pluginmap.get(id);
            if (o instanceof MRCAPrior) {
                taboo.add(o);
            }
        }
        // add anything else that's marked as unclonable
        for (BEASTInterface o : doc.pluginmap.values()) {
            if (o.notCloneable())
                taboo.add(o);
        }
        if (tabooList != null) {
            taboo.addAll(tabooList);
        }

        // find predecessors of beastObject to be copied
        List<BEASTInterface> predecessors = new ArrayList<>();
        collectPredecessors(beastObject, predecessors);

        // find ancestors of StateNodes that are predecessors + the beastObject
        // itself
        Set<BEASTInterface> ancestors = new HashSet<>();
        collectAncestors(beastObject, ancestors, taboo);
        Log.info.print(Arrays.toString(ancestors.toArray()));
        for (BEASTInterface beastObject2 : predecessors) {
            if (beastObject2 instanceof Alignment || beastObject2 instanceof FilteredAlignment) {
                for (Object output : beastObject2.getOutputs()) {
                    if (!taboo.contains(output)) {
                        Set<BEASTInterface> ancestors2 = new HashSet<>();
                        collectAncestors((BEASTInterface)output, ancestors2, taboo);
                        ancestors.addAll(ancestors2);
                    }
                }
            } else if (beastObject2 instanceof StateNode) {
                Set<BEASTInterface> ancestors2 = new HashSet<>();
                collectAncestors(beastObject2, ancestors2, taboo);
                ancestors.addAll(ancestors2);
            } 
        }

        // collect priors
        predecessors.addAll(ancestors);
        for (BEASTInterface o : predecessors) {
            if (o instanceof Prior) {
                List<BEASTInterface> priorPredecessors = new ArrayList<>();
                collectPredecessors(o, priorPredecessors);
                ancestors.addAll(priorPredecessors);
            }
        }

        Log.info.print(Arrays.toString(predecessors.toArray()));
        for (BEASTInterface p : ancestors) {
            Log.info.print("(");
            try {
                for (BEASTInterface p2 : p.listActiveBEASTObjects()) {
                    if (ancestors.contains(p2)) {
                        Log.info.print(p2.getID()+ " ");
                    }
                }
            } catch (IllegalArgumentException e) {
                e.printStackTrace();
            }
            Log.info.print(") ");
            Log.info.println(p.getID());
        }

        // now the ancestors contain all beastObjects to be copied
        // make a copy of all individual BEASTObjects, before connecting them up
        Map<String, BEASTInterface> copySet = new HashMap<>();
        for (BEASTInterface beastObject2 : ancestors) {
            String id = beastObject2.getID();
            if (id == null) {
                id = beastObject.getClass().getName().replaceAll(".*\\.", "");
                int i = 0;
                while (doc.pluginmap.containsKey(id + "." + i)) {
                    i++;
                }
                id = id + "." + i;
                beastObject2.setID(id);
            }

            String copyID = renameId(id, oldContext, newContext);
            if (!id.equals(copyID)) {
                if (doc.pluginmap.containsKey(copyID)) {
                    BEASTInterface org = doc.pluginmap.get(copyID);
                    copySet.put(id, org);
                } else {
                    BEASTInterface copy;
                    try {
                        copy = beastObject2.getClass().newInstance();
                        copy.setID(copyID);
                        copySet.put(id, copy);
                    } catch (InstantiationException | IllegalAccessException e) {
                        e.printStackTrace();
                        throw new RuntimeException("Programmer error: every object in the model should have a default constructor that is publicly accessible");
                    }
                }
            }
            Log.warning.println("Copy: " + id + " -> " + copyID);
        }

        // set all inputs of copied beastObjects + outputs to taboo
        for (BEASTInterface beastObject2 : ancestors) {
            String id = beastObject2.getID();
            BEASTInterface copy = copySet.get(id);
            if (copy != null) {
                Log.warning.println("Processing: " + id + " -> " + copy.getID());
                // set inputs
                for (Input<?> input : beastObject2.listInputs()) {
                    if (input.get() != null) {
                        if (input.get() instanceof List) {
                            // handle lists
                            List<?> sourceList = (List<?>) input.get();
                            boolean isPrimitiveList = sourceList.isEmpty() || !(sourceList.get(0) instanceof BEASTInterface);
                            if (isPrimitiveList) {
                                // list of primitive values (e.g. Parameter "value" input): replace the
                                // copy's list wholesale instead of appending per source element, since
                                // Input.setValue(List, ...) appends *all* elements of the given list --
                                // iterating per element here would append the whole source list once
                                // per element, e.g. turning a dimension-4 freqParameter into 16.
                                Object dest = copy.getInput(input.getName()).get();
                                if (dest instanceof List) {
                                    ((List<?>) dest).clear();
                                }
                                copy.setInputValue(input.getName(), input.get());
                            } else {
                                for (Object o : sourceList) {
                                    BEASTInterface value = getCopyValue((BEASTInterface) o, copySet, oldContext, newContext, doc);
                                    // make sure it is not already in the list
                                    Object o2 = copy.getInput(input.getName()).get();
                                    boolean alreadyInList = false;
                                    if (o2 instanceof List) {
                                        List<?> currentList = (List<?>) o2;
                                        for (Object v : currentList) {
                                            if (v == value) {
                                                alreadyInList = true;
                                                break;
                                            }
                                        }
                                    }
                                    if (!alreadyInList) {
                                        // add to the list
                                        copy.setInputValue(input.getName(), value);
                                    }
                                }
                            }
                        } else if (input.get() instanceof BEASTInterface) {
                            // handle BEASTObject
                            BEASTInterface value = getCopyValue((BEASTInterface) input.get(), copySet, oldContext, newContext, doc);
                            copy.setInputValue(input.getName(), value);
                        } else if (input.get() instanceof String) {
                            // may need to replace partition info
                            String s = (String) input.get();
                            s = s.replaceAll("\\.c:[a-zA-Z0-9_]*", ".c:" + newContext.clockModel);
                            s = s.replaceAll("\\.s:[a-zA-Z0-9_]*", ".s:" + newContext.siteModel);
                            s = s.replaceAll("\\.t:[a-zA-Z0-9_]*", ".t:" + newContext.tree);
                            copy.setInputValue(input.getName(), s);
                        } else {
                            // it is a primitive value
                            copy.setInputValue(input.getName(), input.get());
                        }
                    }
                }

                // set outputs
                for (Object output : beastObject2.getOutputs()) {
                    if (taboo.contains(output) && output != parent) {
                        BEASTInterface output2 = getCopyValue((BEASTInterface)output, copySet, oldContext, newContext, doc);
                        for (Input<?> input : ((BEASTInterface)output).listInputs()) {
                            // do not add state node initialisers automatically
                            if (input.get() instanceof List &&
                                    // do not update state node initialisers
                                    !(taboo.contains(output2) && input.getName().equals("init"))) {
                                List<?> list = (List<?>) input.get();
                                if (list.contains(beastObject2)) {
                                    List<?> list2 = (List<?>)output2.getInput(input.getName()).get();
                                    if (!list2.contains(copy)) {
                                        output2.setInputValue(input.getName(), copy);
                                    }
                                }
                            }
                        }

                    }
                }

                copySet.put(id, copy);
                //Log.warning.println(base.operatorsAsString());
            }
        }

        // deep copy must be obtained from copyset, before sorting
        // since the sorting changes (deletes items) from the copySet map
        BEASTInterface deepCopy = copySet.get(beastObject.getID());

        // first need to sort copySet by topology, before we can initAndValidate
        // them
        List<BEASTInterface> sorted = new ArrayList<>();
        Collection<BEASTInterface> values = copySet.values();
        while (values.size() > 0) {
            for (BEASTInterface copy : values) {
                boolean found = false;
                for (BEASTInterface beastObject2 : copy.listActiveBEASTObjects()) {
                    if (values.contains(beastObject2)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    sorted.add(copy);
                }
            }
            values.remove(sorted.get(sorted.size() - 1));
        }
        // initialise copied beastObjects
        Set<BEASTInterface> done = new HashSet<>();
        for (BEASTInterface copy : sorted) {
            try {
                if (!done.contains(copy)) {
                    copy.initAndValidate();
                    done.add(copy);
                }
            } catch (Exception e) {
                // ignore
                Log.warning.print(e.getMessage());
            }
            if (doc != null) {
                doc.addPlugin(copy);
            }
        }

        doc.scrubAll(true, false);
        return deepCopy;
    } // deepCopyPlugin

    private static BEASTInterface getCopyValue(BEASTInterface value, Map<String, BEASTInterface> copySet, PartitionContext oldContext, PartitionContext partitionContext, BeautiDoc doc) {
        if (copySet.containsKey(value.getID())) {
            value = copySet.get(value.getID());
            return value;
        }
        String valueID = value.getID();
        if (valueID == null) {
            return value;
        }
        if (valueID.indexOf('.') >= 0) {
            String valueCopyID = renameId(valueID, oldContext, partitionContext);
            if (doc.pluginmap.containsKey(valueCopyID)) {
                value = doc.pluginmap.get(valueCopyID);
            }
        } else if (doc.pluginmap.get(valueID) instanceof Alignment || doc.pluginmap.get(valueID) instanceof FilteredAlignment) {
            return doc.pluginmap.get(partitionContext.partition);
        }
        return value;
    }

    public static String renameId(String id, PartitionContext oldContext, PartitionContext newContext) {
        String oldPartition = id.substring(id.indexOf('.') + 1);
        String newPartition = null;
        if (oldPartition.indexOf(':') >= 0) {
            char c = oldPartition.charAt(0);
            switch (c) {
                case 's':
                    newPartition = ".s:" + newContext.siteModel;
                    oldPartition  = oldContext.siteModel;
                    break;
                case 'c':
                    newPartition = ".c:" + newContext.clockModel;
                    oldPartition  = oldContext.clockModel;
                    break;
                case 't':
                    newPartition = ".t:" + newContext.tree;
                    oldPartition  = oldContext.tree;
                    break;
            }
            //oldPartition = oldPartition.substring(oldPartition.indexOf(':') + 1);
        } else {
            newPartition = "." + newContext.partition;
            oldPartition = oldContext.partition;
        }
        if (id.indexOf('.') < 0 || !(id.endsWith(oldPartition))) {
            if (id.indexOf(':') > 0) {
                return id;
            }
            // original id does not contain partition info
            return id + "." + newPartition;
        }
        id = id.substring(0, id.lastIndexOf('.')) + newPartition;
        // id = id.substring(0, id.length() - oldPartition.length()) + newPartition;
        return id;
    }


    static public void collectPredecessors(BEASTInterface beastObject, List<BEASTInterface> predecessors) {
        predecessors.add(beastObject);
        if (beastObject instanceof Alignment || beastObject instanceof FilteredAlignment) {
            return;
        }
        try {
            for (BEASTInterface beastObject2 : beastObject.listActiveBEASTObjects()) {
                if (!predecessors.contains(beastObject2)) {
                    collectPredecessors(beastObject2, predecessors);
                }
            }
        } catch (IllegalArgumentException e) {
            e.printStackTrace();
        }
    }

    static public void collectAncestors(BEASTInterface beastObject, Set<BEASTInterface> ancestors, Set<BEASTInterface> tabu) {
        if ((beastObject instanceof GenericTreeLikelihood) || (beastObject instanceof BeautiPanelConfig)) {
            return;
        }
        ancestors.add(beastObject);
        try {
            for (Object beastObject2 : beastObject.getOutputs()) {
                if (!ancestors.contains(beastObject2) && !tabu.contains(beastObject2)) {
                    collectAncestors((BEASTInterface)beastObject2, ancestors, tabu);
                }
            }
        } catch (IllegalArgumentException e) {
            e.printStackTrace();
        }
    }

    public void renamePartition(int partitionID, String oldName, String newName)  {
        Log.warning.println("renamePartition: " + partitionID + " " + oldName + " " + newName);
        // sanity check: make sure newName is not already in use by another partition
        String newsuffix = null;
        switch (partitionID) {
            case ALIGNMENT_PARTITION:
                newsuffix = "." + newName;
                break;
            case SITEMODEL_PARTITION:
                newsuffix = ".s:" + newName;
                break;
            case CLOCKMODEL_PARTITION:
                newsuffix = ".c:" + newName;
                break;
            case TREEMODEL_PARTITION:
                newsuffix = ".t:" + newName;
                break;
            default:
                throw new IllegalArgumentException();
        }
        for (BEASTInterface beastObject : pluginmap.values()) {
            if (beastObject.getID().endsWith(newsuffix)) {
                throw new IllegalArgumentException("Name " + newName + " is already in use");
            }
        }

        // do the renaming
        String oldsuffix = null;
        switch (partitionID) {
            case ALIGNMENT_PARTITION:
                oldsuffix = "." + oldName;
                break;
            case SITEMODEL_PARTITION:
                oldsuffix = ".s:" + oldName;
                break;
            case CLOCKMODEL_PARTITION:
                oldsuffix = ".c:" + oldName;
                break;
            case TREEMODEL_PARTITION:
                oldsuffix = ".t:" + oldName;
                break;
            default:
                throw new IllegalArgumentException();
        }
        for (BEASTInterface beastObject : pluginmap.values()) {
            if (beastObject.getID().endsWith(oldsuffix)) {
                String id = beastObject.getID();
                id = id.substring(0, id.indexOf(oldsuffix)) + newsuffix;
                beastObject.setID(id);
            }
        }
        if (partitionID == ALIGNMENT_PARTITION) {
            // make exception for renaming alignment: its ID does not contain a dot
            for (BEASTInterface beastObject : pluginmap.values()) {
                if (beastObject.getID().equals(oldName)) {
                    beastObject.setID(newName);
                }
            }
        }

        // update beastObject map
        String[] keyset = pluginmap.keySet().toArray(new String[0]);
        for (String key : keyset) {
            if (key.endsWith(oldsuffix)) {
                BEASTInterface beastObject = pluginmap.remove(key);
                key = key.substring(0, key.indexOf(oldsuffix)) + newsuffix;
                pluginmap.put(key, beastObject);
            }
        }

        // update tip text map
        keyset = tipTextMap.keySet().toArray(new String[0]);
        for (String key : keyset) {
            if (key.endsWith(oldsuffix)) {
                String tip = tipTextMap.remove(key);
                key = key.substring(0, key.indexOf(oldsuffix)) + newsuffix;
                tip = tip.replaceAll(oldsuffix, newsuffix);
                tipTextMap.put(key, tip);
            }
        }

        // update partition name table
        determinePartitions();
    } // renamePartition

    /**
     * The partition context of an object, from the partition named in its ID, e.g.
     * {@code .c:dna}. An object without an ID, or with an ID that names no partition of this
     * document, gets a context for the partition its ID names, or the empty partition.
     * Use {@link #getContextFor(BEASTInterface, BEASTInterface)} when the owner of the input
     * can give the partition instead.
     */
    public PartitionContext getContextFor(BEASTInterface beastObject) {
        if (beastObject == null || beastObject.getID() == null) {
            return new PartitionContext("");
        }
        PartitionContext context = knownContextFor(beastObject);
        return context != null ? context : new PartitionContext(partitionNamedIn(beastObject.getID()));
    }

    /**
     * The partition context for a new value of an input of {@code owner}, e.g. a template
     * chosen in an input editor. Taken from the first of these that names a partition of
     * this document in its ID: the input's current value, the owner, or an object among the
     * owner's inputs (e.g. the tree of an MRCA prior {@code human-chimp.prior}). When the
     * owner's inputs name several partitions, the first in the order its inputs are declared
     * is used:
     * a new value has to go in one partition, and the owner itself does not say which. If none
     * does, as {@link #getContextFor(BEASTInterface)} of the value, or of the owner if the
     * value has no ID.
     *
     * @param value the input's current value; may be null or have no ID
     * @param owner the object the input belongs to; may be null or have no ID
     */
    public PartitionContext getContextFor(BEASTInterface value, BEASTInterface owner) {
        PartitionContext context = knownContextFor(value);
        if (context == null) {
            context = knownContextFor(owner);
        }
        if (context == null && owner != null) {
            // in the order the inputs are declared: listActiveBEASTObjects() goes through a
            // HashMap, which would make "first" depend on the input names' hash codes
            search:
            for (Input<?> input : owner.listInputs()) {
                Object v = input.get();
                for (Object o : v instanceof List<?> list ? list : java.util.Collections.singletonList(v)) {
                    context = o instanceof BEASTInterface b ? knownContextFor(b) : null;
                    if (context != null) {
                        break search;
                    }
                }
            }
        }
        if (context != null) {
            return context;
        }
        return getContextFor(value != null && value.getID() != null ? value : owner);
    }

    /** partition named in an ID, e.g. dna for {@code clockRate.c:dna} */
    private String partitionNamedIn(String id) {
        String partition = id.indexOf('.') >= 0 ? id.substring(id.indexOf('.') + 1) : "";
        return partition.indexOf(':') >= 0 ? parsePartition(id) : partition;
    }

    /** the context of the partition of this document named in the object's ID, or null */
    private PartitionContext knownContextFor(BEASTInterface beastObject) {
        if (beastObject == null || beastObject.getID() == null) {
            return null;
        }
        String id = beastObject.getID();
        String partition = id.indexOf('.') >= 0 ? id.substring(id.indexOf('.') + 1) : "";

        int partitionID = ALIGNMENT_PARTITION;
        if (partition.indexOf(':') >= 0) {
            char c = partition.charAt(0);
            switch (c) {
                case 's':
                    partitionID = SITEMODEL_PARTITION;
                    break;
                case 'c':
                    partitionID = CLOCKMODEL_PARTITION;
                    break;
                case 't':
                    partitionID = TREEMODEL_PARTITION;
                    break;
            }
            partition = parsePartition(id);
        }

        
        for (PartitionContext context : partitionNames) {
            switch (partitionID) {
                case ALIGNMENT_PARTITION:
                    if (context.partition.equals(partition)) {
                        return context;
                    }
                    break;
                case SITEMODEL_PARTITION:
                    if (context.siteModel.equals(partition)) {
                        return context;
                    }
                    break;
                case CLOCKMODEL_PARTITION:
                    if (context.clockModel.equals(partition)) {
                        return context;
                    }
                    break;
                case TREEMODEL_PARTITION:
                    if (context.tree.equals(partition)) {
                        return context;
                    }
                    break;
            }
        }
        return null;
    }


    // methods for dealing with linking
    public void determineLinks() {
        if (!allowLinking) {
            return;
        }
        linked.clear();
        for (BEASTInterface beastObject : posteriorPredecessors) {
            Map<String, Integer> outputIDs = new HashMap<>();
            for (Object output : beastObject.getOutputs()) {
                if (posteriorPredecessors.contains(output)) {
                    String id = ((BEASTInterface)output).getID();
                    if (id.indexOf('.') >= 0) {
                        id = id.substring(0, id.indexOf('.'));
                        if (outputIDs.containsKey(id)) {
                            outputIDs.put(id, outputIDs.get(id) + 1);
                        } else {
                            outputIDs.put(id, 1);
                        }
                    }
                }
            }
            for (Object output : beastObject.getOutputs()) {
                if (posteriorPredecessors.contains(output)) {
                    String id = ((BEASTInterface)output).getID();
                    if (id.indexOf('.') >= 0) {
                        id = id.substring(0, id.indexOf('.'));
                        if (outputIDs.get(id) > 1) {
                            addLink(beastObject, (BEASTInterface)output);
                        }
                    }
                }
            }
            // add parameters that have more than 1 outputs into susbtitution models
            if (beastObject instanceof RealScalarParam<?> || beastObject instanceof RealVectorParam<?>) {
                for (Object output : beastObject.getOutputs()) {
                    if (posteriorPredecessors.contains(output)) {
                        if (output instanceof SubstitutionModel) {
                            int nrOfSubstModelsInOutput = 0;
                            try {
                                for (Input<?> input : ((BEASTInterface)output).listInputs()) {
                                    if (input.get() != null && input.get().equals(beastObject)) {
                                        nrOfSubstModelsInOutput++;
                                    }
                                }
                            } catch (Exception e) {
                                // ignore
                            }
                            if (nrOfSubstModelsInOutput > 1) {
                                addLink(beastObject, (BEASTInterface)output);
                            }
                        }
                    }
                }
            }
        }

        hasLinkedAtLeastOnce = false;
        for (Input<?> input : linked) {
            if (input.getType().isAssignableFrom(StateNode.class)) {
                hasLinkedAtLeastOnce = true;
                break;
            }
        }
    }

    public void addLink(BEASTInterface from, BEASTInterface to) {
        try {
            for (Input<?> input : to.listInputs()) {
                if (input.get() instanceof BEASTInterface) {
                    if (input.get() == from) {
                        linked.add(input);
                        return;
                    }
                }
                // does it make sense to link list inputs?
//				if (input.get() instanceof List<?>) {
//					for (Object o : (List<?>) input.get()) {
//						if (o instanceof BEASTObject) {
//							if (o == from) {
//								addLink(input);
//								return;
//							}
//						}
//					}
//				}
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void addLink(Input<?> input) {
        linked.add(input);
        hasLinkedAtLeastOnce = true;
    }

    public void deLink(Input<?> input) {
        linked.remove(input);
    }

    public boolean isLinked(Input<?> input) {
        return linked.contains(input);
    }

    /**
     * return all RealParameters that have
     * the same ID in another partition, or
     * the same partition with the same substitution model as output
     *
     * @param beastObject
     * @return
     */
    public List<BEASTInterface> suggestedLinks(BEASTInterface beastObject) {
        String id = beastObject.getID();
        List<BEASTInterface> list = new ArrayList<>();
        String partitionID = null;
        if (id.indexOf('.') >= 0) {
            partitionID = id.substring(id.indexOf('.') + 1);
            id = id.substring(0, id.indexOf('.'));
        } else {
            return list;
        }
        for (BEASTInterface candidate : posteriorPredecessors) {
            String id2 = candidate.getID();
            if (id2.indexOf('.') >= 0) {
                String partitionID2 = id2.substring(id2.indexOf('.') + 1);
                id2 = id2.substring(0, id2.indexOf('.'));
                if (id2.equals(id)) {
                    list.add(candidate);
                }
                if (beastObject instanceof Parameter<?> &&
                        partitionID2.equals(partitionID) &&
                        candidate.getClass().equals(beastObject.getClass())) {
                    boolean dimensionMatches = true;
                    if (((Parameter<?>) beastObject).getDimension() != ((Parameter<?>) candidate).getDimension()) {
                        dimensionMatches = false;
                    }
                    // ensure they share an output
                    boolean foundCommonOutput = false;
                    for (Object out1 : beastObject.getOutputs()) {
                        for (Object out2 : candidate.getOutputs()) {
                            if (out1 == out2 && out1 instanceof SubstitutionModel) {
                                foundCommonOutput = true;
                                break;
                            }
                        }
                    }
                    if (dimensionMatches && foundCommonOutput) {
                        list.add(candidate);
                    }
                }
            }
        }
        list.remove(beastObject);
        return list;
    }

    public BEASTInterface getUnlinkCandidate(Input<?> input, BEASTInterface parent) {
        PartitionContext oldContext = getContextFor((BEASTInterface)input.get());
        PartitionContext newContext = getContextFor(parent);
        // getMCMC() unwraps a wrapper Runnable like PathSampler instead of throwing
        // ClassCastException on a plain (MCMC) mcmc.get() cast.
        BEASTInterface beastObject = deepCopyPlugin((BEASTInterface) input.get(), parent, getMCMC(), oldContext, newContext, this, null);
        return beastObject;
    }

    public void setBeauti(BeautiTabPane beauti) {
        this.beauti = beauti;
    }

    public Stage getFrame() {
    	if (beauti == null) {
    		return null;
    	}
        return beauti.frame;
    }

    @Override
    public void initAndValidate() {
    }

    /** create taxonset, one taxon for each sequence in the alignment
     * and assign taxonset to the alignment
     * **/
    static public void createTaxonSet(Alignment a, BeautiDoc doc) {
        List<String> taxaNames = a.getTaxaNames();
        TaxonSet taxonset = new TaxonSet();
        for (final String taxaName : taxaNames) {
            taxonset.taxonsetInput.get().add(doc.getTaxon(taxaName));
        }
        taxonset.setID("TaxonSet0." + a.getID());
        try {
            taxonset.initAndValidate();
        } catch (Exception e) {
            e.printStackTrace();
        }
        doc.registerPlugin(taxonset);
    }

    /** create Taxon with given name, reuse if a taxon
     *  with this name already exists
     **/
    public Taxon getTaxon(String taxaName) {
        if (taxaset.keySet().contains(taxaName)) {
            return taxaset.get(taxaName);
        } else {
            try {
                Taxon taxon = new Taxon(taxaName);
                registerPlugin(taxon);
                return taxon;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return null;
    }

    public void addMRCAPrior(MRCAPrior mrcaPrior) {
        Tree tree = (Tree) pluginmap.get("Tree.t:" + alignments.get(0).getID());

        // make sure we have the appropriate tree:
        if(alignments.size()>1 ){
            String testTaxon =  mrcaPrior.taxonsetInput.get().toString().split("\n")[1].trim();
            String[] taxaNames;// = tree.getTaxaNames();
            int index=-1;
            int j=0;
            while (index<0 && j++ < alignments.size()){
                tree = (Tree) pluginmap.get("Tree.t:" + alignments.get(j-1).getID());
                if (tree != null){
                    taxaNames = tree.getTaxaNames();
                    for (int i=0; i<taxaNames.length && index<0; i++)
                        if (testTaxon.equals(taxaNames[i])) index=i;
                }
            }
        }

        if (tree == null) {
            for (String key : pluginmap.keySet()) {
                if (key.startsWith("Tree.t:")) {
                    tree = (Tree) pluginmap.get(key);
                    break;
                }
            }
        }

        CompoundDistribution prior = (CompoundDistribution) pluginmap.get("prior");
        mrcaPrior.treeInput.setValue(tree, mrcaPrior);
        ScalarDistribution<?, ?> distr = mrcaPrior.distInput.get();

        TaxonSet t = mrcaPrior.taxonsetInput.get();
        if (taxaset.keySet().contains(t.getID())) {
            Log.warning.println("taxonset " + t.getID() + " already exists: MRCAPrior " + mrcaPrior.getID() + " can not be added");
        } else {
            taxaset.put(t.getID(), t);
            // ensure TaxonSets are not duplicated
            List<Taxon> taxa = t.taxonsetInput.get();
            for (int i = 0; i< taxa.size(); i++) {
                if (taxaset.containsKey(taxa.get(i).getID())) {
                    taxa.set(i, taxaset.get(taxa.get(i).getID()));
                } else {
                    taxaset.put(taxa.get(i).getID(), taxa.get(i));
                }
            }
            if (distr instanceof Normal && (Double.isInfinite(((Normal)distr).sdInput.get().get()))) {
                // it is a 'fixed' calibration, no need to add a distribution
            } else {
                prior.pDistributions.setValue(mrcaPrior, prior);
                connect(mrcaPrior, "tracelog", "log");
            }
        }
        if (t.taxonsetInput.get().size() == 1 && distr != null) {
            // only add operators if it is NOT a 'fixed' calibration
            if (!(distr instanceof Normal && (Double.isInfinite(((Normal)distr).sdInput.get().get())))) {
                TipDatesRandomWalker operator = new TipDatesRandomWalker();
                t.initAndValidate();
                operator.initByName("taxonset", t, "weight", 1.0, "tree", tree, "windowSize", 1.0);
                operator.setID("TipDatesRandomWalker." + t.getID());
                // getMCMC() unwraps a wrapper Runnable like PathSampler instead of throwing
                // ClassCastException on a plain (MCMC) mcmc.get() cast.
                MCMC mcmc = getMCMC();
                mcmc.operatorsInput.setValue(operator, mcmc);
            }
            // set up date trait
            double date = distr.getMean();
            TraitSet dateTrait = null;
            for (TraitSet ts : tree.m_traitList.get()) {
                if (ts.isDateTrait()) {
                    dateTrait = ts;
                }
            }
            if (dateTrait == null) {
                dateTrait = new TraitSet();
                dateTrait.setID("traitsetDate");
                registerPlugin(dateTrait);
                dateTrait.initByName("traitname", TraitSet.DATE_BACKWARD_TRAIT, "taxa", tree.getTaxonset(),
                        "value", t.taxonsetInput.get().get(0).getID() + "=" + date);
                tree.m_traitList.setValue(dateTrait, tree);
                tree.initAndValidate();
            } else {
                dateTrait.traitsInput.setValue(dateTrait.traitsInput.get() + ",\n" +
                                t.taxonsetInput.get().get(0).getID() + "=" + date
                        , dateTrait);
            }
            mrcaPrior.onlyUseTipsInput.setValue(true, mrcaPrior);
        }
    }


    private String namespace = "beastfx.app.beauti:beastfx.app.inputeditor:beast.pkgmgmt:beast.base.core:beast.base.inference:beast.base.evolution.branchratemodel:beast.base.evolution.speciation:beast.base.evolution.tree.coalescent:beast.base.util:beast.base.math:beast.evolution.nuc:beast.base.evolution.operator:beast.base.inference.operator:beast.base.evolution.sitemodel:beast.base.evolution.substitutionmodel:beast.base.evolution.likelihood:beast.evolution:beast.base.inference.distribution";

    public String getNamespace() {
		return namespace;
	}
} // class BeautiDoc



