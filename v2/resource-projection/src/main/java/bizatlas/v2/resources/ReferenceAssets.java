package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import tools.jackson.databind.ObjectMapper;

/** 登记表把授权业务素材标识绑定到原始字节摘要，避免通过任意存储键访问对象。 */
final class ReferenceAssets {
    private final Map<Key, String> digests;

    ReferenceAssets(Path manifest, String expected, ObjectMapper json) throws IOException {
        byte[] payload;
        try (var input = Files.newInputStream(manifest)) {
            payload = input.readNBytes(128_001);
        }
        if (payload.length > 128_000 || !ReferenceImage.sha256(payload).equals(expected)) {
            throw new ValidationException(ResourceErrorCode.MANIFEST_DIGEST_MISMATCH);
        }
        var file = json.readValue(payload, Manifest.class);
        if (file.assets() == null || file.assets().isEmpty() || file.assets().size() > 1000) {
            throw new ValidationException(ResourceErrorCode.MANIFEST_ASSETS_INVALID);
        }
        digests = file.assets().stream().collect(Collectors.toUnmodifiableMap(
                asset -> new Key(asset.sequence(), asset.knowledgeId(), asset.version(), asset.assetId()),
                Asset::verifiedDigest));
    }

    String digest(Key key) {
        return digests.get(key);
    }

    /** 多个知识引用可以共用同一原件，迁移只处理唯一内容地址。 */
    List<String> objectDigests() {
        return digests.values().stream().distinct().sorted().toList();
    }

    record Key(int sequence, String knowledgeId, int version, String assetId) {
        Key {
            if (sequence < 1 || version < 1 || knowledgeId == null || knowledgeId.length() > 191
                    || !knowledgeId.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")
                    || assetId == null || !assetId.matches("[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")) {
                throw new ValidationException(ResourceErrorCode.PRECISE_ASSET_REQUIRED);
            }
        }
    }

    record Manifest(List<Asset> assets) {}
    record Asset(int sequence, String knowledgeId, int version, String assetId, String sha256) {
        String verifiedDigest() {
            ReferenceImage.pathKey(sha256);
            return sha256;
        }
    }
}
