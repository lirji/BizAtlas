# BizAtlas · 业务知识与 AI 智能设计平台

**Business Knowledge · Product Design · AI-Powered System Planning**

从业务认知到产品设计，从知识沉淀到系统建设。

[![BizAtlas CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml/badge.svg?branch=main)](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml)
[![BizAtlas V2 CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-v2-ci.yml/badge.svg?branch=main)](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-v2-ci.yml)
![BizAtlas V2](https://img.shields.io/badge/BizAtlas-V2.0-24548C)
![Java 21](https://img.shields.io/badge/Java-21-ED8B00)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4-6DB33F)
![Spring AI 2](https://img.shields.io/badge/Spring%20AI-2-6DB33F)
![React 19](https://img.shields.io/badge/React-19-149ECA)

BizAtlas 面向产品经理、运营、研发工程师和系统架构师，将跨行业的业务知识、产品设计参考与系统规划连接到同一套精确知识版本。你可以从业务地图定位系统和能力，阅读规则与异常流程，查看页面和字段原型，再把可引用的依据带入项目方案或 AI 问答。

[功能展示](#功能展示) · [核心功能](#核心功能) · [系统架构](#系统架构) · [AI 架构](#ai-架构) · [快速开始](#快速开始) · [项目文档](#项目文档)

[![BizAtlas V2 首页及 R81 业务专题](docs/assets/screenshots/01-homepage.png)](docs/assets/screenshots/01-homepage.png)

## 项目亮点

- **同一套知识服务多种任务。** 能力、场景、功能、规则、指标和设计条目可跨系统引用。业务学习和查看设计参考可直接使用，立项后可复用相同的精确版本。
- **把抽象规则落到工作界面。** 从售后规则查看退款核对的状态、操作条件、字段和权限，为产品拆解与研发验收提供原始依据。
- **知识可追溯。** 发行、来源、历史、用途及授权贯穿网页、研究包和助手。撤回或失权会触发当前许可复核及相关投影同步。
- **AI 进入同一条证据链。** 问答可联合精确引用、关系、公式与规划记录，按批准使用模型。开发者可通过只读 MCP 取得相同的业务依据。

### 知识规模

| 当前 R83 探索发行 | 数量 | 当前 R83 探索发行 | 数量 |
| --- | ---: | --- | ---: |
| 精确知识卡片 | **2,407** | 知识关系 | **2,790** |
| 公开来源登记 | **507** | 有知识引用的业务模块 | **178** |

2026-12-11 已正式发行 R83，页面截图保留 R81 示例。探索覆盖与领域独立核验分别登记。[发行回执](docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md) · [知识建设台账](KNOWLEDGE_PROGRESS.md)

2026-12-15 已恢复本机 XXL-JOB。动态对账候选已完成隔离验证，正式周期任务仍核对历史目录。首日内存观察中。[专项验收](docs/delivery/bizatlas-v2/SCHEDULER_P0.md) · [监控与排障](docs/delivery/bizatlas-v2/SCHEDULER_RUNBOOK.md) · [部署手册](v2/runtime/FORMAL.md)

## 功能展示

从业务全景定位系统，进入 R81 精确知识，从规则继续查阅产品设计。助手示例使用独立运行的 V2、构拟提问和 R81 本地取证。

| 业务全景地图 | 精确知识详情 |
| --- | --- |
| [![业务地图中的专题和模块](docs/assets/screenshots/02-business-map.png)](docs/assets/screenshots/02-business-map.png) | [![分渠道退款核对台的知识详情](docs/assets/screenshots/03-knowledge-detail.png)](docs/assets/screenshots/03-knowledge-detail.png) |
| **产品设计中心** | **AI 业务助手** |
| [![产品设计中心的场景与页面目录](docs/assets/screenshots/05-product-design.png)](docs/assets/screenshots/05-product-design.png) | [![助手返回订单券分摊的精确证据](docs/assets/screenshots/08-ai-assistant.png)](docs/assets/screenshots/08-ai-assistant.png) |

流程与状态、行业解决方案、系统规划、AI 管理中心及知识管理页面收录在[完整功能图册](docs/showcase.md)。

## 核心功能

| 使用场景 | 能做什么 |
| --- | --- |
| 查业务、学业务 | 按专题、系统、能力树及术语定位知识，阅读同一发行的流程、异常、状态和关系 |
| 做产品设计 | 参考菜单、页面、查询字段、操作条件、权限及交互原型 |
| 研究行业方案 | 按端到端场景组合跨系统知识，预览或下载当前授权的研究包 |
| 规划系统建设 | 登记个人或团队项目的建设目标，获取系统选型及依赖建议，维护方案修订和知识依据 |
| 使用业务助手 | 多轮会话、SSE、精确引用、图谱路径和确定性复算，按角色和授权申请模型 |
| 管理知识资产 | 编辑工作草稿、维护资料、批量导入、安排建设任务、审核、发行与撤回 |

### 业务知识版图

| 领域 | 代表性内容 |
| --- | --- |
| 互联网与电商 | 商家、商品、库存、交易、支付、售后、平台结算 |
| 营销与商业化 | 优惠券、活动、会员、搜索推荐广告 |
| 企业经营与协同 | CRM、ERP、SCM、采购、财务、OA、HRM、ITSM |
| 工业制造 | MRP、MES、QMS、APS、PLM、EAM |
| 行业解决方案 | 连锁零售、汽车、餐饮、教育培训、旅游住宿 |
| 新兴业务 | SaaS、开放平台、AI 应用发布与运营 |

各方向的知识深度、来源证据及待补项以[知识建设台账](KNOWLEDGE_PROGRESS.md)为准。

## 系统架构

Web 通过 Gateway 访问各业务服务。知识 Authority 持有发行、版本与披露决策。Search、Graph、Catalog 和 Resource 从相应投影服务读取数据，按用途回读当前权威。

```mermaid
flowchart TB
    Web["Web · React / TypeScript"] --> Gateway["API Gateway"]
    Identity["Keycloak · OIDC"] -.-> Gateway
    Discovery["Nacos · 服务发现与配置"] -.-> Gateway

    subgraph Core["业务服务"]
        Authority["Authority · 版本 / 审核 / 发行"]
        Planning["Planning · 选型 / 项目修订"]
        Production["Production · 草稿 / 生产"]
        Assistant["Assistant · 证据 / 工具 / 模型"]
    end
    subgraph Read["读侧服务"]
        Catalog["Catalog · 目录"]
        Search["Search · 全文 / 语义候选"]
        Graph["Graph · 关系"]
        Resource["Resource · 媒体"]
    end
    Gateway --> Core
    Gateway --> Read
    Production -->|"冻结送审"| Authority
    Planning -->|"精确依据"| Authority
    Assistant --> Search
    Assistant --> Graph
    Assistant -->|"披露复核"| Authority

    Authority --> MySQL[("MySQL · 权威记录与事务 Outbox")]
    MySQL -->|"出箱投递"| RocketMQ["RocketMQ"]
    RocketMQ -->|"发行 / 撤回事件"| Read
    Catalog --> Redis[("MySQL / Redis / Caffeine")]
    Search --> ES[("Elasticsearch")]
    Graph --> Neo4j[("Neo4j")]
    Resource --> MinIO[("MinIO / S3")]
    Reconcile["Reconciliation · XXL-JOB"] -.->|"核对事件与投影水位"| Read
```

图示聚焦主要读写路径和对账。服务内的数据所有权、授权与失败恢复详见[架构设计](docs/delivery/bizatlas-v2/ARCHITECTURE.md)和[服务目录](docs/delivery/bizatlas-v2/SERVICE_CATALOG.md)。

## AI 架构

```mermaid
flowchart TB
    Question["业务提问 · 问答 / 设计 / 规划"] --> Retrieve["检索当前发行 · BM25"]
    Retrieve -.->|"按开关和用途许可"| Vector["OpenAI Embedding · Elasticsearch 向量"]
    Retrieve --> Candidates["候选排序 · 语义启用时使用 RRF"]
    Vector --> Candidates
    Candidates --> Evidence["Authority · 精确版本与许可复核"]
    Evidence -->|"按任务取用"| Tools["只读工具 · 图谱 / 规划 / 确定性公式"]
    Evidence --> Decision{"证据与模型调用条件"}
    Tools --> Decision
    Decision -->|"证据不足"| Missing["说明缺证和补充条件"]
    Decision -->|"证据可读，模型不可调用"| Local["展示本地证据与可用工具结果"]
    Decision -->|"供应商、载荷及额度获准"| Model["Spring AI · OpenAI / DeepSeek"]
    Model -->|"结构化结果"| Verify["回填原文 · 核对引用与当前许可"]
    Model -->|"生成失败"| Local
    Verify --> Output["SSE / 会话历史 / 精确引用"]
    Local --> Output
    Missing --> Output
```

- **主线工程能力。** 按任务路由或显式选模，使用额度预占、并发限制和受控回退。知识、图谱、公式和规划等 14 个 STDIO MCP 工具沿当前主体授权工作。
- **受控验证。** OpenAI 普通与流式协议、预算硬停、向量索引隔离、撤回校验、SSE 与浏览器回放已有测试证据。
- **真实业务验收。** 当前日常链路以本地证据为主。R81 候选 Recall@4／20 为 55.88%／72.06%，距阶段目标仍有差距，排序候选默认关闭。OpenAI 实账户和真实向量已完成隔离小样验证。全库向量收益及独立业务答案评分待验。 [AI 专项与逐题证据](docs/delivery/bizatlas-v2/AI_SPECIALTY.md) · [模型授权](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md)

## 技术栈

| 技术域 | 在 BizAtlas 中的职责 |
| --- | --- |
| Java 21、Maven、Spring Boot 4.0.10 | 构建 V2 独立服务与治理 CLI，管理依赖与可发布制品 |
| Spring Cloud 2025.1.5、Spring Cloud Alibaba 2025.1.0.0 | Gateway 路由，Nacos 发现与配置，LoadBalancer 服务寻址 |
| Keycloak、Spring Security、Resilience4j、Bucket4j | OIDC 登录、服务端 JWT 验签、访问作用域、配额与下游保护 |
| MySQL、MyBatis-Plus、Mapper XML、Flyway | 发行与治理事务、项目和会话持久化及版本化迁移 |
| Redis、Caffeine | 共享缓存、配额及有界本地目录和分面选集 |
| Elasticsearch、Lucene、BM25、向量与 RRF | 发布态全文索引、开发目录检索和受控语义召回 |
| Neo4j | 同发行知识关系查询与路径投影 |
| RocketMQ、Outbox、Inbox、XXL-JOB | 治理事件投递、幂等消费、失败恢复和对账调度 |
| MinIO、S3 SDK | 资源存储、原字节摘要与授权下载 |
| Spring AI 2.0.3、OpenAI、DeepSeek、MCP | 模型适配、结构化答复、只读工具编排与外部客户端消费 |
| React 19、TypeScript 6、Ant Design、TanStack Query、Vite | 业务地图、知识阅读和工作台交互 |
| Micrometer、OpenTelemetry、Prometheus、Grafana、Loki、Tempo | 指标、日志、链路追踪与隔离运行诊断 |
| JUnit、ArchUnit、Testcontainers、Playwright、Docker Compose、GitHub Actions | 源码规则、服务集成、浏览器回归、部署验证与 CI |

精确版本、部署形态与验收级别见 [V2 Maven 根](v2/pom.xml)、[前端锁文件](frontend/package-lock.json)与[技术栈总账](docs/delivery/bizatlas-v2/TECH_STACK.md)。

## 工程设计

- **领域边界。** 知识、生产、规划、助手分别维护各自的业务写入，跨服务使用显式 API、精确引用和事件契约。
- **一致性与恢复。** 发行和撤回与 Outbox 同事务提交，消费者按事件和对象修订去重，按实际投影水位对账。
- **授权与版本。** 同一发行的精确知识和资料用途由权威端复核，模型和历史回放沿当前角色与来源状态判断。
- **可验证取舍。** 缓存、检索与模型质量有各自的压力、降级和回执口径，技术已接入、已承担业务和完成验收分别登记。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [`frontend/`](frontend/) | React 应用、设计系统及浏览器测试 |
| [`v2/`](v2/) | V2 Maven 多模块，Gateway、九个业务与投影模块及运行工具 |
| [`v2/runtime/`](v2/runtime/) | 本机运行、容器拓扑及部署与恢复入口 |
| [`v2/contracts/`](v2/contracts/) | OpenAPI 等跨服务契约基线 |
| [`backend/`](backend/) | V1 后端与历史基线 |
| [`knowledge-data/`](knowledge-data/) | 目录、精确发行、知识批次和研究包 |
| [`docs/`](docs/) · [`examples/`](examples/) | 产品与架构说明、内容标准、实测证据及用例 |

## 快速开始

命令在仓库根目录运行。使用 **JDK 21、Maven、Node.js 24、npm、Python 3.12+ 和 Docker Compose**。Node.js 24 与 CI 一致，前端包声明的最小版本为 22.12。具体运行拓扑及平台限制见 [V2 开发指南](v2/README.md)。

### 1. 构建并导出参考目录

```sh
git clone https://github.com/lirji/BizAtlas.git
cd BizAtlas

mvn -f v2/pom.xml -DskipTests package
npm --prefix frontend ci
npm --prefix frontend run build
mkdir -p .runtime/bizatlas-v2
python3 v2/scripts/export-reference-directory.py 81 .runtime/bizatlas-v2/catalog-r81.json
```

上面的前端命令生成默认构建。需要 V2 同源浏览器预览时，按开发指南设置对应 `VITE_BIZATLAS_V2_*` 开关与回环 Gateway 地址后重新构建。

### 2. 联调最小 V2 服务

按 [配置样例](v2/.env.example) 准备受限本机环境，在当前 shell 注入隔离 MySQL 的 `BIZATLAS_V2_JDBC_URL`、`BIZATLAS_V2_DB_USER`、`BIZATLAS_V2_DB_PASSWORD`，以及 OIDC 的 `BIZATLAS_V2_ISSUER`。使用本机已配的隔离数据库，或按 [V2 开发指南](v2/README.md) 启动 `isolated-db`。服务进程读取当前 shell 环境。

```sh
export BIZATLAS_V2_CATALOG_SEED="$PWD/.runtime/bizatlas-v2/catalog-r81.json"
export BIZATLAS_V2_SEARCH_SEED="$BIZATLAS_V2_CATALOG_SEED"
python3 v2/scripts/run-local.py start --profile foundation
python3 v2/scripts/run-local.py status
```

`foundation` 启动 Gateway、Catalog 与 Search。联调结束后运行 `python3 v2/scripts/run-local.py stop`。按指南准备额外依赖后可用 `reference`、`assistant` 或 `full-read`。完整 V2 Web 需要单独的资产、身份、数据和容器配置，当前安装分步进行。本机已配置正式入口使用 `http://127.0.0.1:15173`。 [正式运行手册](v2/runtime/FORMAL.md)

真实凭据从受限环境注入。外部模型按模型、用途、数据处理条件及费用分别批准。 [授权边界及配置](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md)

## 当前状态与建设路线

| 状态 | 已覆盖与下一步 |
| --- | --- |
| 已实现并运行 | V2 本机日常 R83、知识浏览、搜索、业务地图、产品设计参考及权限工作台 |
| 工程已验证 | R82 原生批次装配与发行撤回隔离演练，精确版本与权限回读，双模型及语义索引的受控路径 |
| 持续建设 | R82/R83 复核与发行、领域深化、RAG 候选优化、业务助手、可编辑蓝图与知识生产 |
| 待真实业务验收 | OpenAI 费用对账、全库向量收益、独立业务答案评分、领域签收和目标容量 |

[建设路线](ROADMAP.md) · [V2 进度](docs/delivery/bizatlas-v2/PROGRESS_STATE.md) · [版本记录](CHANGELOG.md)

## 项目文档

| 想了解 | 从这里开始 |
| --- | --- |
| 从业务任务理解产品 | [产品详细设计](docs/product-design/README.md) · [功能图册](docs/showcase.md) · [设计系统](docs/design-system/README.md) |
| 查体系、版本与来源 | [知识编写与交换标准](docs/knowledge-standard/README.md) · [知识建设台账](KNOWLEDGE_PROGRESS.md) |
| 开发 API 或查看实现 | [架构与服务](docs/delivery/bizatlas-v2/ARCHITECTURE.md) · [HTTP 和事件契约](docs/delivery/bizatlas-v2/CONTRACTS.md) · [技术详细设计](docs/technical-design/README.md) |
| 看 AI 验收及使用方式 | [AI 专项](docs/delivery/bizatlas-v2/AI_SPECIALTY.md) · [独立评测](docs/delivery/bizatlas-v2/INDEPENDENT_EVALUATION.md) · [知识包与 MCP](docs/knowledge-standard/05-知识包与AI消费.md) |
| 构建、运行和评审 | [V2 开发指南](v2/README.md) · [正式运行手册](v2/runtime/FORMAL.md) · [技术验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md) · [协作规则](AGENTS.md) |
| 查全量文档 | [设计文档索引](docs/00-文档索引.md) |

## 许可证与资料使用

仓库尚未声明统一开源许可。代码及知识内容的授权范围由维护者确定。第三方来源、图片与研究资料按各自许可使用。
