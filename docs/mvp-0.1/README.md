# BizAtlas MVP 0.1

本页验收记录以探索发行 1 为基线。运行版本的最新数据见 [知识台账](../../KNOWLEDGE_PROGRESS.md)。

本地开发使用 JDK 21、Maven、Node 22.12+ 和 Docker Compose。在仓库根目录运行。

```bash
scripts/mvp-local up
scripts/mvp-local credentials
```

访问 [BizAtlas](http://127.0.0.1:15173)。`owner` 可打开知识生产工作台原型，`reader` 可浏览探索知识。本地口令保存在权限为 600 的 `.runtime/local.env`。Java 监听 18701，MySQL 只绑定回环地址的 33307，与现有中间件数据隔离。若 Docker 网段冲突，可用 `BIZATLAS_DOCKER_SUBNET` 指定空闲网段。关闭运行使用 `scripts/mvp-local down`，保留数据。重建前后端并复用本地数据使用 `scripts/mvp-local restart`。

当前 API 规范可在 [OpenAPI JSON](http://127.0.0.1:18701/api/v1/openapi.json) 读取。完整阶段草案仍保存在 [OpenAPI](../technical-design/openapi.draft.json)。

开发试装、验收、自动化测试与日常使用的配置以及发行、备份和恢复命令见 [本机实例和发行](local-runtime.md)。

## 交付与验证

| 切片 | 已落地 | 运行证据 |
| --- | --- | --- |
| S01 | 独立前后端工程、会话和 CSRF、错误契约、追踪 ID、健康探测、V001 与两项增量迁移 | Java 真实启动，Flyway 空库应用及重复启动，MySQL 会话 UTC，真实登录与无会话/无 CSRF 回执 |
| S02 | 四个批次、目录、词表、来源与六个包初始化，经显式开关进入探索频道 | 62 卡、68 关系、15 来源和四批载荷语义往返，六包递归闭合。重复启动复用原回执与发行 |
| S03 | 16 项 API，MySQL ngram 与术语别名，多维筛选，关系、版本、继承、证据、结构化预览 | 实际 HTTP 按 OpenAPI 验证，实库覆盖精确端点与分面，独立 MySQL 双事务及双账号验证撤回、固定发行和部分可读 |
| S04 | 探索首页、地图、百科、领域、搜索、术语、知识详情、页面设计参考及两个可交互原型 | Playwright 通过正式 API 验证八条优先任务和两个原型，含 390 px 窄屏检查 |

```bash
python3 -m venv .runtime/verify
.runtime/verify/bin/pip install jsonschema==4.25.1 openapi-spec-validator==0.7.2
.runtime/verify/bin/python scripts/verify_knowledge.py
.runtime/verify/bin/python scripts/verify_mvp.py
(cd frontend && npx playwright install chromium)
scripts/mvp-local test
```

测试命令为撤回和切换发行建立隔离 MySQL，连接端口默认 33308。也可用 `BIZATLAS_CHROMIUM_PATH` 指定已有 Chromium。需要绕开本机 Maven 镜像时，将 `BIZATLAS_MAVEN_SETTINGS` 指向已有的中央仓库 settings 文件。完整浏览器输出、Java 测试报告与运行日志分别在 `frontend/test-results`、`backend/target/surefire-reports` 与 `.runtime`。

## 页面追踪

| 路径 | 页面编号 | 本版验证 |
| --- | --- | --- |
| `/`、`/map` | U01、U03 | 八专题、地图、分层下钻与待建设节点 |
| `/search`、`/library`、`/domains/:code`、`/terms` | U02、U04、U05、U07、U08 | 多维筛选、领域归属、词义及别名、搜索缺口 |
| `/knowledge/:id`、`/knowledge/:id/:version` | U06、U12 | 场景规则、版本发行、证据、继承差异、页面样例 |
| `/design` | U09–U11 | 通用列表、店铺、商品、订单和审核知识入口 |
| `/plan`、`/workbench` | U16、M01、M06 | 研究选型和样例导入交互原型，组合可下载 |

实际验证覆盖 AC01、AC03、AC05、AC06、AC10、AC12 的首期路径，以及 AC02 地图定位与 AC04 设计阅读的首期部分。正式审核、写入导入、质量计分、历史方案快照和多人试点沿产品路线继续。系统规划、知识生产在当前版采用明确标记的可交互原型。

## 实施决定

- Java 21 与 Spring Boot 4.1.3、MyBatis-Plus 3.5.18、Spring Security 7.1.3、Flyway 12.4、Connector/J 26.10、MySQL 8.4.11 已实跑。前端依赖锁入 `package-lock.json`。后端和前端可独立构建，按本次授权使用同一 Git 仓库。未来 AI 接入可选用 LangChain4j 的 Boot 4 starter，作为独立集成验证。 [LangChain4j 兼容说明](https://docs.langchain4j.dev/tutorials/spring-boot-integration/#supported-versions)
- 搜索、目录、详情共用主库权限快照和最终当前读。读写使用同一个 `policy_clock`。0.1 运行层开放空间级授权。固定发行链接带序号，退回当前发行需由调用者显式选择。 [MySQL 锁定读](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html)
- 本版正文保留现有交换 Schema。订单结构化预览来自随工程打包的精确版本设计样例，单独标记并通过真实 HTTP 契约返回。店铺、商品、通用列表和审核页展示原文及可读继承。实际草稿编辑和结构化正文迁移留在 0.2。
- 探索发行公开可链接来源的题名、定位和链接。证据有效等级保留待核验，申报数据原样存储。只有探索发行已初始化。已确认业务语义缺口持续进入内容建设，自动静态校验保留人工核验入口。
- 当前页面搜索采用绑定账号、权限和发行的游标。业务设计样例的分页来自它自身的知识字段。现有地图占位从专题、领域和文字生成节点键，未来重命名任务应补显式稳定键映射。

## 浏览器截图

实际浏览器连接 Java API 后截取。探索端使用固定顶栏、独立地图导航与知识章节目录。工作台使用密度更高的表格和状态反馈。订单样例的预览控件显示适用条件及异常状态，操作仅提供设计反馈。

[探索首页](screenshots/01-home.png) · [业务地图](screenshots/02-map.png) · [能力详情](screenshots/03-capability.png) · [页面设计](screenshots/04-order-design.png) · [系统规划原型](screenshots/05-planning.png) · [工作台原型](screenshots/06-workbench.png) · [390 px 窄屏](screenshots/07-mobile.png)
