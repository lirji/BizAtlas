package bizatlas.v2.search;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.contracts.GovernanceDeadLetter;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

/** 在业务索引旁保留执行声明、完成回执与死信，统一使用创建语义。 */
final class SearchProjectionJournal {
    private static final int MAX_RECEIPT_BYTES = 8 * 1024;
    private final HttpClient client;
    private final ObjectMapper json;
    private final URI index;
    private final String apiKey;

    SearchProjectionJournal(HttpClient client, ObjectMapper json, URI search, String projectionIndex, String apiKey) {
        this.client = client;
        this.json = json;
        this.index = search.resolve("/" + projectionIndex + "-journal/");
        this.apiKey = apiKey;
    }

    /** 在任何投影副作用之前声明稳定事件，异参重用 UUID 不得进入业务分支。 */
    void claim(PublicationProjection.Event event) throws IOException, InterruptedException {
        store("claim-" + event.eventId(), event);
    }

    /** 完成回执写入失败时保留 Broker 位点，恢复后仍以原事件核对投影。 */
    void complete(PublicationProjection.Event event) throws IOException, InterruptedException {
        store("applied-" + event.eventId(), event);
    }

    void reject(GovernanceDeadLetter failure) throws IOException, InterruptedException {
        store("dead-" + failure.failureId(), failure);
    }

    /** 使用 ES 创建语义保存回执，冲突时回读内容识别同一事件重放及异参冲突。 */
    private void store(String id, Object receipt) throws IOException, InterruptedException {
        byte[] bytes = json.writeValueAsBytes(receipt);
        var request = request("_create/" + id).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status == HttpStatus.CREATED.value()) {
            return;
        }
        if (status != HttpStatus.CONFLICT.value()) {
            throw new InfrastructureException(SearchProjectionErrorCode.JOURNAL_UNAVAILABLE);
        }
        var prior = client.send(request("_doc/" + id).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var body = prior.body()) {
            byte[] stored = body.readNBytes(MAX_RECEIPT_BYTES + 1);
            if (prior.statusCode() != HttpStatus.OK.value() || stored.length > MAX_RECEIPT_BYTES) {
                throw new InfrastructureException(SearchProjectionErrorCode.JOURNAL_UNAVAILABLE);
            }
            if (!json.readTree(bytes).equals(json.readTree(stored).path("_source"))) {
                throw new InfrastructureException(SearchProjectionErrorCode.JOURNAL_CONFLICT);
            }
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(index.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Authorization", "ApiKey " + apiKey);
    }
}
