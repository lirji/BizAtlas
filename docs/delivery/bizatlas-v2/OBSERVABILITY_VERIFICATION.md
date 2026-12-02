# V2 请求链路与运行指标

复用开发基座的 OTel Collector、Tempo 和 Prometheus。Gateway 与目录的链路直接进入现有 Collector。应用 Micrometer 指标经独立回环桥接器进入同一个 Prometheus。桥接器只接收两个应用名的指标，队列与内存有界，于共享开发网络内部走远程写入。 [OTel 导出约定](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.159.0/exporter/prometheusremotewriteexporter/README.md) · [Tempo 调用图](https://grafana.com/docs/tempo/latest/metrics-from-traces/service_graphs/)

## 本机接入

先在 `dev-infra` 启用共享可观测栈，再运行桥接器。保持本机入口绑定回环。变量注入 V2 启停器或应用服务进程。

```sh
docker compose -f v2/observability/compose.yaml up -d --wait
export BIZATLAS_V2_TRACE_EXPORT_ENABLED=true
export MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT=http://127.0.0.1:4318/v1/traces
export BIZATLAS_V2_METRICS_EXPORT_ENABLED=true
export MANAGEMENT_OTLP_METRICS_EXPORT_URL=http://127.0.0.1:14318/v1/metrics
export MANAGEMENT_OTLP_METRICS_EXPORT_AGGREGATION_TEMPORALITY=cumulative
export LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs
```

演练使用 5 秒指标上报周期与全采样。采样后生成的 Tempo 调用计数代表所采跨度。共享 Prometheus 的原生 Micrometer 计数按实际功能读写记录。操作日志留在受限运行目录。 [结构化日志](https://docs.spring.io/spring-boot/reference/features/logging.html)

## 实际请求和排障

经统一入口发出 18 次 R81 PLM 模块读取。Tempo 同一 Trace 包含 Gateway 与目录各 6 个 span，目录 HTTP 服务 span 的父节点为 Gateway HTTP 客户端 span。Prometheus 可查首条 Gateway 至目录的调用边，以及目录读取层 L1 17 次、MySQL 1 次、L2 0 次。此次验收关闭 L2。Hikari 活跃、等待及最大连接数和 JVM 活跃线程均有实际样本。

实际停止本次目录进程，再次经 Gateway 读取返回 503 及 `CATALOG_UNAVAILABLE`。按该请求的 Trace ID 在 Tempo 查询，使用网关指标按路由和状态过滤，可以看到 503。网关 23 条结构化事件均为可解析的 ECS JSON。

`v2/observability/request-path-dashboard.json` 使用共享 Grafana 的 `prometheus` 源，提供请求、延迟、读取层、连接池、线程和调用边数据。从共享 Grafana 的导入入口加载文件。已对六个面板实际执行八条 PromQL，均返回时序样本。浏览器导入验收待共享镜像就绪。 [Grafana 看板配置](https://grafana.com/docs/grafana/latest/administration/provisioning/)

证据位于 `.runtime/bizatlas-v2/shared-observability-r81.log`、`shared-observability-r81-receipt.json` 和 `metrics-bridge-start.log`。异步任务与 MQ、各依赖跨度、模型费用和持续告警继续纳入下一批。
