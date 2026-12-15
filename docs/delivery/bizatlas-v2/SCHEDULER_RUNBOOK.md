# 调度排障与持续观察

## 先区分故障层次

1. 只读核对 `.runtime/bizatlas-v2/formal-deploy-current` 指针和冻结回执。使用专用上下文 `colima-bizatlas-v2-local`，检查 Admin、MySQL、执行器、Broker、ES 的状态及容器身份。不要输出完整环境变量、原始注册日志、数据库口令或 PerfData 文件。15173 的 Web 健康页只代表入口。
2. 退出时先保存退出码、OOMKilled、StartedAt、FinishedAt、RestartCount、对应容器 ID 的内核 cgroup 记录。137 还可能来自强制终止。对比匿名页、文件页、内核、堆提交与 Full GC 后存活量、元空间、线程和可写可执行映射。看到持续增长时优先在[隔离实验](SCHEDULER_MEMORY.md)复现。保留故障前后数据，禁止靠扩容或正式强制 GC 代替定位。
3. 从管理端回环检查 /auth/login 返回 200，再检查执行器 beat、登记地址、两项作业启用状态、下次触发水位与最新成功日志。按数据库 UTC 时钟查触发和处理码。仅触发成功且处理码为零仍在等待。出现连接错误时核对容器网络、DNS、数据库、回调入口及凭据版本，不能把登录成功当作业务恢复。
4. 已登记任务关联出箱、投递、收件、结果和失败表。漏生成窗口另按当时的幂等键及实际生效的发行历史列出。DO_NOTHING 会跳过误点，不会还原历史。遇到差异先固定清单、组件、源摘要和目标代次，等待合法在途投影完成再复查。已撤回和正在切版的结果单独处置。无授权不做正式修复、重放或重建。
5. 有恢复授权时只恢复经核实异常的服务。先看现有重试状态，避免与自动恢复竞争。核对 HTTP、两种新回调、当前周期最终回执及其他服务身份。内存、作业或数据仍异常时保留告警，按[部署与回退](../../../v2/runtime/FORMAL.md#调度升级与回退)处理。

## 观察器

正式机当前未启用额外的监控容器。使用宿主机按 60 秒间隔执行的 [只读脚本](../../../v2/runtime/scheduler_watch.py)，一次只运行一个实例。使用受限本地目录，保存原始数值和通知。以下示例复查本轮，执行报告命令不需要 Docker。

```sh
p=.runtime/bizatlas-v2/p0
launchctl print "gui/$(id -u)/local.bizatlas.p0.trend"
python3 v2/runtime/scheduler_watch.py "$p/trend" --report
tail -n 1 "$p/trend/samples.jsonl"
```

本轮已在当前用户的 launchd 会话注册，私有 `watch.plist` 指向冻结脚本副本及绝对目录。注销、休眠、宿主关机或会话重建会影响采样。仅当标签确实不存在并核对私有 plist、脚本及 Docker 上下文后，用 `launchctl bootstrap "gui/$(id -u)" "$PWD/$p/watch.plist"` 恢复。其他主机用现有本地定时器运行 `DOCKER_CONTEXT=colima-bizatlas-v2-local python3 v2/runtime/scheduler_watch.py "$p/trend" --notify`，同一路径禁止并发。macOS 通知取决于本机权限，其他平台省略 --notify 并跟踪事件文件。无外发渠道。结束或迁移监测时先存档，再按运维窗口卸载指定标签，保留原始数据。

| 事件 | 判断与恢复 |
| --- | --- |
| MEMORY_80 / MEMORY_90 | memory.current 达 80% / 90% 时本地预警，回落各自阈值以下记录恢复。容器数据不可用时保留已触发的告警。 |
| ADMIN_DOWN / DB_DOWN / SAMPLER | HTTP 非 200、数据库探测失败或 JVM 读数不可用。分别等待实测恢复。 |
| STALLED / TASK_FAILURE | 任一作业未启用、180 秒内缺成功触发及处理，或近 5 分钟触发失败、回调失败、180 秒仍未回调。原生任务另查近 25 分钟耗尽记录。 |
| RECEIPT_STALE / DIVERGENCE | 周期回执超过 20 分钟、回调报告差异、视图或任务不一致。新发行首次等待 120 秒。原生补偿不代替周期成功。差异恢复要求故障消退、调度正常且有更新的周期回执。 |
| RESTART / SAMPLE_GAP | 进程启动时钟变化单独记事件。相邻采样超过 120 秒记录缺口，下一次正常采样只代表重新采到数据。 |

`events.jsonl` 有事件才生成，状态变更记录 ALERT、RECOVERED 或 EVENT。只用通知作为提醒，必须回查持久结果。计时起点见 `state.json` 的 since，满 86,400 秒后的首次采样自动生成 `first-day.json`，持续追加原始采样，按值班周期归档。跨度达标仍需人工检查缺口、重启、缺测、最大用量、匿名页与 GC 后趋势，不能自动判为稳定。首轮 08:57 的两个调试点中 max 被同名事件覆盖为 0，未用于正式告警和 24 小时区间。current、peak 及堆读数保留。宿主采样器停运时无法自告警，应从独立值班端检查最后采样时间。

## 复核与补偿

先用 `check-current` 做只读核验，按 [112 窗口报告](SCHEDULER_GAP.md) 检查源、目标、发布和任务。下列命令是有正式补偿授权后才允许执行的运维入口。本轮只在隔离库验证。使用当前受控执行器的环境和 JAR，不在命令行放访问凭据。

```sh
java -jar "$JAR" recheck "$COMMAND_UUID" "$PUBLISHED_EVENT_UUID" "$GAP_START" "$GAP_END" "$ACTOR" "$TICKET"
```

UTC 秒采用 900 秒对齐的半开区间。事件必须是此刻生效的原生发行，操作人和事由由受控运维入口传入，保留与真实操作者对应的外部工单。原命令重试必须携带完全相同的参数，同号异参拒绝。超时先按 command_id 查询 publication_reconciliation，核对原 request_id、actor、reason、范围及结果，不另造新号。新命令号代表新授权复核。重试耗尽先查目标可用性，DIVERGENT 核对选择标记及实际内容，SUPERSEDED 则查新版本的独立回执。旧出箱失败沿既有 replay 处理。复核只形成当前证据，未生成的历史窗口维持缺失。修复数据须另行授权。
