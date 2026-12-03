package bizatlas;

import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.ibatis.annotations.Mapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 从实际编译结果检查模块方向及 Mapper 归属，避免依赖来源绕开导入检查。 */
class ModuleBoundaryTest {
    private static final Pattern REFERENCE = Pattern.compile("^\\s+(bizatlas\\.\\S+)\\s+->\\s+(bizatlas\\.\\S+)\\s+.*$", Pattern.MULTILINE);
    private static final Pattern CONTROLLER = Pattern.compile(
            "^\\s+(bizatlas\\.\\S+)\\s+->\\s+org\\.springframework\\.(?:web\\.bind\\.annotation\\.RestController|stereotype\\.Controller)\\s+.*$",
            Pattern.MULTILINE);
    private static final Pattern MAPPER_TYPE = Pattern.compile(".*Mapper(?:\\$.*)?$");
    private static final Set<String> MAPPER_SQL = Set.of("Select", "Insert", "Update", "Delete",
            "SelectProvider", "InsertProvider", "UpdateProvider", "DeleteProvider");
    private static final Map<String, Set<String>> DEPENDENCIES = Map.ofEntries(
            Map.entry("bizatlas", Set.of()),
            Map.entry("assistant", Set.of("catalog", "common", "formula", "identity", "knowledge")),
            Map.entry("catalog", Set.of()),
            Map.entry("common", Set.of()),
            Map.entry("configuration", Set.of()),
            Map.entry("contract", Set.of()),
            Map.entry("draft", Set.of()),
            // 算式只做十进制运算，知识取证与业务决策留在调用方模块。
            Map.entry("formula", Set.of()),
            Map.entry("identity", Set.of("common", "configuration")),
            Map.entry("knowledge", Set.of("catalog", "common", "identity")),
            Map.entry("planning", Set.of("catalog", "common", "identity", "knowledge", "projectcontext")),
            Map.entry("projectcontext", Set.of()),
            Map.entry("publication", Set.of("assistant", "catalog", "common", "configuration", "draft", "identity", "knowledge")));

    @Test
    void reportProductionSourceQuality() throws Exception {
        Path backend = Path.of("").toAbsolutePath();
        Path script = backend.resolve("../scripts/JavaQuality.java").normalize();
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        // 复用 Maven 在 CI 中已有的入口，同时允许独立脚本对历史工作树跑同一统计。
        var process = new ProcessBuilder(java.toString(), script.toString(), backend.resolve("src/main/java").toString())
                .redirectErrorStream(true).start();
        String report;
        try (var input = process.getInputStream()) {
            report = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(0, process.waitFor(), report);
        System.out.print(report);
    }

    @Test
    void compiledClassesFollowModuleDirection() throws Exception {
        Path classes = Path.of(BizAtlas.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path jdeps = Path.of(System.getProperty("java.home"), "bin", "jdeps");
        var usage = new ProcessBuilder(jdeps.toString(), "--ignore-missing-deps", "-verbose:class",
                "-filter:none", classes.toString()).redirectErrorStream(true).start();
        String output;
        try (var input = usage.getInputStream()) {
            output = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(0, usage.waitFor(), output);
        var matcher = REFERENCE.matcher(output);
        var controllers = new HashSet<String>();
        CONTROLLER.matcher(output).results().forEach(result -> controllers.add(result.group(1)));
        assertFalse(controllers.isEmpty(), "未扫描到 HTTP 接入类");
        var packages = new HashSet<String>();
        while (matcher.find()) {
            String from = module(matcher.group(1));
            String to = module(matcher.group(2));
            packages.add(from);
            packages.add(to);
            assertTrue(from.equals(to) || matcher.group(2).startsWith("bizatlas.contract.error.")
                    || DEPENDENCIES.getOrDefault(from, Set.of()).contains(to), matcher.group());
            // 同包的 HTTP 接入也必须经过用例或投影，包含 Mapper 的嵌套行类型。
            assertFalse(MAPPER_TYPE.matcher(matcher.group(2)).matches()
                    && (!from.equals(to) || controllers.contains(matcher.group(1))), matcher.group());
        }
        // 根启动类没有项目内依赖，至少各业务连接必须确实被扫描到。
        var expected = new HashSet<>(DEPENDENCIES.keySet());
        expected.removeAll(Set.of("bizatlas", "contract"));
        assertTrue(packages.containsAll(expected), "模块依赖扫描缺少预期模块 " + packages);
    }

    @Test
    void eachMapperIsInternalAndOwnsItsXml() throws Exception {
        Path classes = Path.of(BizAtlas.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var checked = new HashSet<String>();
        try (var paths = Files.list(classes.resolve("mapper"))) {
            for (Path file : paths.filter(path -> path.toString().endsWith(".xml")).toList()) {
                String xml = Files.readString(file);
                var match = Pattern.compile("<mapper namespace=\"([^\"]+)\">").matcher(xml);
                assertTrue(match.find(), file.toString());
                Class<?> mapper = Class.forName(match.group(1), false, BizAtlas.class.getClassLoader());
                assertTrue(mapper.isAnnotationPresent(Mapper.class), file.toString());
                assertFalse(Modifier.isPublic(mapper.getModifiers()), mapper.getName());
                assertTrue(checked.add(mapper.getName()), "Mapper namespace 重复 " + mapper.getName());
                for (var method : mapper.getDeclaredMethods()) {
                    assertTrue(xml.contains("id=\"" + method.getName() + "\""), method.toString());
                    for (var annotation : method.getDeclaredAnnotations()) {
                        Class<?> type = annotation.annotationType();
                        Class<?> outer = type.getEnclosingClass();
                        assertFalse(type.getPackageName().equals(Mapper.class.getPackageName())
                                && MAPPER_SQL.contains((outer == null ? type : outer).getSimpleName()), method.toString());
                    }
                }
            }
        }
        assertFalse(checked.isEmpty());
        try (var paths = Files.walk(classes.resolve("bizatlas"))) {
            for (Path file : paths.filter(path -> path.toString().endsWith("Mapper.class")).toList()) {
                String name = classes.relativize(file).toString().replace('/', '.').replace('\\', '.').replace(".class", "");
                assertTrue(checked.contains(name), "Mapper 缺少同归属的 XML " + name);
            }
        }
    }

    private String module(String name) {
        var segments = name.split("\\.");
        return segments.length == 2 ? segments[0] : segments[1];
    }
}
