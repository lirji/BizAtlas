# Contributing to BizAtlas

[Project overview](README.md) · [项目首页](README_CN.md) · [Repository conventions](AGENTS.md)

## Report an issue

Use [GitHub Issues](https://github.com/lirji/BizAtlas/issues) for actionable bugs, documentation gaps, and feature proposals. Include the commit or release, the affected page or module, reproduction steps, and the expected and observed results. For knowledge corrections, include the knowledge ID, exact version and release, applicable conditions, and a source that reviewers can verify. Keep credentials, private records, and restricted source material out of public issues and pull requests.

## Prepare a change

1. Start a topic branch from current `main`. Keep each change focused and provide a short description of its purpose.
2. Follow the relevant project conventions. Use the [V2 development guide](v2/README.md) for services, the [design system](docs/design-system/README.md) for UI changes, and the [knowledge authoring standards](docs/knowledge-standard/README.md) for content.
3. Run the applicable checks below. In the pull request, link the related issue if there is one, describe how you verified the change, and record any checks still pending. Add screenshots for visible UI changes. Keep the two root READMEs aligned when changing shared instructions or project facts.

## Verify locally

Run commands from the repository root.

| Change | Verification |
| --- | --- |
| Documentation | Check links, code blocks, and the rendered Markdown. Run any setup steps or examples you changed. |
| V2 Java services | Run `mvn -f v2/pom.xml verify`. See the [V2 CI workflow](.github/workflows/bizatlas-v2-ci.yml) for the MySQL, Redis, and contract smoke checks. |
| Frontend | Run `npm --prefix frontend ci` and `npm --prefix frontend run build`. Use the [development browser checks](docs/design-system/检查与验收.md) for affected flows. |
| Knowledge data | Install `jsonschema==4.25.1` in a Python 3.12 environment and run `python3 scripts/verify_knowledge.py`. Use the [knowledge verification guide](docs/knowledge-standard/07-质量验证与技术交接.md) for publication and domain evidence. |

## 中文速览

问题在 [GitHub Issues](https://github.com/lirji/BizAtlas/issues) 提交，附版本、受影响入口、复现步骤和预期结果。知识纠错附精确版本、发行、适用条件与可核验来源。提交 PR 时说明变更范围和验证结果。源码、界面和知识变更分别遵循[协作规则](AGENTS.md)、[设计系统](docs/design-system/README.md)和[知识编写规范](docs/knowledge-standard/README.md)。
