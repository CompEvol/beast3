package beastfx.app.beauti;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import beast.base.core.BEASTInterface;
import beast.base.core.Input;
import beast.base.core.ProgramStatus;
import beast.base.evolution.alignment.Taxon;
import beast.base.evolution.alignment.TaxonSet;
import beast.base.evolution.tree.TraitSet;
import beast.base.evolution.tree.Tree;
import beast.base.evolution.tree.TreeDistribution;
import beast.base.inference.CompoundDistribution;
import beast.base.inference.Distribution;
import beast.base.inference.State;
import beast.base.inference.StateNode;
import beast.base.spec.evolution.tree.MRCAPrior;
import beast.pkgmgmt.PackageManager;
import beastfx.app.inputeditor.BEASTObjectPanel;
import beastfx.app.inputeditor.BeautiConfig;
import beastfx.app.inputeditor.BeautiDoc;
import beastfx.app.inputeditor.BeautiSubTemplate;
import beastfx.app.inputeditor.MRCAPriorInputEditor;
import beastfx.app.inputeditor.PriorEditorUtil;
import beast.base.parser.PartitionContext;
import beast.base.spec.inference.distribution.TensorDistribution;

/**
 * Applies a script of actions to a BEAUti document without showing BEAUti, and writes the
 * analysis file (issue #396).
 * <p>
 * A command does what a click does, through the same calls on the document that the window
 * makes, so the XML a script writes is the XML the window would write for the same choices.
 * The names in a script are BEAUti's own: template ids and input names.
 * <p>
 * A script is a list of commands, each ended by a semicolon. It is either a file of its own,
 * or a block {@code begin beauti; ... end;} in a NEXUS file. Text in square brackets is a
 * comment, as in NEXUS. A file named in a script is taken relative to the script's directory.
 *
 * <pre>
 * template Standard;                        the main template (optional, Standard by default)
 * import nexus FILE;                        also: import fasta nucleotide FILE; import fasta aminoacid FILE; import xml FILE;
 * load FILE;                                an analysis file written by BEAUti, in place of template and import
 * choose INPUT = TEMPLATE;                  pick a template for an input, as a drop-down does, in every partition
 * choose ID.INPUT = TEMPLATE;               the same for the input of one object
 * set ID.INPUT = VALUE;                     set a value, as a text field or a checkbox does; @ID refers to an object
 * estimate ID; fix ID;                      the estimate checkbox
 * treeprior TEMPLATE;                       the tree prior of every tree, as its drop-down in the Priors panel
 * prior ID = TEMPLATE INPUT=VALUE ...;      the prior of a parameter, as its drop-down in the Priors panel, and the
 *                                           values of the new distribution; also the distribution of an mrca prior
 * dates file=FILE;                          tip dates from a tab-delimited file: taxon, then date
 * dates after-last=CHAR;                    tip dates from the taxon names; also before-first=CHAR, regex=PATTERN
 *                                           options of dates: format=PATTERN (e.g. yyyy-M-dd), unit=year|month|day,
 *                                           direction=forward|backward (since some time in the past, or before the present)
 * link tree PARTITION PARTITION ...;        the partitions share the tree of the first, as the Link Trees button of the
 *                                           Partitions panel with those rows selected; also link site, link clock;
 *                                           with no partition named, all of them
 * unlink tree PARTITION ...;                each of the partitions has a tree of its own again; also unlink site,
 *                                           unlink clock; with no partition named, all of them
 * taxset NAME = TAXON TAXON ...;            a set of taxa
 * mrca NAME [tipsonly] [monophyletic];      a prior on the taxon set NAME, called NAME.prior; with tipsonly the
 *                                           dates of its tips are sampled. Its distribution: choose NAME.prior.distr = ...
 * mrca NAME ... kind='KIND';                the same with the kind of prior that a package adds to the + button of the
 *                                           Priors panel, by its name in the dialog of that button, as
 *                                           kind='Sampled Ancestors MRCA prior'; without kind, 'MRCA prior'
 * describe;                                 list what can be chosen and what is estimated
 * save FILE;                                write the analysis file
 * </pre>
 *
 * An ID may be given without its partition (clockRate for clockRate.c:dna), and then stands
 * for that object in every partition.
 */
public class BeautiScript {

    /** A problem with a command of a script: the message starts with the line of the command. */
    public static class ScriptException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final int line;

        public ScriptException(int line, String message, Throwable cause) {
            super("line " + line + ": " + message, cause);
            this.line = line;
        }
    }

    /** One command: the line it starts on, and its words; "=" is a word of its own. */
    public record Command(int line, List<String> words) {
        public String name() {
            return words.get(0).toLowerCase();
        }
    }

    private static final Pattern BLOCK = Pattern.compile("(?is)\\bbegin\\s+beauti\\s*;(.*?)\\bend(block)?\\s*;");

    private final PrintStream out;
    private File dir = new File(".");
    private BeautiDoc doc;
    private String template;
    private final List<String> imports = new ArrayList<>();

    public BeautiScript() {
        this(System.out);
    }

    /** @param out where describe writes */
    public BeautiScript(PrintStream out) {
        this.out = out;
    }

    /** @return the document, once a command has needed it */
    public BeautiDoc getDoc() {
        return doc;
    }

    /** Runs the script in a file. A file named in the script is relative to the directory of that file. */
    public void run(File script) throws IOException {
        dir = script.getAbsoluteFile().getParentFile();
        run(Files.readString(script.toPath(), StandardCharsets.UTF_8));
    }

    /** Runs a script. */
    public void run(String text) {
        for (Command command : parse(text)) {
            try {
                apply(command);
            } catch (ScriptException e) {
                throw e;
            } catch (Exception e) {
                throw new ScriptException(command.line, command.name() + ": " + (e.getMessage() != null ? e.getMessage() : e.toString()), e);
            }
        }
    }

    /**
     * Splits a script into commands. If the text is a NEXUS file, only its beauti blocks are
     * read; otherwise the whole text is the script.
     */
    public static List<Command> parse(String text) {
        List<Command> commands = new ArrayList<>();
        if (text.stripLeading().regionMatches(true, 0, "#NEXUS", 0, 6)) {
            Matcher matcher = BLOCK.matcher(text);
            boolean found = false;
            while (matcher.find()) {
                found = true;
                parse(text, matcher.start(1), matcher.end(1), commands);
            }
            if (!found) {
                throw new ScriptException(1, "a NEXUS file with no block 'begin beauti; ... end;'", null);
            }
        } else {
            parse(text, 0, text.length(), commands);
        }
        return commands;
    }

    private static void parse(String text, int from, int to, List<Command> commands) {
        int line = 1;
        for (int i = 0; i < from; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean quoted = false;      // the current word had a quoted part, so it counts even when empty
        int start = line;
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                line++;
            }
            if (c == '[') {
                // a comment, to the matching bracket
                int open = line;
                i++;
                while (i < to && text.charAt(i) != ']') {
                    if (text.charAt(i) == '\n') {
                        line++;
                    }
                    i++;
                }
                if (i >= to) {
                    throw new ScriptException(open, "a comment that is not closed with ]", null);
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                int open = line;
                quoted = true;
                i++;
                while (i < to && text.charAt(i) != c) {
                    if (text.charAt(i) == '\n') {
                        line++;
                    }
                    word.append(text.charAt(i));
                    i++;
                }
                if (i >= to) {
                    throw new ScriptException(open, "a quote that is not closed", null);
                }
                continue;
            }
            boolean space = Character.isWhitespace(c);
            if (space || c == ';' || c == '=') {
                if (word.length() > 0 || quoted) {
                    words.add(word.toString());
                    word.setLength(0);
                    quoted = false;
                }
                if (c == '=') {
                    words.add("=");
                } else if (c == ';') {
                    if (!words.isEmpty()) {
                        commands.add(new Command(start, words));
                        words = new ArrayList<>();
                    }
                }
                continue;
            }
            if (words.isEmpty() && word.length() == 0 && !quoted) {
                start = line;
            }
            word.append(c);
        }
        if (word.length() > 0 || quoted) {
            words.add(word.toString());
        }
        if (!words.isEmpty()) {
            throw new ScriptException(start, "the command '" + words.get(0) + "' is not ended with ;", null);
        }
    }

    private void apply(Command command) throws Exception {
        List<String> w = command.words;
        switch (command.name()) {
            case "template" -> {
                need(command, doc == null, "template comes before the commands that change the analysis");
                need(command, w.size() == 2, "expected: template NAME");
                template = w.get(1).toLowerCase().endsWith(".xml") ? w.get(1) : w.get(1) + ".xml";
            }
            case "import" -> {
                need(command, doc == null, "import comes before the commands that change the analysis");
                String kind = w.size() > 1 ? w.get(1).toLowerCase() : "";
                if (kind.equals("nexus") && w.size() == 3) {
                    imports.add("-nex");
                } else if (kind.equals("xml") && w.size() == 3) {
                    imports.add("-xmldata");
                } else if (kind.equals("fasta") && w.size() == 4 && w.get(2).equalsIgnoreCase("nucleotide")) {
                    imports.add("-fasta_nucleotide");
                } else if (kind.equals("fasta") && w.size() == 4 && w.get(2).equalsIgnoreCase("aminoacid")) {
                    imports.add("-fasta_aminoacid");
                } else {
                    throw new ScriptException(command.line, "expected: import nexus FILE, import xml FILE, "
                            + "import fasta nucleotide FILE or import fasta aminoacid FILE", null);
                }
                imports.add(existing(command, w.get(w.size() - 1)).getPath());
            }
            case "load" -> {
                need(command, doc == null && imports.isEmpty() && template == null,
                        "load comes first, and replaces template and import");
                need(command, w.size() == 2, "expected: load FILE");
                open(new String[] {"-xml", existing(command, w.get(1)).getPath(), "-exitaction", "usexml"});
            }
            case "choose" -> {
                need(command, w.size() == 4 && w.get(2).equals("="), "expected: choose INPUT = TEMPLATE, or choose ID.INPUT = TEMPLATE");
                open(command);
                choose(command, w.get(1), w.get(3));
            }
            case "set" -> {
                need(command, w.size() >= 4 && w.get(2).equals("="), "expected: set ID.INPUT = VALUE");
                open(command);
                set(command, w.get(1), String.join(" ", w.subList(3, w.size())));
            }
            case "estimate", "fix" -> {
                need(command, w.size() >= 2, "expected: " + command.name() + " ID");
                open(command);
                for (String name : w.subList(1, w.size())) {
                    estimate(command, name, command.name().equals("estimate"));
                }
            }
            case "treeprior" -> {
                need(command, w.size() == 2, "expected: treeprior TEMPLATE");
                open(command);
                treePrior(command, w.get(1));
            }
            case "prior" -> {
                need(command, w.size() >= 4 && w.get(2).equals("="), "expected: prior ID = TEMPLATE INPUT=VALUE ...");
                open(command);
                prior(command, w.get(1), w.get(3), options(command, 4));
            }
            case "dates" -> {
                open(command);
                dates(command, options(command, 1, "file", "after-last", "before-first", "regex", "format", "unit", "direction"));
            }
            case "link", "unlink" -> {
                need(command, w.size() >= 2, "expected: " + command.name() + " site|clock|tree PARTITION PARTITION ...");
                open(command);
                link(command, w.get(1), w.subList(2, w.size()), command.name().equals("link"));
            }
            case "taxset" -> {
                need(command, w.size() >= 4 && w.get(2).equals("="), "expected: taxset NAME = TAXON TAXON ...");
                open(command);
                taxset(command, w.get(1), w.subList(3, w.size()));
            }
            case "mrca" -> {
                String expected = "expected: mrca NAME [tipsonly] [monophyletic] [kind=KIND]";
                need(command, w.size() >= 2, expected);
                open(command);
                boolean tipsOnly = false, monophyletic = false;
                String kind = null;
                for (int i = 2; i < w.size(); i++) {
                    String flag = w.get(i);
                    if (flag.equalsIgnoreCase("tipsonly")) {
                        tipsOnly = true;
                    } else if (flag.equalsIgnoreCase("monophyletic")) {
                        monophyletic = true;
                    } else if (flag.equalsIgnoreCase("kind") && i + 2 < w.size() && w.get(i + 1).equals("=")) {
                        kind = w.get(i + 2);
                        i += 2;
                    } else {
                        throw new ScriptException(command.line, expected, null);
                    }
                }
                mrca(command, w.get(1), tipsOnly, monophyletic, kind);
            }
            case "describe" -> {
                need(command, w.size() == 1, "expected: describe");
                open(command);
                describe();
            }
            case "save" -> {
                need(command, w.size() == 2, "expected: save FILE");
                open(command);
                doc.scrubAll(true, false);
                doc.save(file(w.get(1)));
            }
            default -> throw new ScriptException(command.line, "unknown command '" + w.get(0) + "'; the commands are: "
                    + "template, import, load, choose, set, estimate, fix, treeprior, prior, dates, link, unlink, taxset, mrca, describe, save", null);
        }
    }

    /**
     * Links the site models, the clock models or the trees of partitions, or gives each its own again, through
     * the call on the document that the Link and Unlink buttons of the Partitions panel make.
     */
    private void link(Command command, String kind, List<String> names, boolean link) {
        int type = switch (kind.toLowerCase()) {
            case "site", "sitemodel" -> BeautiDoc.SITEMODEL_PARTITION;
            case "clock", "clockmodel" -> BeautiDoc.CLOCKMODEL_PARTITION;
            case "tree" -> BeautiDoc.TREEMODEL_PARTITION;
            default -> throw new ScriptException(command.line, "expected: " + command.name()
                    + " site|clock|tree PARTITION PARTITION ..., not '" + kind + "'", null);
        };
        List<String> partitions = new ArrayList<>();
        for (PartitionContext context : doc.partitionNames) {
            partitions.add(context.partition);
        }
        List<Integer> rows = new ArrayList<>();
        for (String name : names.isEmpty() ? partitions : names) {
            int row = partitions.indexOf(name);
            if (row < 0) {
                throw new ScriptException(command.line, "no partition '" + name + "'; the partitions are: "
                        + String.join(", ", partitions), null);
            }
            if (!rows.contains(row)) {
                rows.add(row);
            }
        }
        if (link && rows.size() < 2) {
            throw new ScriptException(command.line, "link needs two partitions or more", null);
        }
        for (int i = link ? 1 : 0; i < rows.size(); i++) {
            int row = rows.get(i);
            // the model of the first partition named, or the model of the name of the partition itself
            String name = link ? modelName(doc.partitionNames.get(rows.get(0)), type) : partitions.get(row);
            if (!name.equals(modelName(doc.partitionNames.get(row), type))) {
                doc.setPartitionModel(type, row, name);
            }
        }
        MRCAPriorInputEditor.customConnector(doc);
    }

    private static String modelName(PartitionContext context, int type) {
        return type == BeautiDoc.SITEMODEL_PARTITION ? context.siteModel
                : type == BeautiDoc.CLOCKMODEL_PARTITION ? context.clockModel : context.tree;
    }

    /**
     * The kind of prior of the + button of the Priors panel with this name in its dialog: the providers are those
     * the panel finds (PriorListInputEditor). Without a name, the MRCA prior of BEAUti.
     */
    private PriorProvider priorProvider(Command command, String kind) {
        if (kind == null) {
            return new MRCAPriorProvider();
        }
        List<String> kinds = new ArrayList<>();
        PriorProvider found = null;
        for (String className : new TreeSet<>(beastfx.app.util.Utils.loadService(PriorProvider.class))) {
            try {
                PriorProvider provider = (PriorProvider) beast.pkgmgmt.BEASTClassLoader.forName(className)
                        .getDeclaredConstructor().newInstance();
                kinds.add(provider.getDescription());
                if (provider.getDescription().equalsIgnoreCase(kind)) {
                    found = provider;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // a provider that cannot be made is not offered
            }
        }
        if (found == null) {
            throw new ScriptException(command.line, "no kind of prior '" + kind + "'; the kinds are: " + String.join(", ", kinds), null);
        }
        return found;
    }

    private static void need(Command command, boolean condition, String message) {
        if (!condition) {
            throw new ScriptException(command.line, message, null);
        }
    }

    private File file(String name) {
        File file = new File(name);
        return file.isAbsolute() ? file : new File(dir, name);
    }

    private File existing(Command command, String name) {
        File file = file(name);
        need(command, file.isFile(), "there is no file " + file.getPath());
        return file;
    }

    /** Makes the document from the template and the imported alignments, when the first command needs it. */
    private void open(Command command) throws Exception {
        if (doc != null) {
            return;
        }
        need(command, !imports.isEmpty(), "nothing is imported yet: import an alignment, or load an analysis file, first");
        List<String> args = new ArrayList<>();
        if (template != null) {
            args.add("-template");
            args.add(template);
        }
        args.addAll(imports);
        args.add("-exitaction");
        args.add("usetemplate");
        open(args.toArray(new String[0]));
    }

    private void open(String[] args) throws Exception {
        BeautiDoc d = new BeautiDoc();
        d.beautiConfig = new BeautiConfig();
        d.beautiConfig.initAndValidate();
        d.parseArgs(args);
        d.scrubAll(true, false);
        doc = d;
    }

    /** @return the objects of the analysis: those the run reaches through its inputs */
    private List<BEASTInterface> reachable() {
        Set<BEASTInterface> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<BEASTInterface> list = new ArrayList<>();
        collect(doc.mcmc.get(), seen, list);
        return list;
    }

    private static void collect(BEASTInterface object, Set<BEASTInterface> seen, List<BEASTInterface> list) {
        if (object == null || !seen.add(object)) {
            return;
        }
        list.add(object);
        for (BEASTInterface child : object.listActiveBEASTObjects()) {
            collect(child, seen, list);
        }
    }

    private static Input<?> input(BEASTInterface object, String name) {
        for (Input<?> input : object.listInputs()) {
            if (input.getName().equals(name)) {
                return input;
            }
        }
        return null;
    }

    /** @return true if the id is the name, or the name followed by a partition, as in clockRate.c:dna */
    private static boolean named(String id, String name) {
        if (id == null) {
            return false;
        }
        if (id.equals(name)) {
            return true;
        }
        return id.startsWith(name + ".") && id.length() > name.length() + 2 && id.charAt(name.length() + 2) == ':';
    }

    /** @return the objects with this id, or with this name in some partition; those of the analysis if there are any */
    private List<BEASTInterface> objects(String name) {
        List<BEASTInterface> found = new ArrayList<>();
        for (BEASTInterface object : reachable()) {
            if (named(object.getID(), name)) {
                found.add(object);
            }
        }
        if (found.isEmpty()) {
            // an object the template made that the analysis does not use at present
            for (String id : new TreeSet<>(doc.pluginmap.keySet())) {
                if (named(id, name)) {
                    found.add(doc.pluginmap.get(id));
                }
            }
        }
        return found;
    }

    /** One input of one object. */
    private record Target(BEASTInterface object, Input<?> input) {
    }

    /** @return the inputs meant by ID.INPUT, splitting at the dot that gives an object and one of its inputs */
    private List<Target> targets(String text) {
        List<Target> targets = new ArrayList<>();
        for (int dot = text.lastIndexOf('.'); dot > 0 && targets.isEmpty(); dot = text.lastIndexOf('.', dot - 1)) {
            for (BEASTInterface object : objects(text.substring(0, dot))) {
                Input<?> input = input(object, text.substring(dot + 1));
                if (input != null) {
                    targets.add(new Target(object, input));
                }
            }
        }
        return targets;
    }

    /**
     * @return true if the value of the input was made by one of the templates available for it, so that
     *         the input is a choice between templates, as a drop-down in BEAUti is
     */
    private boolean isChoice(BEASTInterface object, Input<?> input) {
        if (!(input.get() instanceof BEASTInterface value)) {
            return false;
        }
        try {
            for (BeautiSubTemplate t : doc.getInputEditorFactory().getAvailableTemplates(input, object, null, doc)) {
                if (t._class == value.getClass()) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            // no templates can be found for this input
        }
        return false;
    }

    private void choose(Command command, String where, String templateName) {
        List<Target> targets = targets(where);
        if (targets.isEmpty()) {
            // an input name alone: that input wherever the analysis has it
            for (BEASTInterface object : reachable()) {
                Input<?> input = input(object, where);
                if (input != null && isChoice(object, input)) {
                    targets.add(new Target(object, input));
                }
            }
        }
        need(command, !targets.isEmpty(), "nothing to choose for '" + where + "': it is not an input of the analysis for which "
                + "there are templates, nor ID.INPUT of an object of the analysis (describe lists them)");
        for (Target target : targets) {
            List<BeautiSubTemplate> available = doc.getInputEditorFactory().getAvailableTemplates(target.input, target.object, null, doc);
            BeautiSubTemplate chosen = null;
            Set<String> names = new TreeSet<>();
            for (BeautiSubTemplate t : available) {
                names.add(t.getID());
                if (t.getID().equalsIgnoreCase(templateName)) {
                    chosen = t;
                }
            }
            need(command, chosen != null, "no template '" + templateName + "' for " + target.object.getID() + "." + target.input.getName()
                    + "; available: " + String.join(", ", names));
            need(command, !(target.input.get() instanceof List), target.object.getID() + "." + target.input.getName()
                    + " takes a list of values, which choose cannot change yet");
            BEASTInterface old = (BEASTInterface) target.input.get();
            chosen.createSubNet(doc.getContextFor(old, target.object), target.object, target.input, true);
        }
        doc.scrubAll(true, false);
    }

    private void set(Command command, String where, String value) {
        List<Target> targets = targets(where);
        need(command, !targets.isEmpty(), "'" + where + "' is not ID.INPUT of an object of the analysis (describe lists them)");
        for (Target target : targets) {
            Object v = value;
            if (value.startsWith("@")) {
                v = doc.pluginmap.get(value.substring(1));
                need(command, v != null, "there is no object with id " + value.substring(1));
            }
            target.input.setValue(v, target.object);
            if (target.object instanceof StateNode) {
                // a parameter takes its value when it is initialised
                target.object.initAndValidate();
            } else {
                target.object.validateInputs();
            }
        }
        doc.scrubAll(true, false);
    }

    /** @return the options NAME = VALUE of a command from the given word on; a name not in the list is an error */
    private static java.util.Map<String, String> options(Command command, int from, String... names) {
        List<String> w = command.words;
        java.util.Map<String, String> options = new java.util.LinkedHashMap<>();
        for (int i = from; i < w.size(); i += 3) {
            need(command, i + 2 < w.size() && w.get(i + 1).equals("="), "expected NAME=VALUE after '" + w.get(i) + "'");
            String name = names.length == 0 ? w.get(i) : w.get(i).toLowerCase();
            need(command, names.length == 0 || List.of(names).contains(name), "unknown option '" + w.get(i) + "'; the options are: " + String.join(", ", names));
            options.put(name, w.get(i + 2));
        }
        return options;
    }

    /** @return the trees of the analysis: those in the state */
    private List<Tree> trees() {
        List<Tree> trees = new ArrayList<>();
        if (doc.pluginmap.get("state") instanceof State state) {
            for (StateNode node : state.stateNodeInput.get()) {
                if (node instanceof Tree tree) {
                    trees.add(tree);
                }
            }
        }
        return trees;
    }

    /**
     * The drop-down of the distribution of a prior in the Priors panel: of the prior on a parameter
     * (ScalarDistributionInputEditor), or of an MRCA prior (MRCAPriorInputEditor). Then the values of the new
     * distribution, as its text fields.
     */
    private void prior(Command command, String name, String templateName, java.util.Map<String, String> values) {
        need(command, doc.pluginmap.get("prior") instanceof CompoundDistribution, "the analysis has no prior");
        CompoundDistribution all = (CompoundDistribution) doc.pluginmap.get("prior");
        List<Distribution> list = all.pDistributions.get();
        List<BEASTInterface> changed = new ArrayList<>();
        for (int item = 0; item < list.size(); item++) {
            Distribution d = list.get(item);
            BEASTInterface owner;
            Input<?> input;
            if (d instanceof MRCAPrior mrca && (named(d.getID(), name) || d.getID().equals(name + ".prior"))) {
                owner = mrca;
                input = mrca.distInput;
            } else if (d instanceof TensorDistribution<?, ?> t && (named(d.getID(), name)
                    || t.paramInput.get() instanceof BEASTInterface param && named(param.getID(), name))) {
                owner = all;
                input = all.pDistributions;
            } else {
                continue;
            }
            BeautiSubTemplate chosen = null;
            Set<String> names = new TreeSet<>();
            for (BeautiSubTemplate t : doc.getInputEditorFactory().getAvailableTemplates(input, owner, null, doc)) {
                if (t._class == null || !TensorDistribution.class.isAssignableFrom(t._class)) {
                    // a tree prior, say: not a distribution of a parameter or of a date
                    continue;
                }
                names.add(t.getID());
                if (chosen == null && t.getID().equalsIgnoreCase(templateName)) {
                    chosen = t;
                }
            }
            need(command, chosen != null, "no template '" + templateName + "' for the prior of " + name + "; available: " + String.join(", ", names));
            if (d instanceof MRCAPrior mrca) {
                changed.add(chosen.createSubNet(new PartitionContext(""), mrca, mrca.distInput, true));
            } else {
                changed.add(PriorEditorUtil.replacePrior(doc, chosen, doc.getContextFor(d), list, item));
            }
        }
        need(command, !changed.isEmpty(), "there is no prior on '" + name + "' (the parameter, or the id of the prior)");
        for (BEASTInterface distribution : changed) {
            for (java.util.Map.Entry<String, String> value : values.entrySet()) {
                Input<?> input = input(distribution, value.getKey());
                need(command, input != null, distribution.getID() + " has no input '" + value.getKey() + "'");
                if (input.get() instanceof BEASTInterface parameter && input(parameter, "value") != null) {
                    // a fixed parameter of the distribution takes its value when it is initialised
                    input(parameter, "value").setValue(value.getValue(), parameter);
                    parameter.initAndValidate();
                } else {
                    input.setValue(value.getValue(), distribution);
                }
            }
            distribution.validateInputs();
        }
        doc.scrubAll(true, false);
    }

    /** The drop-down of a tree prior in the Priors panel (TreeDistributionInputEditor), for every tree. */
    private void treePrior(Command command, String templateName) {
        need(command, doc.pluginmap.get("prior") instanceof CompoundDistribution, "the analysis has no prior");
        CompoundDistribution prior = (CompoundDistribution) doc.pluginmap.get("prior");
        @SuppressWarnings({"unchecked", "rawtypes"})
        List<BEASTInterface> list = (List) prior.pDistributions.get();
        int changed = 0;
        for (int item = 0; item < list.size(); item++) {
            if (!(list.get(item) instanceof TreeDistribution)) {
                continue;
            }
            BeautiSubTemplate chosen = null;
            Set<String> names = new TreeSet<>();
            for (BeautiSubTemplate t : doc.getInputEditorFactory().getAvailableTemplates(prior.pDistributions, prior, null, doc)) {
                if (TreeDistribution.class.isAssignableFrom(t._class)) {
                    names.add(t.getID());
                    if (t.getID().equalsIgnoreCase(templateName)) {
                        chosen = t;
                    }
                }
            }
            need(command, chosen != null, "no tree prior '" + templateName + "'; available: " + String.join(", ", names));
            chosen.createSubNet(doc.getContextFor(list.get(item)), list, item, true);
            changed++;
        }
        need(command, changed > 0, "the analysis has no tree prior to change");
        doc.scrubAll(true, false);
    }

    /**
     * The Tip Dates panel (TipDatesInputEditor): the Use tip dates checkbox, the units and direction, the
     * date format, and the dates as its guess dialog sets them from a file or from the taxon names.
     */
    private void dates(Command command, java.util.Map<String, String> options) throws IOException {
        int sources = 0;
        for (String source : new String[] {"file", "after-last", "before-first", "regex"}) {
            sources += options.containsKey(source) ? 1 : 0;
        }
        need(command, sources == 1, "expected one of: dates file=FILE, dates after-last=CHAR, dates before-first=CHAR, dates regex=PATTERN");
        String traitName = TraitSet.DATE_FORWARD_TRAIT;
        if (options.containsKey("direction")) {
            String direction = options.get("direction").toLowerCase();
            need(command, direction.equals("forward") || direction.equals("backward"), "direction is forward or backward");
            traitName = direction.equals("forward") ? TraitSet.DATE_FORWARD_TRAIT : TraitSet.DATE_BACKWARD_TRAIT;
        }
        TraitSet.Units units = null;
        if (options.containsKey("unit")) {
            for (TraitSet.Units u : TraitSet.Units.values()) {
                if (u.toString().equalsIgnoreCase(options.get("unit"))) {
                    units = u;
                }
            }
            need(command, units != null, "unit is year, month or day");
        }
        java.util.Map<String, String> fromFile = null;
        Pattern pattern = null;
        if (options.containsKey("file")) {
            // tab-delimited, the taxon then its date; lines for other names (a header, say) are not used
            fromFile = new java.util.HashMap<>();
            for (String line : Files.readAllLines(existing(command, options.get("file")).toPath(), StandardCharsets.UTF_8)) {
                String[] columns = line.trim().split("\t");
                if (columns.length >= 2) {
                    fromFile.put(columns[0], columns[1].trim());
                }
            }
        } else if (options.containsKey("after-last")) {
            pattern = Pattern.compile("^.*" + Pattern.quote(options.get("after-last")) + "(.*)$");
        } else if (options.containsKey("before-first")) {
            pattern = Pattern.compile("^(.*?)" + Pattern.quote(options.get("before-first")) + ".*$");
        } else {
            pattern = Pattern.compile(options.get("regex"));
        }
        List<Tree> trees = trees();
        need(command, !trees.isEmpty(), "the analysis has no tree");
        for (Tree tree : trees) {
            TraitSet traitSet = tree.getDateTrait();
            if (traitSet == null) {
                traitSet = new TraitSet();
                traitSet.initByName("traitname", traitName, "taxa", tree.getTaxonset(), "value", "");
                traitSet.setID("dateTrait.t:" + BeautiDoc.parsePartition(tree.getID()));
            }
            StringBuilder value = new StringBuilder();
            for (String taxon : traitSet.taxaInput.get().asStringList()) {
                String date;
                if (fromFile != null) {
                    date = fromFile.get(taxon);
                    need(command, date != null, "no date for taxon " + taxon + " in " + options.get("file"));
                } else {
                    Matcher m = pattern.matcher(taxon);
                    need(command, m.matches() && m.groupCount() >= 1 && !m.group(1).isEmpty(), "no date found in the taxon name " + taxon);
                    date = m.group(1);
                }
                value.append(value.length() > 0 ? "," : "").append(taxon).append("=").append(date);
            }
            traitSet.traitNameInput.setValue(traitName, traitSet);
            if (units != null) {
                traitSet.unitsInput.setValue(units, traitSet);
            }
            traitSet.dateTimeFormatInput.setValue(options.get("format"), traitSet);
            traitSet.traitsInput.setValue(value.toString(), traitSet);
            traitSet.initAndValidate();
            tree.setDateTrait(traitSet);
        }
        doc.scrubAll(true, false);
    }

    private void taxset(Command command, String name, List<String> taxa) {
        need(command, !doc.pluginmap.containsKey(name), "there is already an object with id " + name);
        Set<String> known = new TreeSet<>();
        for (Tree tree : trees()) {
            known.addAll(tree.getTaxonset().asStringList());
        }
        TaxonSet taxonSet = new TaxonSet();
        taxonSet.setID(name);
        for (String taxon : taxa) {
            need(command, known.contains(taxon), "there is no taxon " + taxon);
            Taxon t = doc.getTaxon(taxon);
            taxonSet.taxonsetInput.setValue(t, taxonSet);
        }
        taxonSet.initAndValidate();
        BEASTObjectPanel.addPluginToMap(taxonSet, doc);
    }

    /**
     * The + button of the Priors panel with an MRCA prior (MRCAPriorProvider), and its tips-only and
     * monophyletic checkboxes (MRCAPriorInputEditor).
     */
    private void mrca(Command command, String name, boolean tipsOnly, boolean monophyletic, String kind) {
        PriorProvider provider = priorProvider(command, kind);
        need(command, doc.pluginmap.get(name) instanceof TaxonSet, "there is no taxon set " + name + ": make it with taxset");
        need(command, !doc.pluginmap.containsKey(name + ".prior"), "there is already a prior " + name + ".prior");
        need(command, doc.pluginmap.get("prior") instanceof CompoundDistribution, "the analysis has no prior");
        TaxonSet taxonSet = (TaxonSet) doc.pluginmap.get(name);
        Tree tree = null;
        for (Tree t : trees()) {
            if (t.getTaxonset().asStringList().containsAll(taxonSet.asStringList())) {
                tree = t;
                break;
            }
        }
        need(command, tree != null, "no tree has all the taxa of " + name);
        List<Object> args = new ArrayList<>();
        args.add(taxonSet);
        args.add(null);
        args.add(BeautiDoc.parsePartition(tree.getID()));
        List<Distribution> made = provider.createDistribution(doc, args);
        need(command, made != null && made.size() == 1 && made.get(0) instanceof MRCAPrior,
                "the kind '" + provider.getDescription() + "' did not make a prior on a taxon set");
        MRCAPrior prior = (MRCAPrior) made.get(0);
        prior.isMonophyleticInput.setValue(monophyletic, prior);
        prior.onlyUseTipsInput.setValue(tipsOnly, prior);
        CompoundDistribution all = (CompoundDistribution) doc.pluginmap.get("prior");
        all.pDistributions.setValue(prior, all);
        BEASTObjectPanel.addPluginToMap(prior, doc);
        if (tipsOnly) {
            // what the tips-only checkbox of the editor of this kind of prior does
            provider.setTipsOnly(prior, true, doc);
            for (BEASTInterface o : taxonSet.getOutputs()) {
                if (o instanceof beast.base.evolution.operator.TipDatesRandomWalker) {
                    BEASTObjectPanel.addPluginToMap(o, doc);
                }
            }
        }
        doc.scrubAll(true, false);
    }

    private void estimate(Command command, String name, boolean estimate) {
        List<Target> targets = new ArrayList<>();
        for (BEASTInterface object : objects(name)) {
            Input<?> input = input(object, "estimate");
            if (input != null) {
                targets.add(new Target(object, input));
            }
        }
        need(command, !targets.isEmpty(), "there is no object '" + name + "' that can be estimated (describe lists them)");
        for (Target target : targets) {
            target.input.setValue(estimate, target.object);
        }
        doc.scrubAll(true, false);
        for (Target target : targets) {
            if (!Boolean.valueOf(estimate).equals(target.input.get())) {
                // BEAUti decides which clock rates are estimated unless told not to (Mode, Automatic set clock rate)
                doc.autoSetClockRate = false;
                for (Target t : targets) {
                    t.input.setValue(estimate, t.object);
                }
                doc.scrubAll(true, false);
                break;
            }
        }
        for (Target target : targets) {
            need(command, Boolean.valueOf(estimate).equals(target.input.get()),
                    target.object.getID() + " cannot be " + (estimate ? "estimated" : "fixed") + " in this analysis");
        }
    }

    private void describe() {
        out.println("Partitions: " + doc.getPartitions("Partitions").stream().map(BEASTInterface::getID).toList());
        out.println("Choices (choose ID.INPUT = TEMPLATE):");
        List<BEASTInterface> objects = reachable();
        for (BEASTInterface object : objects) {
            if (object.getID() == null) {
                continue;
            }
            for (Input<?> input : object.listInputs()) {
                if (!isChoice(object, input)) {
                    continue;
                }
                List<BeautiSubTemplate> available = doc.getInputEditorFactory().getAvailableTemplates(input, object, null, doc);
                Set<String> names = new TreeSet<>();
                for (BeautiSubTemplate t : available) {
                    names.add(t.getID());
                }
                BEASTInterface value = (BEASTInterface) input.get();
                out.println("  " + object.getID() + "." + input.getName() + " = " + value.getID()
                        + "   one of: " + String.join(", ", names));
            }
        }
        out.println("Parameters (estimate ID; fix ID; set ID.value = VALUE):");
        for (BEASTInterface object : objects) {
            Input<?> input = object.getID() == null ? null : input(object, "estimate");
            if (input != null) {
                out.println("  " + object.getID() + "   " + (Boolean.TRUE.equals(input.get()) ? "estimated" : "fixed"));
            }
        }
    }

    /**
     * @return the script file among the arguments of BEAUti: the one after -script, or the only argument; null
     *         if there is none or there is an argument that a script run does not take. -capture, which the
     *         Mac application always passes, is for the window and is ignored.
     */
    public static String scriptArgument(String[] args) {
        String script = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-script") && i + 1 < args.length && script == null) {
                script = args[++i];
            } else if (args[i].equals("-capture")) {
                continue;
            } else if (!args[i].startsWith("-") && script == null) {
                script = args[i];
            } else {
                return null;
            }
        }
        return script;
    }

    /** Runs the script named after -script, or as the only argument, and exits: 0 if all went well, 1 otherwise. */
    public static void main(String[] args) {
        ProgramStatus.name = "BEAUti";
        String script = scriptArgument(args);
        if (script == null) {
            System.err.println("Usage: beauti -script FILE");
            System.exit(1);
        }
        try {
            PackageManager.loadExternalJars();
            new BeautiScript().run(new File(script));
        } catch (ScriptException e) {
            System.err.println(script + ", " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            e.printStackTrace();
            System.err.println(script + ": " + e);
            System.exit(1);
        }
        System.exit(0);
    }
}
