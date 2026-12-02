package beastfx.app.util;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;

import javafx.application.Platform;
import javafx.stage.Stage;

/**
 * The console window stays responsive while a long screen log is written to it (#342).
 */
@ExtendWith(ApplicationExtension.class)
public class ConsoleResponsivenessTest {

    @Start
    public void start(Stage stage) throws Exception {
        new Console().start(stage);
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
