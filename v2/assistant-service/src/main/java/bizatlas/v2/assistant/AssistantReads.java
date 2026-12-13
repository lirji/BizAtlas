package bizatlas.v2.assistant;

import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;

/** 在线问答共用本机连接池。令牌和取消句柄归单次请求，模型供应商使用独立客户端。 */
record AssistantReads(HttpClient client, MeterRegistry meters) implements AutoCloseable {
    /** 仅在 HTTP 应用退出时关闭，流式请求中断只取消自身的读取。 */
    @Override
    public void close() {
        // 销毁时不无限等待尚未交付正文的上游。
        client.shutdownNow();
    }
}
