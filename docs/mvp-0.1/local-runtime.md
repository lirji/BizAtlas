# BizAtlas 本机实例和发行

从仓库根目录执行 `scripts/mvp-local`。三个工作配置使用各自的数据库实例、端口、PID、JAR、网页构建产物和日志。当前本机日常地址固定为 **http://127.0.0.1:15173**。

| 用途 | 选择 | 网页 / Java / MySQL | Compose 项目 |
| --- | --- | --- | --- |
| 日常 | 默认或 `BIZATLAS_PROFILE=daily` | 15173 / 18701 / 33307 | `bizatlas-local` |
| 开发试装 | `BIZATLAS_PROFILE=dev` | 15183 / 18711 / 33311 | `bizatlas-dev` |
| 验收 | `BIZATLAS_PROFILE=acceptance` | 15184 / 18712 / 33312 | `bizatlas-acceptance` |
| 后端自动测试 | `scripts/mvp-local test` 内部临时实例 | 随机 Java 端口 / 33308 | `bizatlas-test-<pid>` |
| 恢复演练 | `restore-check` 内部临时实例 | MySQL 33313 | 独立恢复项目及卷 |

`up` 启动当前配置，`restart` 停止各自 Java/网页进程后加载新构建，`down` 停止该配置的服务并保留日常、开发或验收数据。`status` 从实际网页代理读发行，并从配置对应的 MySQL 查发行头和最后一次种子回执。浏览器回归使用验收配置。开发和验收关闭外部模型并独立选择数据连接。旧版本与新版本先在不同数据库验证，再切换日常使用的数据。

## 备份、恢复演练和发布冲突

`scripts/mvp-local backup` 使用选定实例的 MySQL 做一致性导出，写入权限受限的 `.runtime/backups/`。文件包含工作数据，应保留在授权的本机存储。`scripts/mvp-local restore-check <备份路径>` 在新卷中恢复并检查发行、项目与任务数量，演练结束只清理其创建的临时实例。使用备份迁移应在独立目标核对业务内容和历史引用后再切换。

同序号同摘要复用原回执。不同摘要会报告具体发行和双侧摘要，并停止应用就绪。CI 对照基础提交检查旧发行全部实际输入，允许把逻辑内容相同的文件转存到不可变历史路径。候选只在开发或验收数据中试装。日常库发生冲突时保留原库，备份后迁移可验证的工作数据到拥有权威发行的新库，再选择同一稳定网址。历史学习、项目和编辑记录先核对各自的精确引用。

启动种子每份发行使用一个事务。默认时限为 120 秒，可按本机情况通过 `BIZATLAS_SEED_INSTALL_TIMEOUT_SECONDS` 配置。超时发行回滚，修复后继续复用已提交的发行回执。

本次工作数据定位见 [R70–73 运行验收](../delivery/bizatlas-v1/DELIVERY_STATUS.md#r7073-行业方案存量质量与日常入口)。

R74–75 沿 `bizatlas_daily` 顺序安装。在 `acceptance` 用同一发行验证包、规划、网页和 MCP 后，执行日常备份及重启。R75 日常和验收的种子摘要前缀均为 `be108cb322a7245e`。升级前后核对项目、快照、助手会话与消息、工作台任务、知识草稿和草稿图片的行数与摘要。日常备份路径和核对回执在 `.runtime/industry-quality/`，备份包含本机工作数据。 [R74–75 验收回执](../delivery/bizatlas-v1/DELIVERY_STATUS.md#r7475-餐饮教育培训与行业方案入口)

R76 在 `dev` 隔离数据库完成实际安装、规划、MCP 与浏览器验证后，顺序安装到 `bizatlas_daily`。日常与隔离实例的摘要前缀同为 `619ef86a0e02d354`。本机日常访问地址仍是 15173。验收记录位于 `.runtime/post-r75-quality/`，包括备份位置、升级前后工作数据摘要和日志。 [R76 验收](../delivery/bizatlas-v1/DELIVERY_STATUS.md#r76-旅游住宿与存量复核)

R77 从 `dev` 试装后顺序安装到 `bizatlas_daily`。15173 的网页、Java API 与 MySQL 均回读 R77，隔离库与日常摘要前缀一致，为 `5a04ef2bfd1cf4be`。R76 日常备份经完整性检查，并在独立 MySQL 还原为 R76。14 张身份、项目、草稿、助手会话和工作台相关表的行数和内容摘要一致。日常浏览器复验通过。备份路径、前后摘要与恢复回执保存在 `.runtime/r77-manufacturing-quality/`。 [R77 验收](../delivery/bizatlas-v1/DELIVERY_STATUS.md#r77-生产质量放行与仓库回执)
