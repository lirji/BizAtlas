# 首条微服务链路验证

基线为 R81，使用 Java 21 构建两个独立制品。有效依赖树回读 Boot 4.0.10、Gateway 和 LoadBalancer 5.0.5、Nacos 客户端 3.1.1、MyBatis-Plus 3.5.18。

目录快照从实际 R81 源目录导出 175 个模块。通过 Flyway 和 Mapper XML 装载到 dev-infra MySQL 8.4 的独立 `bizatlas_v2_catalog` 库。测试请求以发行号和模块键查 `module.manufacturing.plm-change`，核对 JSON 源文件的 SHA-256。第二次启动读回原记录。

| 运行验证 | 实测 |
| --- | --- |
| 默认 `local-static` 寻址 | 网关与目录服务分别验签名、受众和权限。伪造身份头及坏签名返回 401，缺 `catalog.read` 返回 403，未知发行或模块返回 404。下游停止时网关返回错误且未披露目录 |
| 实际 Nacos 3.1.1 | 使用官方发行归档和一致的发布校验值启动本机独立实例。在独立命名空间发布两份配置，Gateway 与目录分别读回配置并注册，网关通过 LoadBalancer 找到目录服务。目录服务停止时收到注册移除，再启动复用同一目录 |
| 源配置实际消费 | 启用 `nacos` 时启动环境不传快照路径。目录服务从 Nacos 配置获得路径，日志回读 R81 及 175 个模块。网关从同组另一个配置取得连接超时 |
| 令牌与权限 | 测试发行者用临时 RSA 密钥签发 JWT，两端真实执行验证。真实组织账号映射、所有业务域的行权限及撤权属于迁移后续用例 |
| 跨服务追踪 | OpenTelemetry 在实际 Nacos 寻址时向临时回环接收端输出 OTLP。对同一个请求检查 traceId 和父子 spanId，证明网关到目录服务的关联。指标及追踪导出各自默认关闭，验收显式开启追踪 |

本机尚有两项工程观察。Flyway 在 MySQL 8.4 输出官方验证版本提示，当前迁移和幂等重读已实测通过。Mac Netty 使用系统 DNS 回退，本条回环路由仍可完成。复验中的本地 MySQL 启动耗时超过了最初的测试等待窗口，重新运行时已观察到追踪和权限断言通过。原始日志存于 `.runtime/bizatlas-v2/`，包括 `smoke-dev-infra-final.log`、`smoke-nacos.log`、`tracing-nacos.log` 和 `cache-nacos-smoke.log`。 [首条契约](CONTRACTS.md) · [迁移进度](PROGRESS_STATE.md) · [Spring Boot 可观测性](https://docs.spring.io/spring-boot/4.0/reference/actuator/observability.html)
