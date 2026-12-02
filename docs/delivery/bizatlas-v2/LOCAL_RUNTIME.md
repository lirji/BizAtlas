# V2 本机运行与停止

在仓库根构建 Java 21 制品，按 `v2/.env.example` 注入受限配置，启动实际需要的既有 Compose profile 和开发基础设施。启停器只管理当前仓库登记的 V2 Java 进程。

| 启动器模式 | 回环进程 | 相应前置 |
| --- | --- | --- |
| `foundation` | 目录 18812，搜索 18813，网关 18811 | JWT 发行者，独立目录 MySQL，R81 目录及检索快照 |
| `reference` | 另启动权威 18814、图谱 18818、资源 18820 | 只读影子库、已登记图谱及素材摘要、Neo4j、素材存储 |
| `assistant` | 在参考配置上启动助手 18825 | 回环 Ollama、已安装的模型、各接口所需 JWT 作用域。自动取证还需启用全文搜索 |

```sh
mvn -f v2/pom.xml verify
python3 v2/scripts/run-local.py start --profile reference
python3 v2/scripts/run-local.py status
python3 v2/scripts/run-local.py stop
```

默认 `foundation`。各服务按 readiness 依次启动，失败时停止本次登记的进程。停止前后通过 JVM 启动标记确认进程归属。日志及进程账本在 `.runtime/bizatlas-v2/local/`。写型治理演练仍从指定独立库的入口启动。

已实测资产摘要错误时启动回滚，随后在同一端口启动六服务。持 JWT 回读 R81 网关目录、检索、成员、两跳图谱及原字节 PNG。停止六服务后启动三服务配置，再两次停止，V1 日常入口依旧回读 R81。证据为 `.runtime/bizatlas-v2/launcher-r81.log` 和 `launcher-r81-receipt.json`。

六服务的 `local-static` 模式为精确目录、R81 参考搜索、两跳图谱和参考 PNG 提供统一回环入口。网关与各读服务分别校验 JWT 及 scope。图谱与图片继续调用内部知识权威核对实际披露权。停止搜索进程后，入口返回 503 和 `REFERENCE_UNAVAILABLE`，图谱继续可读。切回三服务配置时三个扩展路由关闭。复验保存在 `.runtime/bizatlas-v2/gateway-reference-r81.log` 及 `gateway-reference-r81-receipt.json`。 [参考网关契约](CONTRACTS.md#本机参考网关)

该回放使用同一冻结发行和独立的本机拓扑。多环境容器编排、两端同时接流量、迁移对账及最终切换继续按阶段门禁推进。 [分阶段计划](MIGRATION_PLAN.md)

## 助手启动与故障回放

在七服务模式真实启动并就绪。相同 JWT 由网关和助手校验，未绑定主体由知识权威拒绝。一次 R81 PLM 图谱答复经过实际 Ollama，并额外等待一个有界的演练延迟。请求历时 14.57 秒，只调用一次模型，返回两条带引用的实际关系。

停止本次助手进程后，网关返回 503 和 `ASSISTANT_UNAVAILABLE`，目录和图谱继续读到 R81。再停止七服务运行，V1 日常入口回读 R81。证据为 `.runtime/bizatlas-v2/gateway-assistant-r81.log` 与 `gateway-assistant-r81-receipt.json`。

## Nacos 参考路由

向本机启停器提供 `SPRING_PROFILES_ACTIVE=nacos`，并注入 Nacos 地址、业务账号及独立命名空间。网关在该模式通过固定服务名发现目录、搜索、图谱、资源和助手。权威服务继续在后端回环地址上检查精确引用。参考和助手仍按同名启动模式启用。CLI 与 MCP 标准流本身无需注册。

实际七服务启动完成，Gateway、目录、搜索、图谱、资源和助手在真实 Nacos 注册。经网关回读 R81 搜索、原 PNG 和带两跳引用的真实模型结果。将搜索停掉后返回 503，在 18913 以原服务名重新注册后，网关自动恢复。首次本机停机等待 12 秒超时，Nacos 下线先等待约 10 秒。启停器扩大优雅停止预算至 30 秒，复验清空了本次进程账本，V1 日常入口仍回读 R81。证据为 `.runtime/bizatlas-v2/gateway-nacos-reference-r81.log` 和同名 `-receipt.json`。 [Nacos 服务发现](https://sca.aliyun.com/en/docs/2025.x/user-guide/nacos/quick-start/)
