# BizAtlas V2.0 技术选型

## 第一阶段依赖矩阵

截至 2026-12-02，Spring Cloud 2025.1.5 的发布说明列出 Boot 4.0.x 和 4.1.x。Spring Cloud Alibaba 已发布 2025.1.0.0 的支持矩阵是 Boot 4.0.x，并固定 Nacos 客户端 3.1.1。开发分支的 POM 已有后续组合，正式依赖使用已发布的版本。V2 首批试运行组合为 JDK 21、Boot 4.0.10、Spring Cloud 2025.1.5 和 Alibaba 2025.1.0.0。必须通过 Maven 依赖树、JDK21 打包及 Nacos 实际注册与配置回读才能记为验证通过。 [Spring 上游发行](https://spring.io/blog/category/releases/?page=1) · [Spring Cloud 2025.1.5](https://spring.io/blog/2026/11/20/spring-cloud-2025-1-5-has-been-released/) · [Alibaba 版本矩阵](https://sca.aliyun.com/docs/2025.x/overview/version-explain/) · [Alibaba 固定发行](https://github.com/alibaba/spring-cloud-alibaba/releases/tag/2025.1.0.0)

| 能力 | 决策与实际职责 | 初次验收 |
| --- | --- | --- |
| Maven、JDK、治理基线 | `v2/pom.xml` 管理统一依赖树。Java 21、独立 Boot/Cloud/Alibaba BOM。V1 当前 Boot 4.1.3 继续交付知识 | 02。启动 Gateway 和一个实际知识读取服务，核有效版本和异常降级 |
| API 与调用 | Spring Cloud Gateway Server WebFlux 处理显式路由和预算，Spring HTTP Service Client 与 LoadBalancer 用于后续同步服务调用。Resilience4j 用于读路由时间预算和熔断。首条目录路径使用 Gateway 5.0.5 所依赖的 Bucket4j 8.15.0 在实例内限制已验签主体 | 02。验证限流、补充令牌、路由失联和追踪；跨网关配额及租户治理随实际业务推进 |
| 身份与配置 | Spring Security OAuth2 Resource Server 校验签名、issuer、audience 和 scope。Keycloak 26.8.2 用于本机真实 OIDC 验证。网关浏览器预览启用 OAuth2 Client 及服务端会话。知识权威以稳定外部主体确认实际空间授权。Nacos Discovery 和 Config 独立启用 | 02 与 04。实际浏览器 PKCE、受众、会话和身份停用已验证。应用凭据由受限配置注入。 [浏览器架构](FRONTEND_ARCHITECTURE.md) |
| 权威持久化 | MySQL 8.4、MyBatis-Plus Mapper XML、Flyway。共享实例可接受，逻辑库、账号及迁移记录独立 | 02–04。首批编排真实历史发行目录。对比源摘要并按版本回查 |
| 多级缓存 | Caffeine 配 Redis 7，发送带修订的失效事件，权威更正后再核披露许可。Redisson 留给需要分布式协调而又无法使用已存在唯一键的场景 | 03 和 05。L1、L2、回源及授权撤回分别计量，核跨实例失效 |
| 搜索 | Elasticsearch 9.4.8 与同版 SmartCN，Lucene 10.3.2 和 MySQL 提供同源对照。Java 使用有界 HTTP、固定索引映射和版本别名。混合分支试用本机 Nomic 768 维 | 03 与 06。R81 排序、重建回退和混合查询已实测。历史正文、独立盲测和知识召回继续验证 |
| 图谱 | Neo4j 5.26.34 LTS、Java Driver 6.1.0 按权威快照建立可重建投影，保留版本条件、跨域路径和来源 | 03。实际 PLM 两跳通过；对接在线披露与撤回后扩展规则影响分析与 Graph RAG |
| 对象存储 | AWS SDK Java v2 2.59.11 的 S3 兼容客户端，本地与对象实现共享摘要契约。优先复用 dev-infra 网关 | 03。PNG 条件写与回读已实测。在线鉴权、精确版本签名链接与备份恢复按资源领域推进 |
| 事件与调度 | RocketMQ 5.5.1 及同版 Java 客户端，事务 Outbox、幂等消费者。XXL-JOB 3.5.0 驱动持久化补偿和索引对账。Saga 用于确有跨域写效果的流程 | 05。搜索对账和周期调度已实测。知识发行联动、乱序、死信和跨投影重放继续验收 |
| AI 工程 | 选择 Spring AI 2.0.3，通过 BOM 适配当前 Boot 4.0，模型依赖按模块引入。保留 V1 的 DeepSeek、Ollama、精确引用及 MCP 路径 | 06。两种本机模型、精确目录和 Token 已实测。其余取证、计算、流式和成本评估逐项验收。 [首批证据](ASSISTANT_VERIFICATION.md) |
| 可观测 | Micrometer、OpenTelemetry、Prometheus、Grafana、Loki、Tempo，优先使用现有共享采集。服务日志和追踪按字段白名单 | 02 基础，07 端到端。追踪 Gateway 到实际业务服务，并能定位投影与模型 |
| 合约与治理 | OpenAPI 3.1 与 springdoc 3.2.1、架构边界检查、真实 MySQL Testcontainers、WireMock、Playwright，CI 单独按 V2 路径跑 | 02 起。切片交付报告标明环境、版本、性能及安全回归结果 |
| 本地和集群 | Docker Compose 复用按需启用的 dev-infra 依赖。V2 首批服务镜像固定 Eclipse Temurin 21.0.13.1+2 JRE Noble 的多架构摘要，使用非 root 用户和制品摘要。Kubernetes 在第 08 阶段根据目标环境及演练选定 | 每阶段核端口、可用性和资源峰值。 [基础容器入口](LOCAL_RUNTIME.md#容器基础入口) |

现有 dev-infra 提供 MySQL 8.4、Redis 7、MinIO、共享观测以及 Nacos 2.4.3。后者与本批选用 Nacos 客户端未完成实证兼容，V2 优先在隔离运行使用 3.x 匹配的发行制品，保留既有 dev-infra。Nacos 控制面只绑定所需内部端口。 [Nacos 配置接入](https://sca.aliyun.com/en/docs/2025.x/user-guide/nacos/advanced-guide/) · [Nacos Docker 安装](https://nacos.io/en/docs/latest/quickstart/quick-start-docker/) · [Gateway 5.0 配置](https://docs.spring.io/spring-cloud-gateway/reference/5.0/configprops.html)

本机物理内存实测 32 GiB。附图为规划估算。先启独立核心路径和共享依赖，再单独开启 ES、Neo4j 或本机模型做专项验证。依次记录空载、导入与交互 P95、JVM、Docker 可用内存以及其他服务同时运行时的观察值。 [Spring AI 2.0 正式版本](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/)

首条目录路由的默认限额是每主体突发 40 请求、每秒补充 20，桶数量上限 20000。实例预算控制本地负载。跨实例一致配额进入后续治理切片，与租户、模型、上传和作业的独立限额一起验收。 [Gateway RequestRateLimiter](https://docs.spring.io/spring-cloud-gateway/reference/5.0/spring-cloud-gateway-server-webflux/gatewayfilter-factories/requestratelimiter-factory.html) · [Gateway CircuitBreaker](https://docs.spring.io/spring-cloud-gateway/reference/5.0/spring-cloud-gateway-server-webflux/gatewayfilter-factories/circuitbreaker-filter-factory.html)
