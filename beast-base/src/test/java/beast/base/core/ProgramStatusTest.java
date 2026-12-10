package beast.base.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The line written at the start of a run that says which Java and machine ran it (#388). */
class ProgramStatusTest {

    @Test
    void environmentDescriptionNamesJavaAndMachine() {
        String line = ProgramStatus.getEnvironmentDescription();
        assertFalse(line.contains("\n"), "one line");
        assertTrue(line.startsWith("Java: " + System.getProperty("java.version") + " ("), line);
        assertTrue(line.contains(System.getProperty("java.vendor")), line);
        assertTrue(line.contains(System.getProperty("java.vm.name")), line);
        assertTrue(line.contains("; OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")"), line);
        assertTrue(line.contains("; processors: " + Runtime.getRuntime().availableProcessors()), line);
        assertTrue(line.matches(".*; max memory: (\\d+ MB|unlimited)$"), line);
    }
}
