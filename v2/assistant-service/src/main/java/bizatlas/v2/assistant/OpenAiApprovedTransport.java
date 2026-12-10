package bizatlas.v2.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URI;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import com.openai.core.RequestOptions;
import com.openai.core.http.Headers;
import com.openai.core.http.HttpClient;
import com.openai.core.http.HttpMethod;
import com.openai.core.http.HttpRequest;
import com.openai.core.http.HttpResponse;
import com.openai.errors.OpenAIIoException;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** 仅发送至批准的模型端点。禁用底层重定向、自动重试及环境代理，避免一次额度承载两次出站。 */
final class OpenAiApprovedTransport implements HttpClient {
    private final URI endpoint;
    private final OkHttpClient client;

    OpenAiApprovedTransport(URI origin) {
        endpoint = URI.create(origin.toString() + "/chat/completions");
        client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(SpringAssistantModel.TIMEOUT).build();
    }

    @Override
    public HttpResponse execute(HttpRequest source, RequestOptions options) {
        try {
            return wrap(call(source).execute());
        } catch (IOException failure) {
            throw new OpenAIIoException("OpenAI transport failed", failure);
        }
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(HttpRequest source, RequestOptions options) {
        var call = call(source);
        var result = new CompletableFuture<HttpResponse>();
        result.whenComplete((response, failure) -> {
            if (result.isCancelled()) call.cancel();
        });
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call request, IOException failure) {
                result.completeExceptionally(new OpenAIIoException("OpenAI transport failed", failure));
            }

            @Override
            public void onResponse(Call request, Response response) {
                if (!result.complete(wrap(response))) response.close();
            }
        });
        return result;
    }

    private Call call(HttpRequest source) {
        if (!endpoint.equals(URI.create(source.url())) || source.method() != HttpMethod.POST || source.body() == null) {
            throw new OpenAIIoException("The OpenAI request is outside its configured endpoint");
        }
        var builder = new Request.Builder().url(endpoint.toString()).post(new RequestBody() {
            @Override
            public MediaType contentType() {
                String type = source.body().contentType();
                return type == null ? null : MediaType.parse(type);
            }

            @Override
            public long contentLength() {
                return source.body().contentLength();
            }

            @Override
            public boolean isOneShot() {
                return true;
            }

            @Override
            public void writeTo(BufferedSink sink) {
                source.body().writeTo(sink.outputStream());
            }
        });
        source.headers().names().forEach(name -> source.headers().values(name).forEach(value -> builder.addHeader(name, value)));
        return client.newCall(builder.build());
    }

    private static HttpResponse wrap(Response response) {
        return new HttpResponse() {
            @Override
            public int statusCode() {
                return response.code();
            }

            @Override
            public Headers headers() {
                var headers = Headers.builder();
                for (int index = 0; index < response.headers().size(); index++) {
                    headers.put(response.headers().name(index), response.headers().value(index));
                }
                return headers.build();
            }

            @Override
            public InputStream body() {
                return response.isSuccessful() ? Objects.requireNonNull(response.body()).byteStream()
                        : InputStream.nullInputStream();
            }

            @Override
            public void close() {
                response.close();
            }
        };
    }

    @Override
    public void close() {
        client.dispatcher().cancelAll();
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }
}
