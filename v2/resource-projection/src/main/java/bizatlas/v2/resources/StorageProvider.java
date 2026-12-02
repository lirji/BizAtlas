package bizatlas.v2.resources;

import java.io.IOException;

/** 统一以校验过的内容标识创建和读取对象。 */
interface StorageProvider extends AutoCloseable {
    void store(ReferenceImage image) throws IOException;

    ReferenceImage read(String digest) throws IOException;

    @Override
    default void close() {}
}
