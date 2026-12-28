package testimpact;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * One digest per function of the compiled project, for the test selection in impact.py. A digest covers what the
 * function does (its code, constants, annotations and signature) and not where it stands: line numbers, constant pool
 * order and javac's running lambda numbers are left out, so moving code or editing a comment changes nothing.
 *
 * <p>Arguments: class folders and jars. Output, tab separated:
 * {@code C class shape super interfaces} then {@code M name+descriptor kind digest} for each function of that class,
 * where kind is {@code v} for one that can override another and {@code -} for the rest.
 */
public final class ClassDigests {
    private static final Pattern LAMBDA = Pattern.compile("lambda\\$[\\w$]*\\$\\d+");
    private static final ClassFile CANONICAL = ClassFile.of(
            ClassFile.DebugElementsOption.DROP_DEBUG, ClassFile.LineNumbersOption.DROP_LINE_NUMBERS,
            ClassFile.StackMapsOption.DROP_STACK_MAPS, ClassFile.ConstantPoolSharingOption.NEW_POOL,
            ClassFile.DeadCodeOption.KEEP_DEAD_CODE);
    private static final ClassDesc HOLDER = ClassDesc.of("H");

    private ClassDigests() {}

    public static void main(String[] args) throws Exception {
        try (PrintStream out = new PrintStream(System.out, false, StandardCharsets.UTF_8)) {
            for (String arg : args) {
                Path root = Path.of(arg);
                if (Files.isDirectory(root)) {
                    digest(root, out);
                } else {
                    try (FileSystem jar = FileSystems.newFileSystem(root)) {
                        digest(jar.getPath("/"), out);
                    }
                }
            }
        }
    }

    private static void digest(Path root, PrintStream out) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".class") && !p.endsWith("module-info.class")).toList();
        }
        files.parallelStream().map(ClassDigests::describe).forEachOrdered(out::print);
    }

    private static String describe(Path file) {
        ClassModel model;
        try {
            model = ClassFile.of(ClassFile.DebugElementsOption.DROP_DEBUG,
                    ClassFile.LineNumbersOption.DROP_LINE_NUMBERS).parse(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        StringBuilder shape = new StringBuilder().append(model.flags().flagsMask() & ~0x20);
        model.findAttribute(Attributes.signature()).ifPresent(a -> shape.append(a.signature().stringValue()));
        model.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> shape.append(a.annotations()));
        for (FieldModel f : model.fields()) {
            shape.append('\n').append(f.flags().flagsMask()).append(' ').append(f.fieldName().stringValue())
                    .append(f.fieldType().stringValue());
            f.findAttribute(Attributes.constantValue()).ifPresent(a -> shape.append('=').append(a.constant().constantValue()));
            f.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> shape.append(a.annotations()));
        }
        Map<String, String> text = new HashMap<>();       // lambda name -> canonical text
        Map<MethodModel, String> texts = new java.util.LinkedHashMap<>();
        for (MethodModel m : model.methods()) {
            String canonical = canonical(m);
            texts.put(m, canonical);
            if (m.methodName().stringValue().startsWith("lambda$")) text.put(m.methodName().stringValue(), canonical);
        }
        StringBuilder out = new StringBuilder();
        List<String> interfaces = new ArrayList<>();
        model.interfaces().forEach(i -> interfaces.add(i.asInternalName()));
        String parent = model.superclass().map(c -> c.asInternalName()).orElse("");
        shape.append('\n').append(parent).append(interfaces);
        out.append("C\t").append(model.thisClass().asInternalName()).append('\t').append(sha(shape.toString()))
                .append('\t').append(parent).append('\t').append(String.join(",", interfaces)).append('\n');
        texts.forEach((m, canonical) -> {
            String name = m.methodName().stringValue();
            if (name.startsWith("lambda$")) return;       // part of the function that creates it
            int flags = m.flags().flagsMask();
            boolean overrides = (flags & (ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC)) == 0 && !name.startsWith("<");
            out.append("M\t").append(name).append(m.methodType().stringValue()).append('\t')
                    .append(overrides ? 'v' : '-').append('\t')
                    .append(sha(flags + expand(canonical, text, new HashSet<>()))).append('\n');
        });
        return out.toString();
    }

    /** The function alone in an empty class: its own constant pool, in the order the function uses it. */
    private static String canonical(MethodModel m) {
        byte[] alone = CANONICAL.build(HOLDER, b -> b.transformMethod(m, (mb, e) -> mb.with(e)));
        return new String(alone, StandardCharsets.ISO_8859_1);
    }

    /** Replaces javac's numbered lambda names by what those lambdas do. */
    private static String expand(String canonical, Map<String, String> lambdas, Set<String> open) {
        Matcher names = LAMBDA.matcher(canonical);
        StringBuilder out = new StringBuilder();
        List<String> bodies = new ArrayList<>();
        while (names.find()) {
            String name = names.group();
            names.appendReplacement(out, "lambda");
            String body = lambdas.get(name);
            if (body != null && open.add(name)) bodies.add(expand(body, lambdas, open));
        }
        names.appendTail(out);
        bodies.forEach(b -> out.append('\u0001').append(b));
        return out.toString();
    }

    private static String sha(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 10);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
