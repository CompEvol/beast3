package beast.base.core;


import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import beast.pkgmgmt.Utils6;
import beast.pkgmgmt.Version;


/*
 * Contains information about the currently running program.
 */
public class ProgramStatus {

	/** program name, e.g. BEAUti or BEAST **/
	static public String name = "unknown";
	
    /** program version information **/
	static public Version version;

	/**
     * number of threads used to run the likelihood beast.core *
     */
    static public int m_nThreads = 1;

    /**
     * thread pool *
     */
    public static ExecutorService g_exec = Executors.newFixedThreadPool(m_nThreads);

	/**
	 * current directory for opening files *
	 */
	public static String g_sDir = System.getProperty("user.dir");

	public static void setCurrentDir(String currentDir) {
		g_sDir = currentDir;
		Utils6.saveBeautiProperty("currentDir", currentDir);
	}
    

    /**
     * One line that says which Java and which machine is running the program: Java version, vendor and VM,
     * operating system, number of processors and maximum heap. Written at the start of a run so that a saved
     * screen output says what produced it. The processor model is not included: Java cannot report it portably.
     */
    public static String getEnvironmentDescription() {
        final Runtime runtime = Runtime.getRuntime();
        final long maxMemory = runtime.maxMemory();
        return "Java: " + System.getProperty("java.version")
                + " (" + System.getProperty("java.vendor") + ", " + System.getProperty("java.vm.name") + ")"
                + "; OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")"
                + "; processors: " + runtime.availableProcessors()
                + "; max memory: " + (maxMemory == Long.MAX_VALUE ? "unlimited" : (maxMemory / (1024 * 1024)) + " MB");
    }
}
