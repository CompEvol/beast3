package beastfx.app.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;
import org.testfx.util.WaitForAsyncUtils;

import beast.base.core.Log;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * The console window stays responsive while a long screen log is written to it (#342).
 */
@ExtendWith(ApplicationExtension.class)
public class ConsoleResponsivenessTest {

    /** the streams Console.start() replaces, put back after the test (#363) */
    private static PrintStream out, err, logErr, logWarning, logInfo, logDebug, logTrace;
    private Stage stage;

    @Start
    public void start(Stage stage) throws Exception {
        out = System.out;
        err = System.err;
        logErr = Log.err;
        logWarning = Log.warning;
        logInfo = Log.info;
        logDebug = Log.debug;
        logTrace = Log.trace;
        this.stage = stage;
        new Console().start(stage);
    }

    /**
     * Puts back the streams and hides the console, so later tests in the same JVM don't write
     * into it: it kept redrawing in CI's headless screen for the rest of the run, where a
     * BufferOverflowException made every later JavaFX test fail (#363).
     */
    @AfterEach
    public void restoreStreams() throws Exception {
        System.setOut(out);
        System.setErr(err);
        Log.err = logErr;
        Log.warning = logWarning;
        Log.info = logInfo;
        Log.debug = logDebug;
        Log.trace = logTrace;
        // hide(), not close(): Console's close request handler calls System.exit. asyncFx()
        // re-throws an exception TestFX kept from the JavaFX thread, so errors in Console's
        // JavaFX code during the test are reported (#367)
        WaitForAsyncUtils.asyncFx(stage::hide).get();
    }

    /** the console window stays inside the part of the screen windows may use (#367) */
    @Test
    public void windowFitsOnTheScreen() throws Exception {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        double[] window = WaitForAsyncUtils.asyncFx(() -> new double[] {
                stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight()}).get();
        String where = "window at " + window[0] + "," + window[1] + " size " + window[2] + "x" + window[3]
                + ", screen " + screen;
        System.err.println("CONSOLE " + where);
        assertTrue(window[0] >= screen.getMinX() && window[0] + window[2] <= screen.getMaxX(),
                "the console is wider than the screen or extends past it: " + where);
        assertTrue(window[1] >= screen.getMinY() && window[1] + window[3] <= screen.getMaxY(),
                "the console is taller than the screen or extends past it: " + where);
    }

    /** after the test, what is written no longer goes to the console (#363) */
    @AfterAll
    public static void consoleNoLongerReceivesOutput() throws Exception {
        int before = Console.textView.getLength();
        System.out.println("after the console test: System.out");
        System.err.println("after the console test: System.err");
        Log.info.println("after the console test: Log.info");
        Log.warning.println("after the console test: Log.warning");
        Log.err.println("after the console test: Log.err");
        // longer than the console's shortest time between updates, then let any update run
        Thread.sleep(200);
        WaitForAsyncUtils.waitForFxEvents();
        assertEquals(before, Console.textView.getLength(), "output after the test still went to the console");
    }

    /** how long the FX thread takes to run a task queued now, in ms */
    private static long latency() throws InterruptedException {
        long t0 = System.nanoTime();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(done::countDown);
        if (!done.await(120, TimeUnit.SECONDS)) {
            return 120_000;
        }
        return (System.nanoTime() - t0) / 1_000_000;
    }

    @Test
    public void staysResponsiveWithALongScreenLog() throws Exception {
        PrintStream out = System.out; // the console's stream, set by start()
        int lines = Integer.getInteger("console.lines", 6000);
        int perSecond = Integer.getInteger("console.rate", 1000);
        int columns = 12;
        long[] maxLatency = {0};
        Thread pinger = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    long l = latency();
                    synchronized (maxLatency) {
                        maxLatency[0] = Math.max(maxLatency[0], l);
                    }
                    Thread.sleep(50);
                }
            } catch (InterruptedException e) {
                // done
            }
        });
        pinger.setDaemon(true);
        pinger.start();
        long start = System.nanoTime();
        for (int i = 0; i < lines; i++) {
            // as the screen logger: one print per column
            out.print(i * 1000 + "\t");
            for (int c = 0; c < columns; c++) {
                out.print(String.format("%.4f", -1234.5678 + c + i * 1e-4) + "\t");
            }
            out.println();
            long due = start + (long) (i + 1) * 1_000_000_000L / perSecond;
            long wait = due - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
            }
        }
        long writeMs = (System.nanoTime() - start) / 1_000_000;
        long drain = latency();
        pinger.interrupt();
        pinger.join();
        System.err.println("CONSOLE lines=" + lines + " rate=" + perSecond + "/s write=" + writeMs
                + "ms maxLatency=" + maxLatency[0] + "ms drainAfterWrite=" + drain + "ms textLength="
                + Console.textView.getLength());
        assertTrue(maxLatency[0] < 500, "the console froze for " + maxLatency[0] + " ms");
        assertTrue(drain < 500, "the console needed " + drain + " ms to catch up");
        int shown = Console.textView.getText().split("\n", -1).length - 1;
        assertTrue(shown <= Console.MAX_LINES + 200, "the console keeps " + shown + " lines");
    }
}
