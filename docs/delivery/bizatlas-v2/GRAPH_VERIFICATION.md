# Neo4j 精确关系投影验收

参考读者从日常 R81 Java API 按 `reference`、`EXPLORE`、发行 81 和根知识版本获取原始出向关系。导出保留关系与两端版本、编码、原因、条件、强度和声明证据等级。分页使用权威游标。Java 驱动先核对规范化快照 SHA-256，再将闭合投影送到回环 Neo4j。单个图快照版本以摘要隔离，节点和关系在一次数据库事务保存。

| 验收项 | 实测 |
| --- | --- |
| 官方制品和驱动 | Neo4j Community 5.26.34 原生制品 SHA-256 一致，使用 Spring Boot BOM 的驱动 6.1.0 和 Java 21 |
| 重放和来源 | Java API 返回 9 个节点和 8 条关系，重复投影的精确回执相同 |
| 多跳路径 | `cap.plm.engineering-change@1` 经 `REQUIRES` 到 `cap.p2m.bom-route@1`，经 `HAS_SCENARIO` 到 `scn.p2m.bom-route@1` |
| 失败路径 | 未登记准确版本返回空路径；人为改动摘要的快照在连接数据库前拒绝 |

受控的 `verified-path` 命令使用原有调用者令牌，将 Neo4j 选中的一条路径交给 V2 知识权威，检查当前账号、节点、关系、方向和修订。隔离 MySQL 中撤回其中一条边后，Neo4j 仍保留旧候选，实时确认路径已不返回内容，独立卡片仍可读。已验证错误方向和旧发行返回 404。图谱前端和 Graph RAG 仍需消费权威入口。

原始证据为 `.runtime/bizatlas-v2/graph-export-r81.log`、`neo4j-native-download.log`、`neo4j-graph-r81.log`、`verified-graph-r81.log`。 [Neo4j Java Driver 兼容性](https://neo4j.com/docs/java-manual/current/install/) · [权威路径 API](CONTRACTS.md#权威精确成员检查)
