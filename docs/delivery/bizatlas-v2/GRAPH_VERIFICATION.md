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

## 治理事件与重建

实际 MySQL 撤回事务生成 `cap.p2m.bom-route@1` 的失效事件，经 RocketMQ 投递。在独立图谱治理命名空间中，Neo4j 断连时消费命令失败。连接恢复后消费四条消息，共保存三条唯一回执。其中一条是相同事件的重复投递，一条是乱序到达的较旧撤回。精确版本保留最高披露修订 82，下一次消费没有重复位点。

经过该版本的两跳路径消失。无关业务路径与既有命名空间仍可查。重载同一快照保留 9 个历史节点和 8 条历史关系，已撤回路径仍被过滤。在线读取仍须通过权威检查。原始证据见 `.runtime/bizatlas-v2/governance-graph-r81.log` 与 `governance-graph-r81-receipt.json`。 [事务与投递](RECONCILIATION_VERIFICATION.md#治理撤回事件投递)

## 在线读取

独立 HTTP 进程只加载操作者登记摘要的 R81 图谱来源。实际 Neo4j 召回两跳，知识权威先核对 JWT 主体当前可读的根节点，再以一次策略快照检查全部关系和端点。响应中的标题、条件和关系原因由已登记来源回取。验证缺令牌 401、缺 scope 或绑定 403、旧发行 404。关系撤回后原候选仍在 Neo4j，在线路径返回空，无关路径继续可读。 [接口](CONTRACTS.md#在线图谱) · [AI 复查](ASSISTANT_VERIFICATION.md#图谱取证与生成后复查)

## 图谱精确对账

`status <snapshot>` 用已登记的来源文件和回环 Neo4j 读取实际投影。回执逐项比较发行登记、节点、关系端点、原因、条件和证据等级，并报告本快照已观察到的撤回节点数及最高修订。最高修订只覆盖该快照的投影记录。

R81 的 9 个节点和 8 条关系全部匹配。对同源隔离演练副本修改一个关系原因，节点和关系总数保持原值，回执标出 `edgesMatch=false`。用原演练快照重建后回执重新匹配，已登记撤回仍可观察，真实 R81 的回执一致。证据为 `.runtime/bizatlas-v2/graph-reconciliation-drift-r81.log` 与 `graph-reconciliation-r81-receipt.json`。

## 发行拓扑

`rebuild-release {sequence}` 通过 `BIZATLAS_V2_GRAPH_REBUILD_BEARER` 读取同一权威策略修订下的精确关系及端点。Neo4j 验证节点及关系总数后事务推进该发行的图谱代。重放相同拓扑回读原摘要，已安装的较新修订仍有效。仅在 Gateway 转发的当前调用者经权威确认后返回名称、条件和理由。已有 R81 已登记根和固定快照依旧可读。 [契约](CONTRACTS.md#在线图谱)

从 R81 影子库及在线发行 `1000000000` 实际安装 2,196 节点、2,661 条关系。数量与 MySQL 精确发行对齐。网关在历史及在线发行分别返回 PLM 工程变更到工艺路线的正确两跳，并验证另一业务根可以独立查路径。撤回一条关系后网关在重建前停止披露；重建将关系数降为 2,660。证据为 `.runtime/bizatlas-v2/governed-graph-r81.log` 及同名 `-receipt.json`。

`consume-publication` 用独立 RocketMQ 消费组读取 `KnowledgeVersionPublished.v1`。投影器需要 `knowledge.membership.read`、`knowledge.graph.rebuild` 与 `knowledge.projection.read`。确认发布成员或明确的撤回回执后，以当前可读发行重建拓扑，Neo4j 提交后确认消息。来自跨服务送审和独立批准的同一真实事件完成建图。缺 scope 保留消费位点，补齐后成功确认，下一次消费无重复。对已撤回版本重投旧发布，提交较新的策略修订 84，图谱仍是 2,660 条，没有恢复已撤回关系。在线网关通过实际 Qwen3 解释两个精确关系。证据为 `.runtime/bizatlas-v2/graph-publication-r81.log` 及同名 `-receipt.json`。 [发布索引](SEARCH_VERIFICATION.md#发布事件增量索引)

## 图谱发布消费回执

真实 RocketMQ 重投一次已发布的在线知识事件。权限不足时 Neo4j 未写入回执，正常权限恢复后同一事件消费成功。Neo4j 5.26.34 在安装拓扑的事务内登记首次回执，包括发行、策略修订、拓扑摘要以及实际节点和关系数。此次核对 2,196 个节点和 2,661 条关系，关系数与 MySQL 清单一致。

再次投递同一正文回读相同结果，原回执仅一条。投递同 ID、不同策略修订的消息时消费失败，已存回执不变。正常回放仍可按最新权威策略收敛图谱。证据位于 `.runtime/bizatlas-v2/l5-graph-direct.log` 和 `l5-graph-inbox/receipt.json`。连续队列水位与治理死信仍待验。 [消息契约](CONTRACTS.md#rocketmq-事件契约)
