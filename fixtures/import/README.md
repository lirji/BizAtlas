# 导入协议构拟测试

[正常 JSON](normal.json) 和 [正常 Markdown](normal.md) 是完全等价的交换文件。[执行序列与预期](scenarios.json) 为八个独立测试情境，每个情境开始时有独立夹具状态，含按序输入、申报可访问性、预期逐项结果和回执。JSON Pointer 指向逻辑载荷。`batchId`、`revision` 在测试步骤中声明时覆盖文件字段，用于比较重复行为。

| 验证 | 数据及预期 |
| --- | --- |
| I01 正常 | [正常](normal.json)，两卡及同批关系可导入 |
| I02 重复 | JSON 与 Markdown 同批重放，新批重复三项不写入 |
| I03 缺必填字段 | [缺少功能结果](missing.json)，指出 `/cards/1/body/outcome` |
| I04 悬空关系 | [外部版本不存在](dangling.json)，保留可独立导入卡片 |
| I05 版本冲突 | [同版本换正文](version-conflict.json)，封锁该卡及依赖关系，原版本不改 |
| I06 无权引用 | [无权端点](unauthorized.json)，与不可见引用统一反馈，不回显目标 |
| I07 部分成功 | [错误卡及其关系](partial.json) 阻断，独立成功项保留 |
| I08 重试 | [修复载荷](retry.json) 新 revision 预览后导入未成功项，重复发送返回原回执，改旧批内容拒绝 |

夹具中无生产或客户数据。测试验证逻辑协议和预期可达性。并发、访问控制和事务行为须以未来真实导入实现验证。
