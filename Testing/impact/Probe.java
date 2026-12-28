package testimpact;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the instrumented code calls. It lives on the boot class path, so both the project's modules and the few
 * java.base methods {@link ImpactAgent} hooks can reach it. Everything here must stay cheap and must never throw:
 * it runs inside the code under test.
 */
public final class Probe {
    /** One flag per probed method; the agent hands out the ids. */
    public static final boolean[] HITS = new boolean[1 << 20];
    /** "F path" file read, "D path" directory listed, "Z jar!entry" jar entry read, "N lib symbol" native symbol bound. */
    public static final Set<String> INPUTS = ConcurrentHashMap.newKeySet();
    /** Set while the agent itself reads class files, so that its own reads are not taken for the test's. */
    public static final ThreadLocal<Boolean> MUTED = new ThreadLocal<>();

    private Probe() {}

    public static void hit(int id) {
        HITS[id] = true;
    }

    public static void file(String path) {
        note("F ", path);
    }

    public static void directory(Object path) {
        note("D ", path);
    }

    public static void zipEntry(java.util.zip.ZipFile zip, java.util.zip.ZipEntry entry) {
        if (zip != null && entry != null) note("Z ", zip.getName() + "!" + entry.getName());
    }

    public static void symbol(jdk.internal.loader.NativeLibrary library, String name) {
        if (library != null) note("N ", library.name() + "\t" + name);
    }

    private static void note(String kind, Object what) {
        try {
            if (what == null || MUTED.get() != null) return;
            String text = what.toString();
            // The class loader reads a class file to define it; the functions it holds are tracked one by one.
            // Only a test that reads class files itself (a boundary check) depends on the whole file.
            if (text.endsWith(".class") && loadingAClass()) return;
            INPUTS.add(kind + text);
        } catch (Throwable ignored) {
            // Early boot or shutdown: losing the note is caught by ImpactAgent.selfCheck, throwing here is not.
        }
    }

    private static boolean loadingAClass() {
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String c = e.getClassName();
            if (c.startsWith("jdk.internal.loader.") || c.equals("java.lang.ClassLoader")
                    || c.equals("java.net.URLClassLoader")) {
                String m = e.getMethodName();
                if (m.startsWith("loadClass") || m.startsWith("findClass") || m.startsWith("defineClass")) return true;
            }
        }
        return false;
    }
}
