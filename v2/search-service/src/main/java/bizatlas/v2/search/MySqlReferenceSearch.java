package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/** MySQL 比较通过目录服务发起，Search 不获取目录库连接或 Mapper。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.search", name = "provider", havingValue = "mysql")
class MySqlReferenceSearch implements SearchProvider {
    private static final String UNAVAILABLE = "未读到参考目录的 MySQL 比较候选";
    private final CatalogLookup lookup;
    private final SearchSnapshot snapshot;
    private final Map<String, String> topics;

    MySqlReferenceSearch(SearchSnapshot snapshot, @Value("${bizatlas.search.catalog-origin}") URI origin) {
        if (!SearchEndpoint.isAllowed(origin)) {
            throw new ValidationException(SearchErrorCode.MYSQL_CONFIGURATION_INVALID);
        }
        this.snapshot = snapshot;
        topics = snapshot.modules().stream().collect(Collectors.toUnmodifiableMap(SearchSnapshot.Module::key, SearchSnapshot.Module::topic));
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(4));
        var client = RestClient.builder().baseUrl(origin.toString()).requestFactory(requests).build();
        lookup = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(CatalogLookup.class);
    }

    /** 目录服务根据同一发行摘要复核请求，用已验签原令牌避免代理扩大授权。 */
    @Override
    public List<String> findModuleKeys(String text, String topic, int limit, String callerToken,
                                       boolean externalEmbeddingAllowed) throws IOException {
        try {
            var keys = lookup.candidates(snapshot.sequence(), text, snapshot.sourceSha256(), topic, limit, "Bearer " + callerToken);
            if (keys == null || keys.size() > limit || new HashSet<>(keys).size() != keys.size()) {
                throw new IOException(UNAVAILABLE);
            }
            for (String key : keys) {
                var owner = topics.get(key);
                if (owner == null || topic != null && !topic.equals(owner)) {
                    throw new IOException(UNAVAILABLE);
                }
            }
            return List.copyOf(keys);
        } catch (RestClientException failure) {
            throw new IOException(UNAVAILABLE, failure);
        }
    }

    interface CatalogLookup {
        @GetExchange("/internal/v2/catalog/reference/releases/{sequence}/candidates")
        List<String> candidates(@PathVariable int sequence, @RequestParam String q, @RequestParam String digest,
                                @RequestParam(required = false) String topic, @RequestParam int limit,
                                @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization);
    }
}
