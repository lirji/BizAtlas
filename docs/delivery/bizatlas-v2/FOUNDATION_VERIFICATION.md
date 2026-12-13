# 首条微服务链路验证

R83 新增在线读退避与恢复探针，保留原连接池上限。历史 JDBC 忙错误实验仍单列。 [第三批验证](PERFORMANCE_PLAN.md#第三批--redis-故障恢复与搜索实测)

基线为 R81，使用 Java 21 构建两个独立制品。有效依赖树回读 Boot 4.0.10、Gateway 和 LoadBalancer 5.0.5、Nacos 客户端 3.1.1、MyBatis-Plus 3.5.18。

目录快照从实际 R81 源目录导出 175 个模块。通过 Flyway 和 Mapper XML 装载到 dev-infra MySQL 8.4 的独立 `bizatlas_v2_catalog` 库。测试请求以发行号和模块键查 `module.manufacturing.plm-change`，核对 JSON 源文件的 SHA-256。第二次启动读回原记录。

| 运行验证 | 实测 |
| --- | --- |
| 默认 `local-static` 寻址 | 网关与目录服务分别验签名、受众和权限。伪造身份头及坏签名返回 401，缺 `catalog.read` 返回 403，未知发行或模块返回 404。下游停止时网关返回错误且未披露目录 |
| 实际 Nacos 3.1.1 | 使用官方发行归档和一致的发布校验值启动本机独立实例。在独立命名空间发布两份配置，Gateway 与目录分别读回配置并注册，网关通过 LoadBalancer 找到目录服务。目录服务停止时收到注册移除，再启动复用同一目录 |
| 源配置实际消费 | 启用 `nacos` 时启动环境不传快照路径。目录服务从 Nacos 配置获得路径，日志回读 R81 及 175 个模块。网关从同组另一个配置取得连接超时 |
| 令牌与权限 | 初批回归使用临时 RSA 发行者。随后浏览器通过 Keycloak 26.8.2 的 Authorization Code + PKCE S256 登录，Gateway 与目录使用发现和 JWKS 校验实际签发令牌。错误受众返回 401。 [持久化身份验证](SHADOW_VERIFICATION.md#持久化身份绑定) |
| 跨服务追踪 | OpenTelemetry 在实际 Nacos 寻址时向临时回环接收端输出 OTLP。对同一个请求检查 traceId 和父子 spanId，证明网关到目录服务的关联。指标及追踪导出各自默认关闭，验收显式开启追踪 |
| 网关限流和下游隔离 | Resilience4j 管理路由时间窗口与熔断。Bucket4j 每实例以已验签主体限流。真实 Nacos 链路并发断言 200 和 429，伪造请求头不能另建预算。第二主体保持 200，第一主体补充令牌后恢复。目录停止后以 `CATALOG_UNAVAILABLE` 返回 503，外部请求不能直接调用降级处理。证据为 `gateway-governance.log` |

本机尚有两项工程观察。Flyway 在 MySQL 8.4 输出官方验证版本提示，当前迁移和幂等重读已实测通过。Mac Netty 使用系统 DNS 回退，本条回环路由仍可完成。复验中的本地 MySQL 启动耗时超过了最初的测试等待窗口，重新运行时已观察到追踪和权限断言通过。原始日志存于 `.runtime/bizatlas-v2/`，包括 `smoke-dev-infra-final.log`、`smoke-nacos.log`、`tracing-nacos.log` 和 `cache-nacos-smoke.log`。 [首条契约](CONTRACTS.md) · [迁移进度](PROGRESS_STATE.md) · [Spring Boot 可观测性](https://docs.spring.io/spring-boot/4.0/reference/actuator/observability.html)

本轮在隔离 Nacos 3.1.1 命名空间发布 R80 目录配置，更新至 R81，再回滚至 R80。三个实例分别用独立 MySQL 库启动并注册。授权请求核对各自快照 SHA 和另一发行的 404。已运行实例继续读取启动时的发行。此路径覆盖配置变更和启动加载式回滚。回执为 `.runtime/bizatlas-v2/l5-close-nacos-rollback/receipt.json`。 [Nacos 3.1 鉴权配置](https://nacos.io/en/docs/v3.1/guide/user/auth/)

## 固定发行目录缓存

缓存服务于已授权的参考目录投影。键包含部署空间、精确发行编号及稳定模块键。Caffeine 每实例上限 2048 条，默认 45 秒。Redis 保留 10 分钟并附加 0 至 60 秒随机抖动；独立部署空间必须在启用时指定。已装载固定发行的缺失模块只在本机短暂缓存，默认两秒，共享本机容量。未装载发行继续回查。同一实例合并同键冷读，Redis 断连时有界回源。使用 `bizatlas.catalog.reads` 分别计量 L1、L2 和 MySQL，并记录 L2 异常。

真实 Redis 7 和 MySQL 8.4 复验先读 MySQL，再从同实例读 L1，重启后从 Redis 读到 R81 及同一来源摘要。另一个进程连接未监听端口时回退 MySQL，正常返回相同授权目录。暖缓存下无有效令牌仍返回 401。复验与 Nacos 和 OTLP 集成同跑。共享容器重载时 Redis 原始 `PING` 约 673 毫秒，首轮短命令预算触发了回源，第二轮用 2 秒连接和 2.5 秒命令窗口完成路径验证。默认配置保留 200 与 250 毫秒。该环境的延迟有波动，缓存收益尚需固定环境基准。证据为 `.runtime/bizatlas-v2/cache-final-build.log` 与 `.runtime/bizatlas-v2/cache-nacos-repeat.log`。

本轮在真实 MySQL 和 Redis 上分别执行 16 个并发的模块冷读和缺失模块读取，每组各一次 MySQL 回源。重复读取未装载发行两次，均回源。缓存暖态验签、换实例读取 Redis、Redis 失联、网关 429 和 503 及同 Trace ID 父子跨度均复验通过。缓存可用范围仍是固定发行目录，知识详情随撤回的跨实例失效及故障负载待验。运行记录 `.runtime/bizatlas-v2/l5-close-cache.log`，使用 `v2/scripts/smoke-foundation.py --verify-cache` 复跑。

### 双实例 Redis 超时与恢复尾延迟

两个实际 Catalog 实例使用同一隔离 MySQL、真实 Redis 和专用缓存命名空间。对第二个实例的回环代理注入 250 ms Redis 命令超时。20 并发、三阶段共发 270 次请求。240 次获准请求均返回同一 R81 模块和来源摘要，30 次无目录 scope 的请求全部拒绝。健康时 P95 分别为 75、77 ms。故障时正常实例为 21 ms，受影响实例回源为 525 ms。复通后两实例为 35、35 ms。缓存范围为固定目录，动态知识授权与撤回由独立 Authority 策略复验。以上为短时并发的故障恢复数据。 [同撤回权限回执](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发)

逐档 P50/P99 与结果在 `.runtime/bizatlas-v2/independent-acceptance/cache-peak-retry/receipt.json`，同目录保留两实例运行日志。

持续复验沿用 R81 和 20 并发。两个实际目录 JVM 指向隔离 MySQL Schema 与专用 Redis 7.4.12，Redis 上限 192 MiB，`maxmemory` 96 MiB。稳定、仅实例 B 的 Redis 超时、恢复各持续 60 秒。12,870 项请求通过精确发行、模块键、摘要或预期 403 核对，其中 1,430 项为无读权限。实例 A 的成功请求 P95 依次为 56.17、28.73、30.69 ms，实例 B 为 59.19、532.51、34.03 ms。实例 B 日志复验 Redis 超时、MySQL 回源和恢复后 L2 命中。该窗口覆盖固定目录、双实例、测试主体及故障恢复，目标拓扑的混合负载和跨投影共同位点仍待验证。回执为 `.runtime/bizatlas-v2/batch-validation/cache-sustained/receipt.json`。

## 跨网关共享目录预算

部署显式配置 `BIZATLAS_V2_RATE_LIMIT_REDIS_ENABLED`、`BIZATLAS_V2_RATE_LIMIT_NAMESPACE` 及 `BIZATLAS_V2_RATE_LIMIT_REDIS_URL` 后，两个实例使用同一个 Redis 桶。键以已验证的签发者与主体生成。连接和命令预算分别为 500 毫秒和 400 毫秒，命令队列上限 64。补满后闲置两分钟的桶可过期。默认配置仍使用实例内 Caffeine。 [Bucket4j 8.15 Redis 参考](https://bucket4j.com/8.15.0/toc.html)

两实例交替读取真实 R81 时依次收到 200、200、429、429。另一个主体保持可读，重启第二实例仍共享原预算，Redis 状态有 TTL。切断一侧的本机 Redis 测试代理后，该侧约 40 毫秒返回 503，另一侧继续正常执行配额。连接恢复后两侧重新共享预算。默认模式另行完成 200、200、429 回归。证据为 `.runtime/bizatlas-v2/gateway-shared-rate-limit-r81.log` 和同名 `-receipt.json`。V2 Maven 验证通过，运行依赖扫描覆盖 383 项，未报告匹配漏洞。

## 全文检索与模型入口配额

全文检索和模型请求各使用独立的主体配额。问答、流式问答、图谱解释和会话追问共用模型配额。同一发行者加已验签主体在多台配置相同命名空间的网关间使用同一 Redis 桶。两个预算先完成 scope 校验再扣减。预算耗尽返回 429，缺少 scope 返回 403。默认全文突发 50、每秒补 30，模型请求突发 6、每十秒补 3。两个默认值作为隔离运行起点，压测时按环境调节。网关在启动时从 `v2/.env.example` 所列变量加载配置。各实例应使用同一预算配置，已存在 Redis 桶沿原设置至过期。

`v2/scripts/smoke-reference-quotas.py` 使用真实双 Gateway 和 Redis，在可控回环上游验证跨实例共享、两个配额互不影响、另一主体可继续操作、低权限请求不消费配额及伪造身份头被移除。完整状态序列为 `403, 204, 204, 429, 204, 204, 204, 204, 429, 204`。本机日志为 `.runtime/bizatlas-v2/stage2-quota-smoke.log`，该用例接入 V2 CI。模型实际执行、模型级、租户级和并发预算沿后续切片验证。

## 同发行多实例分流与故障摘除

采用隔离 Nacos 3.1.1 命名空间、真实 Gateway、临时签发者及三套独立目录库。两个 Catalog 先同时提供同一 R81 快照。8 并发发出 40 次请求，按实际下游回执 20/20 分流，发行和源摘要均一致。分别演练正常关闭和直接结束目录进程。恢复单实例路由观察为 10.85 秒及 1.17 秒。进程退出到摘除之间出现受控 503，收敛后 24 次均从存活实例返回。替换实例更换端口加入同一服务，再次 20/20，网关无需重启。证据在 `.runtime/bizatlas-v2/concentrated-acceptance/{nacos-multi,nacos-crash}/receipt.json`。参考搜索、图谱和助手的动态路由沿同一 LoadBalancer，既有实际换端口记录保留。Nacos 控制面失联及目标持续容量沿技术总账验收。 [已有参考路由](LOCAL_RUNTIME.md#nacos-参考路由)

随后在同一预演类型中停止 Nacos 控制面。停机时两个已注册目录继续以 20/20 返回 40 个准确 R81 回执。控制面恢复后换端口加入新实例，再实测 20/20 分流。证据 `.runtime/bizatlas-v2/concentrated-acceptance/nacos-control/receipt.json`。目标拓扑的持续容量和跨服务治理依赖仍待验收。


### 双 Catalog 实例的回源预算候选

候选曾让目录模块读取和内部候选共用每实例六个 JDBC 许可。公开读最多再有六个候补，每次至多等待 150 ms。内部候选保留立即拒绝。连接池每实例最多八个连接，等待连接预算 500 ms。Redis L2 每实例最多四个在途尝试，失败触发默认 2 秒冷却，溢出或冷却时直达独立的数据库门槛。未获目录作用域的请求不参与回源。公开 OpenAPI 同基线核验通过。

真实 MySQL 8.4.13 在 896 MiB 独立容器中，两个 Catalog JVM 各用 192 MiB 堆及 1 CPU 基数。用受控锁占用目录表，实见 12 个连接与 12 条同时等待的查询。MySQL 单独饱和时，26 个超额请求全部返回 `CATALOG_DATABASE_BUSY`，端到端最慢 18.54 ms，首字节最慢 17.37 ms。两次热缓存读正常，四次缺 scope 请求返回 403。解除锁后 24 个冷读和两次内部候选均恢复。同一 MySQL 最大连接数 80，计入维护操作的已用连接峰值为 23。

数据专线保留 `v2/scripts/verify-catalog-jdbc-budget.py`，可在对应工作树单独运行 `db-only` 与 `redis-offline`。两个场景保持超额响应严格小于 1,000 ms、受阻查询超时严格小于 4,500 ms。报告记录连接、发送、实际首字节及完整回执的时刻，失败仍记录解锁后的冷读和候选恢复。本机短窗无法覆盖其他服务、真实长时混合和总体池容量。原始回执位于 `.runtime/bizatlas-v2/parallel-closure/catalog-db-only/receipt.json`。

当 Redis 拒连叠加相同的 MySQL 饱和时，26 次超额均返回预期错误并恢复全部冷读。此轮 3 次超过 1,000 ms，最慢 1,270.94 ms，首字节 1,270.29 ms。三个样本从连接到请求发送均低于 6 ms，问题集中在服务响应阶段。失败原始回执位于 `.runtime/bizatlas-v2/parallel-closure/catalog-redis-offline-retry/receipt.json`。

首次冷却版本的联合作业恢复了全部冷读，Docker 逐次取样未见同一时刻 12 条 SQL，不能计为饱和验收。健康 Redis 的 20 并发冷读又观察到允许请求被拒，因此补充公开冷读的短等待，并继续使用原 20 并发回归确认正常路径。采样工具改用一个连接持续读取 MySQL 活动查询。

候选在健康 Redis 的 20 并发回归中完成 2,430 个请求，两实例的获准请求 P95 均约 71 ms。加入 Redis 超时后仍出现 `CATALOG_DATABASE_BUSY`，提高连接池空闲连接到六个后同样复现。交付候选已恢复到 `f8a81d1` 的 Catalog 实现及配置。本轮不计 Catalog 限额改造完成，继续保留原缓存回源和恢复证据。失败日志为 `cache-recovery-bounded-wait.log` 与 `cache-recovery-reserved-pool.log`，实验代码保存在 `feat/v2-closure-data`。

交付制品随后按原 20 并发重新验证真实 Redis 7.4.12 与两个 Catalog。健康、B 副本 Redis 超时、恢复各 30 秒，6,480 次均匹配预期。5,760 次获准请求回读精确摘要，720 次无 scope 请求均拒绝。B 副本的 P95 依次为 55.49、532.83、32.96 ms，恢复段重新观察到真实 L2 命中。回执 `.runtime/bizatlas-v2/parallel-closure/cache-recovery-delivery/receipt.json`。
