package bizatlas.v2.authority.infrastructure;

import bizatlas.contract.error.ValidationException;

import bizatlas.v2.authority.domain.PublicationErrorCode;

import static bizatlas.v2.authority.domain.PublicationErrorCode.CONFLICT;
import static bizatlas.v2.authority.domain.PublicationErrorCode.FORBIDDEN;
import static bizatlas.v2.authority.domain.PublicationErrorCode.MISSING;
import static bizatlas.v2.authority.domain.PublicationErrorCode.UNAVAILABLE;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.application.ReviewIntakeSource;
import bizatlas.v2.authority.application.SubmitReview.Rejected;
import bizatlas.v2.authority.domain.ReviewSubmission;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 从固定的生产服务回读作者预览过的精确草稿和素材。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.authority", name = {"governance.enabled", "review-intake.enabled"}, havingValue = "true")
class ProductionDraftSnapshots implements ReviewIntakeSource {
    private static final int MAX_JSON_BYTES = 1024 * 1024;
    private static final int MAX_PNG_BYTES = 2 * 1024 * 1024;
    private static final String TARGET = "/api/v2/production/drafts/";
    private static final String REFERENCE = "?workspace=reference";
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final Set<String> REUSE = Set.of("ORIGINAL", "LICENSED");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json;
    private final URI origin;

    ProductionDraftSnapshots(ObjectMapper json, @Value("${bizatlas.authority.review-intake.production-origin}") URI origin) {
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || origin.getRawUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !origin.getPath().isEmpty() && !"/".equals(origin.getPath())) {
            throw new ValidationException(PublicationErrorCode.PRODUCTION_ENDPOINT_INVALID);
        }
        this.json = json;
        this.origin = origin;
    }

    @Override
    public Snapshot read(ReviewSubmission command, String token) {
        String path = TARGET + command.draftId();
        try {
            var represented = json.readValue(get(path + REFERENCE, token, "application/json", MAX_JSON_BYTES), Draft.class);
            if (represented == null || represented.images() == null || !command.draftId().equals(represented.id())
                    || command.revision() != represented.revision()
                    || !command.assetIds().equals(represented.images().stream().map(Image::id).sorted().toList())) {
                throw new Rejected(CONFLICT);
            }
            var images = new ArrayList<Attachment>();
            for (var image : represented.images()) {
                requireMetadata(image);
                var bytes = get(path + "/images/" + image.id() + REFERENCE, token, "image/png", MAX_PNG_BYTES);
                if (bytes.length < PNG_SIGNATURE.length || !Arrays.equals(bytes, 0, PNG_SIGNATURE.length,
                        PNG_SIGNATURE, 0, PNG_SIGNATURE.length)) {
                    throw new Rejected(UNAVAILABLE);
                }
                images.add(new Attachment(image, bytes));
            }
            return new Snapshot(represented.content(), represented.base(), List.copyOf(images));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Rejected(UNAVAILABLE, interrupted);
        } catch (IOException | JacksonException failure) {
            throw new Rejected(UNAVAILABLE, failure);
        }
    }

    private byte[] get(String path, String token, String contentType, int budget) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(4))
                .header("Authorization", "Bearer " + token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            switch (response.statusCode()) {
                case 200 -> { }
                case 401, 403 -> throw new Rejected(FORBIDDEN);
                case 404 -> throw new Rejected(MISSING);
                default -> throw new Rejected(UNAVAILABLE);
            }
            var type = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0];
            if (!contentType.equalsIgnoreCase(type)) {
                throw new Rejected(UNAVAILABLE);
            }
            var bytes = body.readNBytes(budget + 1);
            if (bytes.length > budget) {
                throw new Rejected(UNAVAILABLE);
            }
            return bytes;
        }
    }

    private static void requireMetadata(Image image) {
        if (!valid(image.caption(), 200) || !valid(image.alt(), 400) || !valid(image.permissionNote(), 400)
                || image.reuse() == null || !REUSE.contains(image.reuse()) || "LICENSED".equals(image.reuse()) && image.sourceUrl() == null
                || image.sourceUrl() != null && !valid(image.sourceUrl(), 512)) {
            throw new Rejected(UNAVAILABLE);
        }
    }

    private static boolean valid(String text, int limit) {
        return text != null && !text.isBlank() && text.length() <= limit;
    }

    record Draft(String id, long revision, Base base, DraftContent content, List<Image> images) {}
}
