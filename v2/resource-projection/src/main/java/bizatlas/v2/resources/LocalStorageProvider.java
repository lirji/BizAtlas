package bizatlas.v2.resources;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** 文件先完整写到同目录临时工件，再以独占创建发布稳定地址。 */
final class LocalStorageProvider implements StorageProvider {
    private final Path root;

    LocalStorageProvider(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }

    @Override
    public void store(ReferenceImage image) throws IOException {
        var target = root.resolve(ReferenceImage.pathKey(image.digest()));
        var temporary = Files.createTempFile(root, ".asset-", ".png");
        try {
            Files.write(temporary, image.bytes());
            try {
                Files.createLink(target, temporary);
            } catch (FileAlreadyExistsException concurrent) {
                // 同摘要重放复用完整对象。若原文件被破坏，拒绝继续使用。
                read(image.digest());
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    public ReferenceImage read(String digest) throws IOException {
        try (var file = Files.newInputStream(root.resolve(ReferenceImage.pathKey(digest)), LinkOption.NOFOLLOW_LINKS)) {
            return ReferenceImage.checked(file, digest);
        }
    }
}
