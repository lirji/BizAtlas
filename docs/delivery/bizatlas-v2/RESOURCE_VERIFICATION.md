# R81 参考素材的本地和 S3 存储验证

使用现有原创素材 `plm-engineering-change-v1.png`，其业务归属为 `check.plm.engineering-change@1`。R81 的阅读标注把用途定为经授权研究，包含构拟的生产换版数值。对象存储按原始 PNG 字节计算 SHA-256，内容地址固定。 [R81 生产换版知识](../../../knowledge-data/plm-engineering-change/README.md) · [素材来源](../bizatlas-v1/source-research/plm-engineering-change.md)

| 验收项 | 实测 |
| --- | --- |
| 本地文件 | 两个 Java 进程同时创建同一内容，最终保留一个对象，回读与 175794 字节原件一致。无效 PNG 与覆盖本地回读目标均拒绝 |
| S3 | Java 21 与 AWS SDK v2 通过回环 MinIO 的项目专用桶条件写入。重复与跨进程读取复用原件。再提交相同条件直接获得 412。对象记录一个 SHA-256，回读按元数据及完整字节复核 |
| 对比摘要 | `a8f1a0a03cc0d495a9bf295c8ffdde9221045c54b0f97aa7e8197419ae2147ab` |

dev-infra 的 Docker Hub 镜像及 Quay 同版本访问未成功。本轮使用 MinIO 官方 GitHub 发布的同版本 arm64 二进制，SHA-256 校验一致，用于回环验证。对象网关由 `StorageProvider` 切换。全量对象备份、签名链接及其他媒体类型沿各自交付范围验证。

证据存于 `.runtime/bizatlas-v2/`，包括 `resource-build.log`、`r81-resource-roundtrip.log`、`r81-plm-s3-recovered.png` 与 `minio-native-download.log`。 [MinIO 官方发行](https://github.com/minio/minio/releases/tag/RELEASE.2025-09-07T16-13-09Z) · [S3 SDK 文档](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/examples-s3.html)

## 在线授权回读

使用 R81 影子副本的实际阅读集合和用户权限，通过资源 HTTP 服务从 MinIO 取回上述 PNG。确认 175,794 字节与原件一致，响应禁止缓存。验证缺令牌、缺 scope、未绑定账号和旧发行。由受限的演练代理读完真正对象后，原样转回对象前撤回阅读集合并推进权威修订。资源入口二次检查返回 404，没有返回 PNG。同一精确知识成员继续返回 200。证据见 `.runtime/bizatlas-v2/online-resource-r81.log` 与 `online-resource-r81-receipt.json`。 [契约](CONTRACTS.md#在线参考插图)

在独立版本化桶以该原件完成备份和活动对象缺失恢复。授权的 Resource HTTP 请求依次返回 200、503、200，缺失时 Authority 的精确知识仍为 200。回灌后 HTTP 字节与 S3 元数据的 SHA-256 均与原件一致，失权用户读取返回 403。回执为 `.runtime/bizatlas-v2/business-closure/published-media/resource-recovery-65ee1e2f/receipt.json`。 [媒体业务验收](LOCAL_RUNTIME.md#图片替换与发行验收)

## 冻结发行的整批素材迁移

按发行阅读集合导出授权研究的原创图片。导出工具用精确发行、知识版本、`assetId` 和内容 SHA-256 生成运行登记清单及内容地址目录。素材迁移前核对清单摘要。Resource 现有本地或 S3 适配作为活动存储，参照凭据、隔离桶及入口配置。 [配置入口](../../../v2/README.md)

```sh
python3 v2/scripts/export-reference-media.py 81 /path/to/new-r81-media
java -jar /path/to/resource-projection.jar import-manifest /path/to/new-r81-media/manifest.json "$MANIFEST_SHA256" /path/to/new-r81-media/objects
java -jar /path/to/resource-projection.jar backup-manifest /path/to/new-r81-media/manifest.json "$MANIFEST_SHA256" /path/to/backup-objects
java -jar /path/to/resource-projection.jar verify-manifest /path/to/new-r81-media/manifest.json "$MANIFEST_SHA256"
```

切换到专用恢复桶后，用 `import-manifest` 读取备份目录，再运行 `verify-manifest`。迁移沿冻结清单去重，已存在的地址按原摘要校验。回灌先校验整个本地包，拒绝缺件和错摘要。存储中途失败时保留已校验的同摘要对象，修复故障后可原参数重跑。完成回执仅在整批验证通过后输出对象数、字节总量及清单摘要。

在核过发行 SHA-256 的 MinIO `RELEASE.2025-09-07T16-13-09Z` 回环进程建立三个专用版本化桶。R81 阅读集合中 32 个精确引用、32 个对象、3,309,289 字节全部导入、备份和回灌。重复回灌后原桶和恢复桶各有 32 个对象版本，坏清单及不完整本地包均未写入任何对象，既有错误媒体类型拒绝覆写。恢复导入约 1.15 秒，逐件复核约 1.14 秒，均为本机 32 张 PNG 的命令耗时。整体灾备和技术总账中的其他媒体格式继续按原门槛验收。原始回执为 `.runtime/bizatlas-v2/parallel-closure/media-32d103c0/receipt.json`。

## 本机隔离恢复后的 PNG 权限与可用性

Mac + Docker 候选 `cd481ed` 在隔离项目 `bizatlas-v2-acceptance-macrecovery` 使用实际导出备份恢复新桶。经 21 个必要容器的同一候选入口回读 R81 的 32 个 PNG 原图，逐件字节和 SHA-256 一致。实际资源网关对缺少凭据、缺少素材作用域和错误版本依次返回 401、403、404。使用同一读者令牌验证撤权为 403，恢复授权后以 `no-store` 返回精确原图。模拟对象服务中断返回 503，复启同一桶后按原 SHA-256 回读。该 L5 适用于已登记 PNG 和本机单桶业务，新接入格式及多节点部署各按其验收范围登记。

回执位于 `.runtime/bizatlas-v2/local-target-acceptance/isolated/recovery-final/evidence/`，包括 `restored-business-verified.json`、`restored-media-permissions.json` 和 `window.json`。 [技术分级](TECH_STACK.md#技术栈明细) · [本机整套恢复](TECH_ACCEPTANCE.md#本地目标验收与签收)
