package beastfx.app.util;


import java.awt.Desktop;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import beast.base.core.Log;
import beastfx.app.beauti.ThemeProvider;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.TextArea;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

public class Console extends javafx.application.Application {
	protected static TextArea textView;

	// to be implemented by sub-classes
	protected void createDialog() {
	}
	
	/**
	 * The most lines the console keeps: older lines are dropped. A {@link TextArea} lays out all
	 * its text again on every change, so each update takes longer the more lines it has, and a
	 * long screen log made the window stop responding (#342). Everything written also goes to
	 * the original standard error, and the screen log's columns are in the log files.
	 */
	public static final int MAX_LINES = 1000;
	/** the console trims once it is this many lines over {@link #MAX_LINES}, so trimming is rare */
	private static final int TRIM_SLACK = 200;
	/** the shortest time between two updates of the text, in ms */
	private static final long MIN_UPDATE_INTERVAL = 50;

	/** text written but not shown yet; guards {@link #flushScheduled} */
	private final StringBuilder pending = new StringBuilder();
	private boolean flushScheduled;
	/** about the number of lines in the text area: on the FX thread only */
	private int lineCount;
	/** when the text may next be updated, from {@link System#nanoTime()}: on the FX thread only */
	private long nextUpdate;

	/**
	 * Show text in the console, from any thread. Writes are collected and shown together, at
	 * most one update at a time: one update per write flooded the FX thread, since the screen
	 * logger writes each column separately (#342).
	 */
	protected void show(CharSequence text) {
		synchronized (pending) {
			pending.append(text);
			if (flushScheduled) {
				return;
			}
			flushScheduled = true;
		}
		Platform.runLater(this::scheduleFlush);
	}

	/** update now, or once {@link #nextUpdate} is reached */
	private void scheduleFlush() {
		long wait = (nextUpdate - System.nanoTime()) / 1_000_000;
		if (wait <= 0) {
			flushPending();
		} else {
			PauseTransition pause = new PauseTransition(Duration.millis(wait));
			pause.setOnFinished(e -> flushPending());
			pause.play();
		}
	}

	private void flushPending() {
		String text;
		synchronized (pending) {
			text = pending.toString();
			pending.setLength(0);
			flushScheduled = false;
		}
		long start = System.nanoTime();
		textView.appendText(text);
		lineCount += countLines(text, text.length());
		if (lineCount > MAX_LINES + TRIM_SLACK) {
			trim();
		}
		// the window spends at most about a third of its time updating the text, also on a
		// slow machine; the layout of the text happens in the next pulse, so time it there
		Platform.runLater(() -> {
			long cost = System.nanoTime() - start;
			nextUpdate = System.nanoTime() + Math.max(MIN_UPDATE_INTERVAL * 1_000_000, 2 * cost);
		});
	}

	/** drop the oldest lines, keeping {@link #MAX_LINES} */
	private void trim() {
		String all = textView.getText();
		int lines = countLines(all, all.length());
		int drop = lines - MAX_LINES;
		int end = 0;
		for (int i = 0; i < drop; i++) {
			end = all.indexOf('\n', end) + 1;
		}
		if (end > 0) {
			textView.deleteText(0, end);
		}
		lineCount = lines - Math.max(drop, 0);
	}

	private static int countLines(CharSequence text, int length) {
		int n = 0;
		for (int i = 0; i < length; i++) {
			if (text.charAt(i) == '\n') {
				n++;
			}
		}
		return n;
	}

	/** Shows what is written in the console, decoded as UTF-8, and copies it to {@code echo}. */
	private class ConsoleOutputStream extends OutputStream {
		private final PrintStream echo;
		private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPLACE)
				.onUnmappableCharacter(CodingErrorAction.REPLACE);
		/** the start of a character whose remaining bytes haven't been written yet */
		private byte[] carry = new byte[0];

		ConsoleOutputStream(PrintStream echo) {
			this.echo = echo;
		}

		@Override
		public synchronized void write(byte[] b, int off, int len) {
			echo.write(b, off, len);
			ByteBuffer bytes;
			if (carry.length == 0) {
				bytes = ByteBuffer.wrap(b, off, len);
			} else {
				bytes = ByteBuffer.allocate(carry.length + len).put(carry).put(b, off, len).flip();
			}
			// UTF-8 never has more characters than bytes
			CharBuffer chars = CharBuffer.allocate(bytes.remaining());
			decoder.decode(bytes, chars, false);
			carry = new byte[bytes.remaining()];
			bytes.get(carry);
			chars.flip();
			if (chars.hasRemaining()) {
				show(chars);
			}
		}

		@Override
		public void write(int b) {
			write(new byte[] {(byte) b}, 0, 1);
		}

		@Override
		public void flush() {
			echo.flush();
		}
	}

	private void initStreams() {
		PrintStream p = new PrintStream(new ConsoleOutputStream(System.err), true, StandardCharsets.UTF_8);
		System.setOut(p);
		System.setErr(p);
		Log.err = p;
		Log.warning = p;
		Log.info = p;
		Log.debug = p;
		Log.trace = p;
	}
	
	public static void main(String[] args) {
	    launch(Console.class, args);
	}

	/**
	 * Keeps the shown window inside screen, the part of the screen windows may use. Its size comes
	 * from 120 columns and a row count based on a guessed title bar, so with a wider font, or a
	 * menu bar or task bar, it can be wider or taller than the screen. A window that extends past
	 * a headless screen made JavaFX throw BufferOverflowException on CI (#363, #367).
	 */
	static void fitOnScreen(Stage stage, Rectangle2D screen) {
		Scene scene = stage.getScene();
		// the window's title bar and borders, known now it is shown
		double decorationWidth = stage.getWidth() - scene.getWidth();
		double decorationHeight = stage.getHeight() - scene.getHeight();
		textView.setMaxSize(screen.getWidth() - decorationWidth, screen.getHeight() - decorationHeight);
		if (stage.getWidth() > screen.getWidth()) {
			stage.setWidth(screen.getWidth());
		}
		if (stage.getHeight() > screen.getHeight()) {
			stage.setHeight(screen.getHeight());
		}
		stage.setX(Math.max(screen.getMinX(), Math.min(stage.getX(), screen.getMaxX() - stage.getWidth())));
		stage.setY(Math.max(screen.getMinY(), Math.min(stage.getY(), screen.getMaxY() - stage.getHeight())));
	}

	@Override
	public void start(Stage primaryStage) throws Exception {
	    textView = new TextArea("   ");
	    textView.setPrefColumnCount(120);
		textView.setId("consoletextview");
	    textView.setFont(Font.font ("Menlo", 12));

		Scene scene = new Scene(textView);
	    
		ThemeProvider.loadStyleSheet(scene);
		textView.applyCss();
		textView.layout();
		Text t = (Text)textView.lookup(".text");
		double lineHeight = t.getBoundsInLocal().getHeight();

	    // the part of the screen windows may use: without the menu bar, dock or task bar (#367)
	    Rectangle2D screenBounds = Screen.getPrimary().getVisualBounds();
	    // guessing that 30 is the size of the window decoration
	    // this cannot be obtained from scene.getWindow().getHeight() or scene.getHeight() yet
	    // because the window is not yet initialised (scene.getWindow() == null)
	    // Note: textView.setPrefRowCount() needs to be called here, otherwise
	    // the default row count of 10 will be used, and calling setPrefRowCount later on is ignored.
	    double maxHeight = screenBounds.getHeight() - 30;
	    int rowCount = Math.min(160, (int)(maxHeight/lineHeight));
	    textView.setPrefRowCount(rowCount);

		// scene.getStylesheets().add(getClass().getResource("application.css").toExternalForm());
		primaryStage.setScene(scene);
		primaryStage.show();

		primaryStage.setOnCloseRequest((event) -> {
			// RRB: the recommended action is Platform.exit(), but this causes errors:
			// "Java has been detached already, but someone is still trying to use it at"
			// A crude System.exit() does not:
			try {
				Platform.exit();
			} catch (Throwable e) {
				// ignore
			}
		    System.exit(0);
		});

		fitOnScreen(primaryStage, screenBounds);

		initStreams();
		
		Platform.runLater(new Runnable() {
	        public void run() {
	        	createDialog();
	        	
	        	if (Utils.isMac()) {
					new Thread(() -> {
						Desktop.getDesktop().setQuitHandler((e, r) -> {
							Platform.runLater(() -> {
								try {
									Platform.exit();
								} catch (Throwable e2) {
									// ignore
								}
								System.exit(0);
							});
						});
					}).start();
	        	}

			}
		});
	}       
	
}
