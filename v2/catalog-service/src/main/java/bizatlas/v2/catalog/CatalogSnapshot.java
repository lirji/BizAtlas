package bizatlas.v2.catalog;

import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/** 受控目录种子的输入结构。批次没有通过完整性校验前不能申请发行锁。 */
record CatalogSnapshot(int sequence, String sourceSha256, List<Module> modules) {
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern MODULE_KEY = Pattern.compile("module\\.[a-z0-9.-]{1,110}");
    private static final String INVALID_SNAPSHOT = "目录快照的发行、字段或模块行不符合契约";

    CatalogSnapshot {
        if (sequence <= 0 || sourceSha256 == null || !HASH.matcher(sourceSha256).matches()
                || modules == null || modules.isEmpty()) {
            throw new IllegalArgumentException(INVALID_SNAPSHOT);
        }
        var seen = new HashSet<String>();
        for (var module : modules) {
            if (module == null || !validText(module.topic(), 96) || !validText(module.key(), 117)
                    || !MODULE_KEY.matcher(module.key()).matches() || !module.key().startsWith("module." + module.topic() + ".")
                    || !validText(module.title(), 180) || !validText(module.summary(), 1800) || !seen.add(module.key())) {
                throw new IllegalArgumentException(INVALID_SNAPSHOT);
            }
        }
        modules = List.copyOf(modules);
    }

    private static boolean validText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    record Module(String topic, String key, String title, String summary) {}
}
