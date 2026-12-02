# V2 本机运行与停止

在仓库根构建 Java 21 制品，按 `v2/.env.example` 注入受限配置，启动实际需要的既有 Compose profile 和开发基础设施。启停器只管理当前仓库登记的 V2 Java 进程。

| 启动器模式 | 回环进程 | 相应前置 |
| --- | --- | --- |
| `foundation` | 目录 18812，搜索 18813，网关 18811 | JWT 发行者，独立目录 MySQL，R81 目录及检索快照 |
| `reference` | 另启动权威 18814、图谱 18818、资源 18820 | 只读影子库、已登记图谱及素材摘要、Neo4j、素材存储 |

```sh
mvn -f v2/pom.xml verify
python3 v2/scripts/run-local.py start --profile reference
python3 v2/scripts/run-local.py status
python3 v2/scripts/run-local.py stop
```

默认 `foundation`。各服务按 readiness 依次启动，失败时停止本次登记的进程。停止前后通过 JVM 启动标记确认进程归属。日志及进程账本在 `.runtime/bizatlas-v2/local/`。写型治理演练仍从指定独立库的入口启动。

已实测资产摘要错误时启动回滚，随后在同一端口启动六服务。持 JWT 回读 R81 网关目录、检索、成员、两跳图谱及原字节 PNG。停止六服务后启动三服务配置，再两次停止，V1 日常入口依旧回读 R81。证据为 `.runtime/bizatlas-v2/launcher-r81.log` 和 `launcher-r81-receipt.json`。

该回放使用同一冻结发行和独立的本机拓扑。多环境容器编排、两端同时接流量、迁移对账及最终切换继续按阶段门禁推进。 [分阶段计划](MIGRATION_PLAN.md)
