package beast.base.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import beast.base.evolution.operator.kernel.BactrianOperatorSchedule;
import beast.base.inference.Logger;
import beast.base.inference.MCMC;
import beast.base.inference.OperatorSchedule;
import beast.base.util.Randomizer;

/**
 * The -operatorschedule option (#386): the class of the operator schedule of a run is named on the
 * command line, overriding the XML.
 */
class OperatorScheduleOptionTest {

    private static final File TEST_HKY = findTestHKY();

    private static File findTestHKY() {
        for (File d = new File(System.getProperty("user.dir")).getAbsoluteFile(); d != null; d = d.getParentFile()) {
            for (String rel : new String[] {"examples/testHKY.xml", "beast-base/examples/testHKY.xml"}) {
                File f = new File(d, rel);
                if (f.isFile()) {
                    return f;
                }
            }
        }
        throw new IllegalStateException("beast-base/examples/testHKY.xml not found above " + System.getProperty("user.dir"));
    }

    private static final String BACTRIAN = BactrianOperatorSchedule.class.getName();

    @TempDir
    Path dir;

    @AfterEach
    void reset() {
        System.clearProperty("file.name.prefix");
        Logger.FILE_MODE = Logger.LogFileMode.only_new;
    }

    /** testHKY with the given text inserted before the end of its run element */
    private MCMC parse(String insert, String runAttribute, String schedule) throws Exception {
        System.setProperty("file.name.prefix", dir + File.separator);
        Logger.FILE_MODE = Logger.LogFileMode.overwrite;
        Randomizer.setSeed(1);
        String xml = Files.readString(TEST_HKY.toPath());
        int end = xml.lastIndexOf("</run>");
        xml = xml.substring(0, end) + insert + xml.substring(end);
        if (runAttribute != null) {
            xml = xml.replaceFirst("<run ", "<run " + runAttribute + " ");
        }
        Path file = dir.resolve("testHKY.xml");
        Files.writeString(file, xml);
        XMLParser parser = new XMLParser();
        parser.setOperatorSchedule(schedule);
        return (MCMC) parser.parseFile(file.toFile());
    }

    private static Class<?> scheduleClass(MCMC mcmc) {
        return mcmc.operatorScheduleInput.get().getClass();
    }

    @Test
    void withoutTheOptionTheXMLDecides() throws Exception {
        assertSame(OperatorSchedule.class, scheduleClass(parse("", null, null)));
        assertSame(BactrianOperatorSchedule.class,
                scheduleClass(parse("<operatorschedule id='schedule' spec='" + BACTRIAN + "'/>", null, null)));
    }

    @Test
    void addsAScheduleWhenTheXMLHasNone() throws Exception {
        MCMC mcmc = parse("", null, BACTRIAN);
        assertSame(BactrianOperatorSchedule.class, scheduleClass(mcmc));
    }

    @Test
    void replacesTheScheduleInTheXMLAndKeepsItsId() throws Exception {
        MCMC mcmc = parse("<operatorschedule id='schedule' spec='OperatorSchedule' autoOptimizeDelay='7'/>", null, BACTRIAN);
        assertSame(BactrianOperatorSchedule.class, scheduleClass(mcmc));
        assertEquals("schedule", mcmc.operatorScheduleInput.get().getID());
        // attributes of the replaced element belong to the old class and are dropped
        assertEquals(mcmc.operatorScheduleInput.get().autoOptimizeDelayInput.defaultValue,
                mcmc.operatorScheduleInput.get().autoOptimizeDelayInput.get());
    }

    @Test
    void replacesAScheduleGivenByNameAttribute() throws Exception {
        MCMC mcmc = parse("<input name='operatorschedule' id='schedule' spec='OperatorSchedule'/>", null, BACTRIAN);
        assertSame(BactrianOperatorSchedule.class, scheduleClass(mcmc));
    }

    @Test
    void theClassNameIsResolvedThroughTheNamespaces() throws Exception {
        // testHKY lists beast.base.inference among its namespaces
        assertSame(OperatorSchedule.class,
                scheduleClass(parse("<operatorschedule spec='" + BACTRIAN + "'/>", null, "OperatorSchedule")));
    }

    @Test
    void anUnknownClassIsAParseError() {
        assertThrows(Exception.class, () -> parse("", null, "no.such.Schedule"));
    }
}
