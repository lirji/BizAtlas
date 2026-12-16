# BizAtlas

面向产品设计与系统规划的版本化业务知识库

BizAtlas 帮助产品经理、运营和研发理解业务系统如何运转。从业务地图找到系统和能力，沿流程查看规则与异常，再用同一版本的知识设计页面、比较系统方案，或向业务助手提问。

[English](README.md) · [快速开始](#快速开始) · [产品预览](#产品预览) · [系统架构](#系统架构) · [项目文档](#项目文档) · [参与贡献](CONTRIBUTING.md)

[![BizAtlas 主线 CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml/badge.svg?branch=main)](.github/workflows/bizatlas-ci.yml)
[![BizAtlas V2 主线 CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-v2-ci.yml/badge.svg?branch=main)](.github/workflows/bizatlas-v2-ci.yml)

## 核心能力

| 任务 | BizAtlas 提供的能力 |
| --- | --- |
| 理解业务 | 查阅电商、ERP、制造和 SaaS 等领域的业务地图、流程、规则与异常。 |
| 做产品设计 | 从业务规则找到相关页面原型、字段定义、操作条件与权限。 |
| 规划系统 | 对照候选系统及依赖，在项目方案修订中保存精确引用，并使用获授权的研究包。 |
| 使用业务助手 | 在证据可用时查看带精确引用的答复，或通过只读 MCP 工具查知识。 |
| 维护知识 | 编辑或导入工作草稿，送审、发行，并撤回条目。 |

查阅知识和设计参考可以直接开始，无需先创建项目。[R83 探索发行](docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md)收录 **2,407 张知识卡**、**2,790 条关系**和 **507 项来源登记**。领域核验情况见[知识建设台账](KNOWLEDGE_PROGRESS.md)。

## 快速开始

### 运行 V2 目录搜索冒烟测试

准备 **JDK 21**、**Maven**、**Python 3.12+** 和 **`openssl`** 命令。测试使用冻结的 R81 目录，在本机启动 Java Search、Lucene 和临时测试签发者。无需 Docker、数据库或模型凭据。

```sh
git clone https://github.com/lirji/BizAtlas.git
cd BizAtlas

mvn -f v2/pom.xml -pl search-service -am -DskipTests package
mkdir -p .runtime/readme-quickstart
python3 v2/scripts/export-reference-directory.py 81 .runtime/readme-quickstart/catalog-r81.json

BIZATLAS_V2_SEARCH_PROVIDER=lucene python3 v2/scripts/smoke-foundation.py --search-only \
  --snapshot .runtime/readme-quickstart/catalog-r81.json \
  --logs .runtime/readme-quickstart/search
```

测试使用 `127.0.0.1:18813`，结束后自动停服务。成功时输出六行 `PASS lucene R81`，最后一行 `PASS` 汇总权限、发行范围、专题筛选和空结果检查。若 18813 已占用，执行冒烟命令时可用 `BIZATLAS_V2_SMOKE_SEARCH_PORT` 指定空闲端口。

测试会实际请求 `GET /api/v2/search/reference/releases/81/modules`，其中 `q=PLM 工程变更`、`topic=manufacturing`、`limit=5`。返回包含发行号 `81`、源目录摘要 `sourceSha256`，以及含 `module.manufacturing.plm-change` 的排序结果 `moduleKeys`。调用使用带 `catalog.read` 权限的 V2 JWT。 [HTTP 契约](docs/delivery/bizatlas-v2/CONTRACTS.md#参考目录搜索)

### 运行 Web 应用或更多服务

V2 的 `foundation` 配置加入 Gateway 和 Catalog，使用隔离的 MySQL 与 OIDC。V2 浏览器联调还需对应的前端构建、身份和数据。依 [V2 开发指南](v2/README.md#本机启动)选择服务，再按[浏览器联调说明](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器目录预览)准备前端与身份配置。部署、健康检查和恢复见 [V2 运行手册](v2/runtime/FORMAL.md)。

## 产品预览

[![R81 知识详情中的分渠道退款核对台](docs/assets/screenshots/03-knowledge-detail.png)](docs/assets/screenshots/03-knowledge-detail.png)

R81 的分渠道退款核对台将业务规则、流程状态和页面设计参考关联起来。[完整功能图册](docs/showcase.md)还包括业务地图、设计中心、系统规划、知识工作台，以及隔离环境中的助手答复。

## 系统架构

```mermaid
flowchart TB
    Web["React Web"] --> Gateway["Gateway"]
    OIDC["Keycloak / OIDC"] -.-> Gateway
    Gateway --> Authority["Knowledge Authority"]
    Gateway --> Services["Planning · Production · Assistant"]
    Gateway --> Projections["Catalog · Search · Graph · Resource"]
    Services -->|"精确引用与权限核对"| Authority
    Projections -->|"按用途核对披露权限"| Authority
    Authority --> Store[("MySQL · 发行与 Outbox")]
    Store -->|"发行与撤回事件"| Broker["RocketMQ"]
    Broker --> Projections
```

Knowledge Authority 管理发行成员、精确版本及披露策略，发行和撤回与事务 Outbox 一并提交。读服务将发行数据投影为目录、索引、图谱和媒体。助手核对调用者的当前用途权限，外部生成不可用时可返回本地证据。 [V2 架构](docs/delivery/bizatlas-v2/ARCHITECTURE.md) · [服务目录](docs/delivery/bizatlas-v2/SERVICE_CATALOG.md) · [AI 评测](docs/delivery/bizatlas-v2/AI_SPECIALTY.md)

| 层次 | 核心技术 |
| --- | --- |
| Web | React 19 · TypeScript 6 · Ant Design 6 · Vite 8 |
| V2 服务 | Java 21 · Spring Boot 4.0.10 · Spring Cloud 2025.1.5 · Maven |
| 数据与消息 | MySQL · Elasticsearch · Neo4j · Redis · MinIO/S3 · RocketMQ |
| 身份与 AI | Keycloak/OIDC · Spring AI 2.0.3 · OpenAI 和 DeepSeek 适配 · 只读 MCP |

精确依赖、可选集成和已验收范围见 [V2 Maven 配置](v2/pom.xml)、[前端锁文件](frontend/package-lock.json)和[技术栈总账](docs/delivery/bizatlas-v2/TECH_STACK.md)。

## 项目文档

| 想了解 | 从这里开始 |
| --- | --- |
| 产品及业务任务 | [产品详细设计](docs/product-design/README.md) · [设计系统](docs/design-system/README.md) |
| 源码与本机开发 | [V2 多模块及启动](v2/README.md) · [React 前端](frontend/) · [V1 后端](backend/) · [贡献指南](CONTRIBUTING.md) |
| 对接 HTTP 或 MCP | [V2 OpenAPI](v2/contracts/openapi-complete.json) · [HTTP 与事件契约](docs/delivery/bizatlas-v2/CONTRACTS.md) · [知识包与 MCP](docs/knowledge-standard/05-知识包与AI消费.md) |
| 使用及编写知识 | [知识数据目录](knowledge-data/README.md) · [编写和交换标准](docs/knowledge-standard/README.md) |
| 当前成熟度与后续计划 | [建设路线](ROADMAP.md) · [V2 技术验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md) · [版本记录](CHANGELOG.md) |
| 查询全量文档 | [设计文档索引](docs/00-文档索引.md) |

V2 是当前应用主线，V1 后端保留为历史与回归基线。检索相关性、答案质量和容量证据随专项验收更新。外部模型调用按提供方、数据、用途和预算审批。 [模型授权](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md)

## 参与贡献与资料许可

问题报告、变更准备和检查命令见[贡献指南](CONTRIBUTING.md)。

仓库尚未声明统一的开源许可证。复用或再分发代码及知识资产前，请向维护者确认授权。第三方资料按各自许可使用。
