package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** 以条件写保持内容地址稳定，避免并发上传覆盖已登记对象。 */
final class S3StorageProvider implements StorageProvider {
    private static final String PREFIX = "reference/png/";
    private final String bucket;
    private final S3Client client;

    S3StorageProvider(URI origin, String bucket, String accessKey, String secretKey) {
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))
                || !bucket.matches("bizatlas-v2-[a-z0-9][a-z0-9-]{0,49}")) {
            throw new ValidationException(ResourceErrorCode.OBJECT_STORE_NOT_ISOLATED);
        }
        this.bucket = bucket;
        client = S3Client.builder().endpointOverride(origin).region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(2)).socketTimeout(Duration.ofSeconds(5)))
                .overrideConfiguration(config -> config.apiCallAttemptTimeout(Duration.ofSeconds(6)).apiCallTimeout(Duration.ofSeconds(10)))
                .build();
    }

    @Override
    public void store(ReferenceImage image) throws IOException {
        var key = PREFIX + ReferenceImage.pathKey(image.digest());
        try {
            client.putObject(request -> request.bucket(bucket).key(key).contentType("image/png")
                    .ifNoneMatch("*").metadata(Map.of("sha256", image.digest())), RequestBody.fromBytes(image.bytes()));
        } catch (S3Exception failure) {
            if (failure.statusCode() == 409 || failure.statusCode() == 412) {
                // 对象已被创建时核对原件，不把冲突当作一次成功上传。
                read(image.digest());
                return;
            }
            throw new InfrastructureException(ResourceErrorCode.OBJECT_WRITE_FAILED, ResourceErrorCode.OBJECT_WRITE_FAILED.message(), failure);
        }
    }

    /** 先验证对象的登记摘要和媒体类型，再用实际字节校验内容地址。 */
    @Override
    public ReferenceImage read(String digest) throws IOException {
        var key = PREFIX + ReferenceImage.pathKey(digest);
        try (var body = client.getObject(request -> request.bucket(bucket).key(key))) {
            if (!digest.equals(body.response().metadata().get("sha256")) || !"image/png".equals(body.response().contentType())) {
                throw new InfrastructureException(ResourceErrorCode.OBJECT_METADATA_MISMATCH);
            }
            return ReferenceImage.checked(body, digest);
        } catch (S3Exception failure) {
            throw new InfrastructureException(ResourceErrorCode.OBJECT_READ_FAILED, ResourceErrorCode.OBJECT_READ_FAILED.message(), failure);
        }
    }

    @Override
    public void close() {
        client.close();
    }
}
