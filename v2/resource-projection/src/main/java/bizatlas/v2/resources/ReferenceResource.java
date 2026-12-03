package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.springframework.boot.SpringApplication;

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
