# V2 运行依赖与架构门禁

ArchUnit 1.5.1 从实际编译类检查三项约束。领域包保持纯业务依赖，应用与 HTTP 层通过业务端口协作，手写 SQL 留在 Mapper XML。Java 21 的 Maven 验证通过三项测试。 [ArchUnit](https://github.com/TNG/ArchUnit/releases/tag/v1.5.1)

以 CycloneDX Maven 2.9.3 生成运行范围清单。初扫得到 14 条依赖公告匹配，覆盖 8 个坐标。BOM 对齐 gRPC 1.82.3、Guava 33.7.2-jre、HttpClient 5.6.5 与 HttpCore 5.4.4、LZ4 1.11.4 及 OpenTelemetry 1.67.0。更新后的 CycloneDX 1.6 清单含 8 个 V2 制品及共 368 个组件。使用校验过 SHA-256 的 OSV Scanner 2.7.1 复扫，返回 0 条匹配。 [CycloneDX](https://github.com/CycloneDX/cyclonedx-maven-plugin/releases) · [OSV Scanner](https://github.com/google/osv-scanner/releases/tag/v2.7.1)

补丁后的实际回归覆盖 Nacos 与网关 JWT、父子 OTLP span、主体限流、Redis 缓存和 MySQL 回源。RocketMQ 对账再次回读 175/175，并验证消息服务和搜索失联及再次消费。MinIO 路径重新校验授权和原 PNG 字节。

V2 CI 用同一 Maven 命令生成清单，运行固定版本扫描器并上传 SBOM 与报告。运行证据位于 `.runtime/bizatlas-v2/` 的 `architecture-sbom.log`、`architecture-sbom-remediation.log`、`maven-osv-r81.json`、`maven-osv-r81-after.json`、`secured-deps-nacos.log` 和 `secured-deps-reconciliation.log`。以上清单覆盖 Maven 运行依赖。容器基础镜像、独立中间件发行物和生产配置继续各自验收。

L5 专项首两批解析到 networknt JSON Schema 3.0.7 与 Springdoc WebMVC API 3.2.1。十个制品构建、十项代码测试、MySQL 事务断言及 Maven Runtime SBOM 扫描通过。第二批本机 Docker 镜像列表查询挂起，对账回归以同一测试断言直连隔离 MySQL 复验。OSV 未返回受影响 Maven 运行依赖。证据为 `.runtime/bizatlas-v2/l5-openapi-reactor-focused.log`、`l5-openapi-mysql-test.log` 和 `l5-openapi-osv.json`。
