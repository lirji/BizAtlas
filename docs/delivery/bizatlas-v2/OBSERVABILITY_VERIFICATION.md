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

`v2/observability/request-path-dashboard.json` 使用名为 `prometheus` 的数据源，提供请求、延迟、读取层、连接池、线程和调用边数据。持续发送 30 次 R81 请求后，实际采集的直方图给出目录网关 p95 约 23.62 毫秒。本次为本机链路复验。第一轮只有无穷大桶。补齐 5 毫秒至 75 秒的边界，并用固定标签标明分桶版本后，新旧样本在查询时可区分。 [Micrometer OTLP 分桶](https://docs.micrometer.io/micrometer/reference/implementations/otlp.html)

共享容器制品的导入在本机耗时较长，浏览器验收使用回环 Grafana 13.3.2 及官方 Prometheus 数据源插件，连接原共享 Prometheus。浏览器完成登录、看板导入和六个面板回读，六个查询请求均返回 200。Prometheus 和 Tempo 继续使用开发基座实例。证据为 `.runtime/bizatlas-v2/dashboard-sustained-r81-receipt.json`、`grafana-r81-browser.log` 和 `grafana-r81-request-path.png`。 [Grafana 数据源](https://grafana.com/docs/grafana/latest/datasources/prometheus/)

证据位于 `.runtime/bizatlas-v2/shared-observability-r81.log`、`shared-observability-r81-receipt.json` 和 `metrics-bridge-start.log`。异步任务与 MQ、各依赖跨度、模型费用和持续告警继续纳入下一批。

## 指标桥健康检查

指标桥通过 Collector 自带的 `http://127.0.0.1:14319/health/ready` 检查实际运行状态。原容器定时执行配置验证，机器负载升高时曾花费约 34 秒并被误判为不健康。将配置验证留在启动及交付环节。实际重建后健康接口返回 200，向 `14318/v1/metrics` 发出标识样本，已在共享 Prometheus 核对值 `1` 与项目标签。证据见 `.runtime/bizatlas-v2/metrics-bridge-health-r81.log` 及同名 `-receipt.json`。 [Collector 健康扩展](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/extension/healthcheckextension/README.md)

## Loki 目录排障

可选 `logs` profile 从本机 Gateway 和 Catalog 的 ECS 文件收集目录降级与成功事件。Collector 保留事件码和 Trace ID，按固定服务名入库。日志正文、请求载荷、令牌和任意 ECS 附加字段留在本机原始文件。采集端使用专用状态目录保存文件位点和有界发送队列，遇 Loki 不可用按队列和重试时间预算恢复。 [Collector 文件接收](https://raw.githubusercontent.com/open-telemetry/opentelemetry-collector-contrib/v0.159.0/receiver/filelogreceiver/README.md) · [Loki OTLP 接入](https://grafana.com/docs/loki/latest/send-data/otel/)

```sh
mkdir -p -m 700 .runtime/bizatlas-v2/local .runtime/bizatlas-v2/log-bridge
export BIZATLAS_V2_LOG_UID="$(id -u)" BIZATLAS_V2_LOG_GID="$(id -g)"
docker compose -f v2/observability/compose.yaml --profile logs up -d --no-deps logs-bridge
export LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs
export SPRING_APPLICATION_JSON='{"logging":{"level":{"bizatlas.v2.catalog.CatalogApi":"DEBUG"}}}'
```

同时沿用本页 OTLP 追踪环境变量。启动日志目录须对当前用户可读。使用 LogQL 查询 `{service_namespace="bizatlas-v2",service_name="bizatlas-v2-gateway"} | traceId = "<trace-id>"`，同一标识可查询 Tempo。启用 Catalog 的 DEBUG 事件后也可查真实目录读成功。Collector 只读最近一小时的源文件，专用状态目录按本机演练保留。MQ、任务及 AI 日志随相应 Trace 链路继续实施。

在共享 Loki 3.7.6 和 Tempo 3.0.0 上实测 R81 目录读取、目录进程停止时的 503 和恢复后读取，分别回读一条对应事件。停止 Collector 时请求仍按目录故障返回 503，重启后读取停机期间写入的事件。此前已入库的成功事件未重复，注入的未批准日志行未入库。成功和故障均能在 Tempo 查到同一 Trace ID。证据为 `.runtime/bizatlas-v2/l5-loki-verification-final.log`、`l5-loki-collector-validate.log` 和 `l5-loki/receipt.json`。长时日志量、Loki 接收端中断及跨 MQ 追踪尚待验收。

## 知识使用的网关与权威追踪

Knowledge Authority 复用 `BIZATLAS_V2_TRACE_EXPORT_ENABLED` 及既有 OTLP 端点配置。读取端口和浏览器会话沿原验收设置。Authority 的 RocketMQ 依赖图携带 Okio 3.4.0，会覆盖 OTLP 发送器使用的 OkHttp 5.5.0 配套 Okio，启用导出后实测出现 `NoSuchMethodError`。Authority 排除 RocketMQ 带入的旧版 Okio，制品内保留 OkHttp 配套的 3.18.1。

隔离 R81 浏览器读取经 OIDC、Gateway 和 Authority 回读成功。隔离 OTLP 接收端回执显示，Authority 服务器 Span 的父节点是网关客户端 Span，二者共享 Trace ID。知识使用及撤回、失权、停机的浏览器回归通过。证据为 `.runtime/bizatlas-v2/knowledge-use/browser-trace-proof.log`。切换依赖后实测作者送审、审核员批准并发行和撤回，RocketMQ 分别确认一个真实事件。回执为 `.runtime/bizatlas-v2/knowledge-use/governance-dependency-regression.log`。HTTP 读取已取证，异步消息和全部服务的追踪仍按 [技术验收](TECH_ACCEPTANCE.md) 继续验证。
