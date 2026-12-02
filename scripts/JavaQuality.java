import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/** 用 JDK AST 统计生产源码，可对同一个工具输入历史源码和当前源码。 */
public class JavaQuality {
    private static final int TOP = 8;
    private static final int MIN_DUPLICATE_LINES = 8;
    private static final Set<Tree.Kind> DECISIONS = Set.of(Tree.Kind.IF, Tree.Kind.FOR_LOOP,
            Tree.Kind.ENHANCED_FOR_LOOP, Tree.Kind.WHILE_LOOP, Tree.Kind.DO_WHILE_LOOP,
            Tree.Kind.CATCH, Tree.Kind.CASE, Tree.Kind.CONDITIONAL_EXPRESSION,
            Tree.Kind.CONDITIONAL_AND, Tree.Kind.CONDITIONAL_OR);

    private record Method(String location, int lines, int complexity) {}

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Usage: java scripts/JavaQuality.java <java-source-root>");
        Path root = Path.of(args[0]).toAbsolutePath();
        List<Path> sources;
        try (var paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
        if (sources.isEmpty()) throw new IllegalArgumentException("No Java sources in " + root);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var counts = new TreeMap<String, Integer>();
        var files = new LinkedHashMap<String, Long>();
        var duplicateBodies = new LinkedHashMap<String, List<String>>();
        var methodSizes = new ArrayList<Method>();
        var inlineMessages = new ArrayList<String>();

        try (var manager = compiler.getStandardFileManager(diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null,
                    manager.getJavaFileObjectsFromPaths(sources));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                Path path = Path.of(unit.getSourceFile().toUri());
                String file = root.relativize(path).toString();
                counts.merge(String.valueOf(unit.getPackageName()), 1, Integer::sum);
                try (var lines = Files.lines(path)) {
                    files.put(file, lines.count());
                }
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitMethod(MethodTree method, Void unused) {
                        if (method.getBody() != null) {
                            long first = line(unit, positions.getStartPosition(unit, method));
                            long last = line(unit, positions.getEndPosition(unit, method) - 1);
                            String location = file + ":" + first + " " + method.getName();
                            int length = Math.toIntExact(last - first + 1);
                            var complexity = new Complexity();
                            complexity.scan(method.getBody(), null);
                            methodSizes.add(new Method(location, length, complexity.branches + 1));
                            if (length >= MIN_DUPLICATE_LINES) {
                                duplicateBodies.computeIfAbsent(method.getBody().toString(), key -> new ArrayList<>()).add(location);
                            }
                        }
                        return super.visitMethod(method, unused);
                    }

                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                        if (call.getMethodSelect().toString().equals("ApiError.invalid") && !call.getArguments().isEmpty()
                                && call.getArguments().getFirst() instanceof LiteralTree literal
                                && literal.getValue() instanceof String) {
                            inlineMessages.add(file + ":" + line(unit, positions.getStartPosition(unit, call)));
                        }
                        return super.visitMethodInvocation(call, unused);
                    }
                }.scan(unit, null);
            }
        }
        var errors = diagnostics.getDiagnostics().stream().filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR).toList();
        if (!errors.isEmpty()) throw new IllegalStateException(errors.toString());

        var duplicates = duplicateBodies.values().stream().filter(group -> group.size() > 1).toList();
        System.out.printf("Java files: %d, physical lines: %d, methods with bodies: %d%n",
                files.size(), files.values().stream().mapToLong(Long::longValue).sum(), methodSizes.size());
        counts.forEach((name, count) -> System.out.printf("  %s %d%n", name, count));
        System.out.println("Largest source files (physical lines)");
        files.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(TOP)
                .forEach(entry -> System.out.printf("  %4d %s%n", entry.getValue(), entry.getKey()));
        printMethods("Longest methods (declaration through body)", methodSizes, Comparator.comparingInt(Method::lines));
        printMethods("Highest method cyclomatic estimates", methodSizes, Comparator.comparingInt(Method::complexity));
        System.out.printf("Identical AST method body groups (methods of at least %d physical lines): %d%n",
                MIN_DUPLICATE_LINES, duplicates.size());
        duplicates.stream().limit(TOP).forEach(group -> System.out.println("  " + String.join(" / ", group)));
        System.out.printf("Direct string literals passed to ApiError.invalid: %d%n", inlineMessages.size());
        inlineMessages.stream().limit(TOP).forEach(location -> System.out.println("  " + location));
    }

    private static long line(CompilationUnitTree unit, long offset) {
        return unit.getLineMap().getLineNumber(offset);
    }

    private static void printMethods(String title, List<Method> methods, Comparator<Method> order) {
        System.out.println(title);
        methods.stream().sorted(order.reversed().thenComparing(Method::location)).limit(TOP)
                .forEach(method -> System.out.printf("  %4d lines %3d complexity  %s%n",
                        method.lines(), method.complexity(), method.location()));
    }

    private static class Complexity extends TreeScanner<Void, Void> {
        private int branches;

        @Override
        public Void scan(Tree node, Void unused) {
            if (node != null && DECISIONS.contains(node.getKind())) branches++;
            return super.scan(node, unused);
        }

        /** 匿名类与局部类中的方法另行统计。 */
        @Override
        public Void visitMethod(MethodTree method, Void unused) {
            return null;
        }
    }
}
