package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 本批召回限定在与目录服务共享的冻结模块输入。 */
record SearchSnapshot(int sequence, String sourceSha256, List<Module> modules) {
    private static final int MAX_MODULES = 10_000;

    SearchSnapshot {
        if (sequence <= 0 || sourceSha256 == null || !sourceSha256.matches("[a-f0-9]{64}")
                || modules == null || modules.isEmpty() || modules.size() > MAX_MODULES) {
            throw new ValidationException(SearchErrorCode.INVALID_RELEASE);
        }
        var keys = new HashSet<String>();
        for (Module module : modules) {
            if (module == null || !valid(module.topic(), 96) || !valid(module.key(), 117)
                    || !module.key().matches("module\\.[a-z0-9.-]{1,110}")
                    || !module.key().startsWith("module." + module.topic() + ".")
                    || !valid(module.title(), 180) || !valid(module.summary(), 1800) || !keys.add(module.key())) {
                throw new ValidationException(SearchErrorCode.INVALID_MODULE);
            }
        }
        modules = List.copyOf(modules);
    }

    private static boolean valid(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    record Module(String topic, String key, String title, String summary) {}

    @Configuration(proxyBeanMethods = false)
    static class SeedConfiguration {
        @Bean
        SearchSnapshot referenceSnapshot(ObjectMapper json, @Value("${bizatlas.search.seed-path}") Path path) throws IOException {
            try (var source = Files.newInputStream(path)) {
                return json.readValue(source, SearchSnapshot.class);
            }
        }
    }
}
