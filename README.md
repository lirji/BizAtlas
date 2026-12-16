# BizAtlas

Versioned business knowledge for product design and system planning

BizAtlas helps product managers, operations teams, and engineers understand how business systems work. Start with a business map, follow a process to its rules and exceptions, then use the same versioned references to design a page, compare systems, or ask the business assistant.

[简体中文](README_CN.md) · [Quick start](#quick-start) · [Product preview](#product-preview) · [Architecture](#architecture) · [Documentation](#documentation) · [Contributing](CONTRIBUTING.md)

[![BizAtlas CI on main](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml/badge.svg?branch=main)](.github/workflows/bizatlas-ci.yml)
[![BizAtlas V2 CI on main](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-v2-ci.yml/badge.svg?branch=main)](.github/workflows/bizatlas-v2-ci.yml)

## What you can do

| Task | What BizAtlas provides |
| --- | --- |
| Explore a business domain | Browse capabilities, workflows, rules, and exceptions across systems such as commerce, ERP, manufacturing, and SaaS. |
| Design a product | Trace a rule to related page prototypes, field definitions, actions, and permissions. |
| Plan a system | Compare candidate systems and dependencies, retain exact references in project revisions, and use authorized research packs. |
| Ask the business assistant | Read answers with exact citations where evidence is available. Use read-only MCP tools for knowledge lookup and other supported tasks. |
| Maintain knowledge | Edit or import working drafts, submit for review, publish a release, and withdraw entries. |

Browsing and design references are available without creating a project. The [R83 exploration release](docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md) records **2,407 knowledge cards**, **2,790 relationships**, and **507 registered sources**. Domain verification is tracked separately in the [knowledge ledger](KNOWLEDGE_PROGRESS.md).

## Quick start

### Run the V2 catalog search smoke test

Requires **JDK 21**, **Maven**, **Python 3.12+**, and an **`openssl`** command. This runs the Java Search service against a frozen R81 catalog using Lucene and a temporary test issuer on loopback. It needs no Docker, database, or model credentials.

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

The smoke test starts Search on `127.0.0.1:18813` and stops it when finished. Look for six `PASS lucene R81` lines and a final `PASS` for permissions, release scope, topic filters, and empty results. If port 18813 is occupied, set `BIZATLAS_V2_SMOKE_SEARCH_PORT` to a free port for the smoke command.

The test sends a real HTTP request to `GET /api/v2/search/reference/releases/81/modules` with `q=PLM 工程变更`, `topic=manufacturing`, and `limit=5`. The response includes release number `81`, the source digest in `sourceSha256`, and ranked `moduleKeys` containing `module.manufacturing.plm-change`. The request uses a V2 JWT with the `catalog.read` scope. [HTTP contract](docs/delivery/bizatlas-v2/CONTRACTS.md#参考目录搜索)

### Run the Web application or more services

The V2 `foundation` profile adds Gateway and Catalog with isolated MySQL and OIDC. The V2 browser setup also requires a compatible frontend build and configured identity and data. Follow the [V2 development guide](v2/README.md#本机启动) for service profiles and the [browser setup](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器目录预览) for frontend and identity configuration. For runtime deployment and recovery, use the [V2 deployment runbook](v2/runtime/FORMAL.md).

## Product preview

[![An R81 knowledge card for a refund reconciliation workspace](docs/assets/screenshots/03-knowledge-detail.png)](docs/assets/screenshots/03-knowledge-detail.png)

The R81 refund reconciliation card connects business rules and workflow states to product design references. The [product gallery](docs/showcase.md) shows the business map, design center, system planning, knowledge workbench, and an assistant response captured in an isolated environment.

## Architecture

```mermaid
flowchart TB
    Web["React Web"] --> Gateway["Gateway"]
    OIDC["Keycloak / OIDC"] -.-> Gateway
    Gateway --> Authority["Knowledge Authority"]
    Gateway --> Services["Planning · Production · Assistant"]
    Gateway --> Projections["Catalog · Search · Graph · Resource"]
    Services -->|"Exact references and policy checks"| Authority
    Projections -->|"Disclosure checks where required"| Authority
    Authority --> Store[("MySQL · Releases and Outbox")]
    Store -->|"Publish and withdraw events"| Broker["RocketMQ"]
    Broker --> Projections
```

Knowledge Authority owns release membership, exact versions, and disclosure policy. Publishing and withdrawal commit with the transactional outbox. The read services project release data into catalog, search, graph, and media stores. The assistant checks what the current caller may use and can return local evidence when external generation is unavailable. [V2 architecture](docs/delivery/bizatlas-v2/ARCHITECTURE.md) · [Service catalog](docs/delivery/bizatlas-v2/SERVICE_CATALOG.md) · [Assistant evidence and evaluation](docs/delivery/bizatlas-v2/AI_SPECIALTY.md)

| Layer | Core stack |
| --- | --- |
| Web | React 19 · TypeScript 6 · Ant Design 6 · Vite 8 |
| V2 services | Java 21 · Spring Boot 4.0.10 · Spring Cloud 2025.1.5 · Maven |
| Data and messaging | MySQL · Elasticsearch · Neo4j · Redis · MinIO/S3 · RocketMQ |
| Identity and AI | Keycloak/OIDC · Spring AI 2.0.3 · OpenAI and DeepSeek adapters · read-only MCP |

See the [V2 Maven configuration](v2/pom.xml), [frontend lockfile](frontend/package-lock.json), and [technology inventory](docs/delivery/bizatlas-v2/TECH_STACK.md) for pinned versions, optional integrations, and verification scope.

## Documentation

| If you want to… | Start here |
| --- | --- |
| Understand the product and its workflows | [Product design](docs/product-design/README.md) · [Design system](docs/design-system/README.md) |
| Find code and develop locally | [V2 services and startup](v2/README.md) · [React frontend](frontend/) · [V1 backend](backend/) · [Contribution guide](CONTRIBUTING.md) |
| Integrate with HTTP or MCP | [V2 OpenAPI](v2/contracts/openapi-complete.json) · [HTTP and event contracts](docs/delivery/bizatlas-v2/CONTRACTS.md) · [Knowledge packs and MCP](docs/knowledge-standard/05-知识包与AI消费.md) |
| Work with business knowledge | [Knowledge data](knowledge-data/README.md) · [Authoring and exchange standards](docs/knowledge-standard/README.md) |
| Check maturity and planned work | [Roadmap](ROADMAP.md) · [V2 verification](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md) · [Changelog](CHANGELOG.md) |
| Browse the full documentation | [Design documentation index](docs/00-文档索引.md) |

V2 is the active application line. The V1 backend remains available as a historical and regression baseline. Search relevance, answer quality, and capacity evidence are tracked in the linked verification records. External model calls require authorization for the provider, data, purpose, and budget. [Model authorization](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md)

## Contributing and licensing

See the [contribution guide](CONTRIBUTING.md) for issue reports, changes, and the checks to run.

The repository has no repository-wide open-source license. Confirm permission with the maintainer before reusing or redistributing code or knowledge assets. Third-party materials follow their respective licenses.
