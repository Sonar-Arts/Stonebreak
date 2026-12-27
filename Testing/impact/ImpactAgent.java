package testimpact;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records what one test class really uses, for the test selection in impact.py: every project function it enters,
 * the files, directories and jar entries it reads, and the native symbols it binds. One JVM runs one test class
 * (surefire reuseForks=false), so a cache another test filled can never hide a dependency.
 *
 * <p>Agent argument: the folder the record is written to, as {@code <test class>.rec}.
 */
public final class ImpactAgent {
    private static final ClassDesc PROBE = ClassDesc.of("testimpact.Probe");
    private static final String[] PROJECT = {"com/stonebreak/", "com/openmason/"};

    private static final List<String> METHODS = new ArrayList<>();
    private static final Set<String> LOADED = ConcurrentHashMap.newKeySet();
    /** Classes the probes could not be put into: the test depends on all of their functions. */
    private static final Set<String> WHOLE = ConcurrentHashMap.newKeySet();
    private static final Set<String> JARS = ConcurrentHashMap.newKeySet();
    private static volatile String testClass;

    private ImpactAgent() {}

    public static void premain(String out, Instrumentation inst) throws Exception {
        hookJdk(inst);
        inst.addTransformer(new ProjectProbes(), false);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> write(Path.of(out)), "impact-record"));
    }

    static boolean isLambdaBody(String name) {
        return name.startsWith("lambda$");
    }

    private static final class ProjectProbes implements ClassFileTransformer {
        @Override
        public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefined,
                                ProtectionDomain domain, byte[] bytes) {
            if (name == null || redefined != null || loader == null) return null;
            Probe.MUTED.set(true);
            try {
                String source = location(domain);
                if (!isProject(name)) {
                    if (source != null && source.endsWith(".jar")) JARS.add(source);
                    return null;
                }
                if (source == null) return null;   // generated at run time (mocks, proxies): not a build product
                LOADED.add(name);
                if (testClass == null && name.endsWith("Test") && source.replace('\\', '/').contains("/test-classes")) {
                    testClass = name.replace('/', '.');
                }
                return probed(loader, name, bytes);
            } catch (Throwable t) {
                WHOLE.add(name);
                return null;
            } finally {
                Probe.MUTED.remove();
            }
        }

        private static byte[] probed(ClassLoader loader, String name, byte[] bytes) {
            ClassHierarchyResolver types = ClassHierarchyResolver.ofResourceParsing(loader)
                    .orElse(ClassHierarchyResolver.defaultResolver());
            ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(types));
            ClassModel model = cf.parse(bytes);
            ClassTransform probes = (builder, element) -> {
                if (element instanceof MethodModel m && m.code().isPresent()
                        && !isLambdaBody(m.methodName().stringValue())) {
                    int id = newId(name + "#" + m.methodName().stringValue() + m.methodType().stringValue());
                    builder.transformMethod(m, MethodTransform.transformingCode(onEntry(b -> b.loadConstant(id)
                            .invokestatic(PROBE, "hit", MethodTypeDesc.ofDescriptor("(I)V")))));
                } else {
                    builder.with(element);
                }
            };
            return cf.transformClass(model, probes);
        }
    }

    private static synchronized int newId(String method) {
        METHODS.add(method);
        return METHODS.size() - 1;
    }

    private static CodeTransform onEntry(java.util.function.Consumer<CodeBuilder> emit) {
        return new CodeTransform() {
            @Override public void atStart(CodeBuilder b) { emit.accept(b); }
            @Override public void accept(CodeBuilder b, CodeElement e) { b.with(e); }
        };
    }

    private static boolean isProject(String name) {
        for (String p : PROJECT) if (name.startsWith(p)) return true;
        return false;
    }

    private static String location(ProtectionDomain domain) {
        CodeSource source = domain == null ? null : domain.getCodeSource();
        if (source == null || source.getLocation() == null) return null;
        try {
            return Path.of(source.getLocation().toURI()).toString();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the JDK's own entry points

    private record Hook(String owner, String method, String descriptor, java.util.function.Consumer<CodeBuilder> emit) {}

    /** Every way Java code opens a file, lists a folder, reads a jar entry or binds a native symbol goes through these. */
    private static final List<Hook> HOOKS = List.of(
            new Hook("java.io.FileInputStream", "open", "(Ljava/lang/String;)V", b -> file(b, 1)),
            new Hook("java.io.RandomAccessFile", "open", "(Ljava/lang/String;I)V", b -> file(b, 1)),
            new Hook("sun.nio.ch.FileChannelImpl", "open", null, b -> file(b, 1)),
            new Hook("java.io.File", "normalizedList", "()[Ljava/lang/String;", b -> b.aload(0)
                    .invokestatic(PROBE, "directory", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)V"))),
            new Hook("sun.nio.fs.UnixFileSystemProvider", "newDirectoryStream", null, b -> b.aload(1)
                    .invokestatic(PROBE, "directory", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)V"))),
            new Hook("java.util.zip.ZipFile", "getInputStream", null, b -> b.aload(0).aload(1)
                    .invokestatic(PROBE, "zipEntry", MethodTypeDesc.ofDescriptor(
                            "(Ljava/util/zip/ZipFile;Ljava/util/zip/ZipEntry;)V"))),
            new Hook("jdk.internal.loader.RawNativeLibraries$RawNativeLibraryImpl", "find", "(Ljava/lang/String;)J",
                    b -> b.aload(0).aload(1).invokestatic(PROBE, "symbol", MethodTypeDesc.ofDescriptor(
                            "(Ljdk/internal/loader/NativeLibrary;Ljava/lang/String;)V"))));

    private static void file(CodeBuilder b, int slot) {
        b.aload(slot).invokestatic(PROBE, "file", MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)V"));
    }

    private static void hookJdk(Instrumentation inst) throws Exception {
        inst.redefineModule(Object.class.getModule(), Set.of(Probe.class.getModule()),
                java.util.Map.of("jdk.internal.loader", Set.of(Probe.class.getModule())),
                java.util.Map.of(), Set.of(), java.util.Map.of());
        List<Class<?>> owners = new ArrayList<>();
        for (Hook h : HOOKS) owners.add(Class.forName(h.owner));
        Set<Hook> applied = ConcurrentHashMap.newKeySet();
        List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());
        ClassFileTransformer t = new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader l, String name, Class<?> redefined, ProtectionDomain d, byte[] bytes) {
                if (redefined == null || !owners.contains(redefined)) return null;
                try {
                    return hooked(redefined.getName(), bytes, applied);
                } catch (Throwable e) {
                    failures.add(e);
                    return null;
                }
            }
        };
        inst.addTransformer(t, true);
        inst.retransformClasses(owners.toArray(Class[]::new));
        inst.removeTransformer(t);
        for (Hook h : HOOKS) {
            if (!applied.contains(h)) {
                // Without the hook a changed file would silently not select its tests: refuse to record at all.
                IllegalStateException e = new IllegalStateException(
                        "test-impact agent: this JDK has no " + h.owner + "." + h.method + " to hook");
                failures.forEach(e::addSuppressed);
                throw e;
            }
        }
    }

    private static byte[] hooked(String owner, byte[] bytes, Set<Hook> applied) {
        ClassFile cf = ClassFile.of();
        return cf.transformClass(cf.parse(bytes), (builder, element) -> {
            if (element instanceof MethodModel m && m.code().isPresent()) {
                for (Hook h : HOOKS) {
                    if (h.owner.equals(owner) && m.methodName().equalsString(h.method)
                            && (h.descriptor == null || m.methodType().equalsString(h.descriptor))
                            && !m.flags().has(AccessFlag.SYNTHETIC)) {
                        builder.transformMethod(m, MethodTransform.transformingCode(onEntry(h.emit)));
                        applied.add(h);
                        return;
                    }
                }
            }
            builder.with(element);
        });
    }

    // ------------------------------------------------------------------ the record

    private static void write(Path folder) {
        Probe.MUTED.set(true);
        String test = testClass;
        if (test == null) return;   // no test class was loaded: nothing to attribute the record to
        Set<String> lines = new TreeSet<>();
        synchronized (ImpactAgent.class) {
            for (int i = 0; i < METHODS.size(); i++) if (Probe.HITS[i]) lines.add("M " + METHODS.get(i));
        }
        LOADED.forEach(c -> lines.add("L " + c));
        WHOLE.forEach(c -> lines.add("W " + c));
        JARS.forEach(j -> lines.add("J " + j));
        lines.addAll(Probe.INPUTS);
        try {
            Files.createDirectories(folder);
            Path tmp = folder.resolve(test + ".tmp");
            Files.write(tmp, lines);
            Files.move(tmp, folder.resolve(test + ".rec"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("test-impact agent: " + e);   // no record = the test stays selected
        }
    }
}
