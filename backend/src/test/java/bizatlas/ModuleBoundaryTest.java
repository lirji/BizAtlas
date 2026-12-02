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
    private static final Map<String, Set<String>> DEPENDENCIES = Map.of(
            "bizatlas", Set.of(),
            "assistant", Set.of("catalog", "common", "identity", "knowledge"),
            "catalog", Set.of(),
            "common", Set.of(),
            "configuration", Set.of(),
            "contract", Set.of(),
            "identity", Set.of("common", "configuration"),
            "knowledge", Set.of("catalog", "common", "identity"),
            "planning", Set.of("catalog", "common", "identity", "knowledge"),
            "publication", Set.of("assistant", "catalog", "common", "configuration", "identity", "knowledge"));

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
        var packages = new HashSet<String>();
        while (matcher.find()) {
            String from = module(matcher.group(1));
            String to = module(matcher.group(2));
            packages.add(from);
            packages.add(to);
            assertTrue(from.equals(to) || DEPENDENCIES.getOrDefault(from, Set.of()).contains(to), matcher.group());
            assertFalse(!from.equals(to) && matcher.group(2).matches(".*Mapper(?:\\$.*)?$"), matcher.group());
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
