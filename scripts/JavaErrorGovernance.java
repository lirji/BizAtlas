import java.io.IOException;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/** 扫描生产源码中的内嵌错误、已审定诊断和治理消息契约。 */
public class JavaErrorGovernance {
    private static final String SPRING_HTTP_ERROR_TYPE = "ResponseStatusException";
    private static final Set<String> STANDARD_TYPES = Set.of("RuntimeException", "IllegalArgumentException", "IllegalStateException",
            "IOException", "UncheckedIOException", SPRING_HTTP_ERROR_TYPE, "BusinessException");
    private static final Set<String> GOVERNANCE_WIRE = Set.of("bizatlas_v2_knowledge_governance", "bizatlas_v2_governance_outbox",
            "bizatlas_v2_search_release_", "bizatlas_v2_search_withdrawal_", "bizatlas_v2_graph_release_",
            "bizatlas_v2_graph_governance_");
    private static final String GOVERNANCE_OWNER = "bizatlas.v2.contracts.GovernanceChannel";
    // 这些协议别名已被 V1/V2 客户端共同使用。新领域编码仍须唯一。
    private static final Map<String, Set<String>> PUBLIC_ALIASES = Map.of(
            "INVALID_ARGUMENT", Set.of("bizatlas.common.ApiError.Code"),
            "FORBIDDEN", Set.of("bizatlas.common.ApiError.Code"),
            "PROJECT_REVISION_CONFLICT", Set.of("bizatlas.common.ApiError.Code", "bizatlas.v2.planning.application.ProjectWrites.Reason"),
            "DRAFT_REVISION_CONFLICT", Set.of("bizatlas.common.ApiError.Code", "bizatlas.v2.production.application.DraftSaves.Reason"));

    private record Finding(String file, long line, String kind, String text) {}

    public static void main(String[] args) throws IOException {
        boolean report = args.length == 2 && "--report".equals(args[1]);
        if (args.length != 1 && !report) {
            throw new IllegalArgumentException("Usage: java scripts/JavaErrorGovernance.java <repository> [--report]");
        }
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        var sources = new ArrayList<Path>();
        addJava(root.resolve("backend/src/main/java"), sources);
        if (Files.isDirectory(root.resolve("shared/java"))) {
            addJava(root.resolve("shared/java"), sources);
        }
        try (var modules = Files.list(root.resolve("v2"))) {
            for (Path module : modules.sorted().toList()) {
                if (Files.isDirectory(module.resolve("src/main/java"))) {
                    addJava(module.resolve("src/main/java"), sources);
                }
            }
        }
        var counts = new TreeMap<String, Integer>();
        var findings = new ArrayList<Finding>();
        var codes = new TreeMap<String, List<String>>();
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none"), null,
                    files.getJavaFileObjectsFromPaths(sources));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                Path file = root.relativize(Path.of(unit.getSourceFile().toUri()));
                counts.merge(file.startsWith("v2") ? "v2/" + file.getName(1) : file.getName(0).toString(), 1, Integer::sum);
                new TreeScanner<Void, String>() {
                    @Override
                    public Void visitClass(ClassTree type, String owner) {
                        String current = owner + "." + type.getSimpleName();
                        if (type.getKind() == Tree.Kind.ENUM && type.getImplementsClause().stream()
                                .anyMatch(item -> item.toString().equals("ErrorCode"))) {
                            type.getMembers().stream().filter(VariableTree.class::isInstance).map(VariableTree.class::cast)
                                    .filter(field -> field.getInitializer() instanceof NewClassTree
                                            && field.getType().toString().contentEquals(type.getSimpleName()))
                                    .forEach(field -> {
                                        var initializer = (NewClassTree) field.getInitializer();
                                        String code = stringConstant(initializer.getArguments().getFirst());
                                        if (code == null || !code.matches("[A-Z][A-Z0-9_]+")) {
                                            add(field, "ERROR_CODE", field.getName().toString());
                                        } else {
                                            codes.computeIfAbsent(code, key -> new ArrayList<>()).add(current);
                                        }
                                    });
                        }
                        return super.visitClass(type, current);
                    }

                    @Override
                    public Void visitLiteral(LiteralTree literal, String owner) {
                        if (file.startsWith("v2") && !owner.equals(GOVERNANCE_OWNER)
                                && !owner.startsWith(GOVERNANCE_OWNER + ".") && literal.getValue() instanceof String value
                                && GOVERNANCE_WIRE.stream().anyMatch(value::startsWith)) {
                            add(literal, "GOVERNANCE_WIRE", value);
                        }
                        return super.visitLiteral(literal, owner);
                    }

                    @Override
                    public Void visitNewClass(NewClassTree constructor, String owner) {
                        String type = constructor.getIdentifier().toString();
                        type = type.substring(type.lastIndexOf('.') + 1);
                        int message = type.equals(SPRING_HTTP_ERROR_TYPE) ? 1 : 0;
                        if (STANDARD_TYPES.contains(type) && constructor.getArguments().size() > message) {
                            String literal = stringConstant(constructor.getArguments().get(message));
                            if (literal != null) {
                                add(constructor, type, literal);
                            }
                        }
                        return super.visitNewClass(constructor, owner);
                    }

                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree call, String owner) {
                        String name = call.getMethodSelect().toString();
                        var arguments = call.getArguments();
                        if (name.equals("ApiError.invalid") && !arguments.isEmpty()) {
                            String literal = stringConstant(arguments.getFirst());
                            if (literal != null) {
                                add(call, name, literal);
                            }
                        } else if (name.endsWith("Map.of") && arguments.size() >= 2) {
                            for (int i = 0; i + 1 < arguments.size(); i += 2) {
                                String code = stringConstant(arguments.get(i + 1));
                                if ("code".equals(stringConstant(arguments.get(i))) && code != null && code.matches("[A-Z][A-Z_0-9]+")) {
                                    add(call, "WIRE_CODE", code);
                                }
                            }
                        }
                        return super.visitMethodInvocation(call, owner);
                    }

                    private void add(Tree node, String kind, String literal) {
                        long line = unit.getLineMap().getLineNumber(positions.getStartPosition(unit, node));
                        findings.add(new Finding(file.toString(), line, kind, literal));
                    }
                }.scan(unit, unit.getPackageName().toString());
            }
        }
        if (diagnostics.getDiagnostics().stream().anyMatch(item -> item.getKind() == Diagnostic.Kind.ERROR)) {
            throw new IllegalStateException(diagnostics.getDiagnostics().toString());
        }
        Path exceptionIndex = root.resolve("scripts/java-error-diagnostics.tsv");
        var allowed = Files.exists(exceptionIndex) ? Files.readAllLines(exceptionIndex).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> line.split("\t", 4))
                .map(fields -> String.join("\t", fields[0], fields[1], fields[2])).toList() : List.<String>of();
        var current = findings.stream().map(JavaErrorGovernance::key).toList();
        var distinct = Set.copyOf(current);
        var stale = allowed.stream().filter(key -> !distinct.contains(key)).toList();
        var accepted = new HashSet<>(allowed);
        // 命令行报告使用 UTF-8 固定格式，便于 CI 和基线审计读取。
        var output = new PrintWriter(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        long unclassified = 0;
        for (Finding finding : findings) {
            if (!accepted.remove(key(finding))) {
                unclassified++;
                output.printf("%s:%d\t%s\t%s%n", finding.file(), finding.line(), finding.kind(), finding.text());
            }
        }
        var duplicateCodes = codes.entrySet().stream().filter(entry -> entry.getValue().size() > 1
                && !Set.copyOf(entry.getValue()).equals(PUBLIC_ALIASES.get(entry.getKey()))).toList();
        duplicateCodes.forEach(entry -> output.println("重复错误编码 " + entry));
        stale.forEach(key -> output.println("已失效的诊断例外 " + key));
        counts.forEach((scope, count) -> output.printf("%s\t%d%n", scope, count));
        output.printf("Java files=%d, error definitions=%d, raw findings=%d, unclassified=%d, stale exceptions=%d%n",
                sources.size(), codes.values().stream().mapToInt(List::size).sum(), findings.size(), unclassified, stale.size());
        if (!report && (unclassified > 0 || !duplicateCodes.isEmpty() || !stale.isEmpty())) {
            System.exit(1);
        }
    }

    private static String key(Finding finding) {
        return String.join("\t", finding.file(), finding.kind(), finding.text());
    }

    private static void addJava(Path root, List<Path> sources) throws IOException {
        try (var files = Files.walk(root)) {
            sources.addAll(files.filter(path -> Files.isRegularFile(path) && path.toString().endsWith(".java")).sorted().toList());
        }
    }

    private static String stringConstant(ExpressionTree expression) {
        if (expression instanceof LiteralTree literal && literal.getValue() instanceof String text) {
            return text.replace("\n", "\\n").replace("\t", "\\t");
        }
        if (expression instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS) {
            String left = stringConstant(binary.getLeftOperand());
            String right = stringConstant(binary.getRightOperand());
            return left == null ? right : right == null ? left : left + right;
        }
        return null;
    }
}
