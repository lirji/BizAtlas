package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import tools.jackson.databind.ObjectMapper;

/** 本机迁移原始参考素材，在线模式按精确知识版本提供授权回读。 */
public final class ReferenceResource {
    private ReferenceResource() {}

    /** 以稳定摘要连接存储端和实际字节，不接受可写 URL 或任意对象键。 */
    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "" : args[0];
        if ("serve".equals(command) && args.length == 1) {
            SpringApplication.run(ResourceRuntime.class);
            return;
        }
        if ("import-manifest".equals(command) || "backup-manifest".equals(command) || "verify-manifest".equals(command)) {
            manifestCommand(command, args);
            return;
        }
        if (!("store".equals(command) && args.length == 2 || "read".equals(command) && args.length == 3)) {
            throw new IllegalArgumentException("参数为 store <png> 或 read <sha256> <new-file>");
        }
        try (var storage = provider()) {
            if ("store".equals(command)) {
                try (var source = Files.newInputStream(Path.of(args[1]))) {
                    var image = ReferenceImage.read(source);
                    storage.store(image);
                    System.out.println(image.digest());
                }
            } else {
                var image = storage.read(args[1]);
                Files.write(Path.of(args[2]), image.bytes(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                System.out.println(image.digest());
            }
        }
    }

    /** 用冻结清单限定迁移范围。完整回执只在所有对象校验通过后输出。 */
    private static void manifestCommand(String command, String[] args) throws Exception {
        boolean verify = "verify-manifest".equals(command);
        if (args.length != (verify ? 3 : 4)) {
            throw new ValidationException(ResourceErrorCode.MANIFEST_COMMAND_INVALID);
        }
        var json = new ObjectMapper();
        var digests = new ReferenceAssets(Path.of(args[1]), args[2], json).objectDigests();
        long bytes = 0;
        try (var storage = provider()) {
            if (verify) {
                for (var digest : digests) bytes += storage.read(digest).bytes().length;
            } else {
                try (var directory = new LocalStorageProvider(Path.of(args[3]))) {
                    boolean restore = "import-manifest".equals(command);
                    var source = restore ? directory : storage;
                    var target = restore ? storage : directory;
                    if (restore) {
                        // 本地包缺文件或摘要不一致时先发现，避免从未完成备份回灌。
                        for (var digest : digests) source.read(digest);
                    }
                    for (var digest : digests) {
                        target.store(source.read(digest));
                        bytes += target.read(digest).bytes().length;
                    }
                }
            }
        }
        System.out.println(json.writeValueAsString(Map.of("manifestSha256", args[2], "objects", digests.size(), "bytes", bytes)));
    }

    static StorageProvider provider() throws Exception {
        return switch (System.getenv().getOrDefault("BIZATLAS_V2_STORAGE_PROVIDER", "local")) {
            case "local" -> new LocalStorageProvider(Path.of(required("BIZATLAS_V2_STORAGE_DIR")));
            case "s3" -> new S3StorageProvider(URI.create(required("BIZATLAS_V2_S3_ORIGIN")),
                    required("BIZATLAS_V2_S3_BUCKET"), required("BIZATLAS_V2_S3_ACCESS_KEY"), required("BIZATLAS_V2_S3_SECRET_KEY"));
            default -> throw new ValidationException(ResourceErrorCode.STORAGE_TYPE_INVALID);
        };
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new ValidationException(ResourceErrorCode.STORAGE_CONFIGURATION_MISSING, ResourceErrorCode.STORAGE_CONFIGURATION_MISSING.format(key));
        }
        return value;
    }
}
