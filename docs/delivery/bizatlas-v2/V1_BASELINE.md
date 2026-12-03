# V1.x 迁移基线

基线取 R81 主线 `8d60cca`，发布回执为 `7ff4a49ce487607a`。日常 Web 使用 15173，Java 与日常 MySQL 已回读相同发行。V2 在另一套 JDBC 库和端口验证。R81 集成回执是迁移表和接口清单的现有执行证据。 [R81 集成回执](../bizatlas-v1/parallel-knowledge-acceptance-r81.json) · [R81 主线 CI](https://github.com/lirji/BizAtlas/actions/runs/46841400486)

| 基线面 | 已核对事实 | 迁移时对账 |
| --- | --- | --- |
| Java 工程 | 单一 Maven 制品，66 个 Java 源文件。知识 19、发行与生产 16、AI 12、身份与规划各 4，其余为目录、配置、公共能力和契约。JDK 21、Boot 4.1.3、MyBatis-Plus 3.5.18、Flyway 和 MySQL 8.4 | 保留实际包边界与 Mapper 契约。受控迁移逐用例验证，记录依赖树差异 |
| React 与 HTTP | React 19.3.1、Ant Design 6.7.2、TypeScript 6.0.3，复用现有设计系统。Java 的 OpenAPI 与 Playwright 验收覆盖浏览、知识编辑、规划和助手 | 并行保有 V1 URL。使用完成任务及历史回读做契约对比 |
| 知识、关系和词表 | R81 的 175 个目录模块、历史 R1–R80 的发行输入已复核。现有库用 `release_manifest`、`release_card`、`release_relation` 跟踪精确成员；词表独立修订。当前授权受 `policy_clock` 保护 | 按发行标识、成员精确版本、关系双端、词表、来源许可和撤回对账。目录副本的摘要范围仅包含导出输入 |
| 账户、工作区与业务工作 | `account`、`workspace_grant` 含旧登录和成员权。日常 R81 同步前后核对 14 张工作与身份表。同步前的恢复演练读回 20 项项目与 564 项工作台任务 | 稳定账号、角色及权限映射。项目、草稿、历史修订、工作台以及会话保留原标识和最后状态。按外键及行摘要验证 |
| 文件与知识包 | 公开知识和草稿分别通过原路由读图。知识包受发行和用途中许可限制，含精确引用、来源及可选附属材料 | 核对媒体内容字节、键、许可和入口，检查知识包 JSON、Markdown 与图像回查 |
| AI 与 MCP | 既有配置支持实际模型流、会话历史和 15 项确定性计算定义。R81 HTTP 验收覆盖 23 项操作。V1 STDIO 注册 8 项工具，R81 验收发出 9 次 MCP 请求。固定八题 4/8，新增场景完整回答 2/4 | 保留流、历史、公式和中止契约，以及所获授权的模型接口。用相同固定题和独立新题记录检索、答案、引用与费用 |
| 本机运行与恢复 | V1 使用现有 Compose、日常 Java 与前端脚本。R81 前备份已在隔离库成功恢复并核对行汇总。V2 的共享依赖通过独立连接和命名空间隔离 | 构建只读并行实例，最后按批准的截点做全量、增量、行摘要及回退演练 |

## 本轮性能基线

已对日常入口发起已授权的顺序读取。当前运行环境的 Docker VM 有较高 CPU 占用，V1 读请求在 8 秒测量窗内出现超时，V2 在同一窗口内观测到 Flyway 启动耗时显著上升。该轮无法生成可比延迟分位数。阶段 07 在独立环境固定请求集、数据规模、容器配额与并发，重新采集 p50、p95、p99 和资源占用。

现有日志在 `.runtime/r81-parallel-knowledge/`，包括 `daily-promote.log`、`daily-restore.log`、`http-final.log` 和 `browser-all.log`。R81 的完整备份和影子恢复随后也已执行。 [数据库模型](../../technical-design/sql/V001__read_core.sql) · [Java 工程规范与重构](../../technical-design/08-Java工程规范与重构.md) · [R81 影子恢复](SHADOW_VERIFICATION.md)
