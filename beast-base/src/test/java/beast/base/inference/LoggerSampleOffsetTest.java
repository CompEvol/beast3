package beast.base.inference;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import beast.base.inference.parameter.RealParameter;

/**
 * Logger.sampleOffset is static: a resumed chain sets it from the end of its log. A new chain
 * run later in the same JVM must start its log at sample 0, not at that offset (#370).
 */
class LoggerSampleOffsetTest {

    @TempDir
    Path dir;

    @BeforeEach
    void setUp() {
        System.setProperty("file.name.prefix", dir + File.separator);
        Logger.sampleOffset = -1;
    }

    /** put back the JVM-wide state, so later tests don't get it */
    @AfterEach
    void tearDown() {
        System.clearProperty("file.name.prefix");
        Logger.FILE_MODE = Logger.LogFileMode.only_new;
        Logger.sampleOffset = -1;
    }

    /** Logs samples 0 to last, every 1000, to fileName in the current Logger.FILE_MODE. */
    private static void runChain(String fileName, long last) throws Exception {
        Logger logger = new Logger();
        logger.initByName("fileName", fileName, "logEvery", 1000, "log", new RealParameter(new Double[] {0.5}));
        logger.init();
        for (long sample = 0; sample <= last; sample += 1000) {
            logger.log(sample);
        }
        logger.close();
    }

    /** sample numbers of the data rows of a log */
    private List<Long> logSamples(String fileName) throws Exception {
        return Files.readAllLines(dir.resolve(fileName)).stream()
                .filter(l -> !l.isEmpty() && Character.isDigit(l.charAt(0)))
                .map(l -> Long.parseLong(l.substring(0, l.indexOf('\t'))))
                .toList();
    }

    /** a run to 2000, then resumed to 2000 more */
    private void runAndResume(String fileName) throws Exception {
        Logger.FILE_MODE = Logger.LogFileMode.overwrite;
        runChain(fileName, 2000);
        Logger.FILE_MODE = Logger.LogFileMode.resume;
        runChain(fileName, 2000);
    }

    @Test
    void resumedChainContinuesFromTheEndOfTheLog() throws Exception {
        runAndResume("resumed.log");
        assertEquals(List.of(0L, 1000L, 2000L, 3000L, 4000L), logSamples("resumed.log"));
        assertEquals(2000, Logger.getSampleOffset());
    }

    @ParameterizedTest
    @EnumSource(value = Logger.LogFileMode.class, names = {"only_new", "only_new_or_exit", "overwrite"})
    void newChainAfterAResumedChainStartsAtZero(Logger.LogFileMode mode) throws Exception {
        runAndResume("resumed.log");

        Logger.FILE_MODE = mode;
        runChain("new.log", 2000);
        assertEquals(List.of(0L, 1000L, 2000L), logSamples("new.log"),
                "the new chain's log is not shifted by the resumed chain's offset");
        assertEquals(0, Logger.getSampleOffset());
    }
}
