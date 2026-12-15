"""日常对账两项调度的持久状态交接。"""

GROUP = "bizatlas-v2-projection-reconciliation"
ADDRESS = "http://projection-reconciliation:29886/"
JOBS = {
    "referenceReconciliationDispatch": ("SHARDING_BROADCAST", "30", "daily-current"),
    "referenceReconciliationConsume": ("FIRST", "45", ""),
}
CLOCK = "CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED)"


def set_daily_schedule(mysql, enabled: bool):
    """在 Admin 同一调度锁内，仅变更登记的两个 BEAN 作业，并回读实际周期与水位。"""
    handlers = ",".join(f"'{handler}'" for handler in JOBS)
    owned_jobs = f"g.app_name='{GROUP}' AND j.executor_handler IN ({handlers})"
    registered = (
        f"g.address_type=1 AND g.address_list='{ADDRESS}' "
        "AND j.glue_type='BEAN' AND j.misfire_strategy='DO_NOTHING' "
        "AND j.executor_block_strategy='DISCARD_LATER' AND j.executor_fail_retry_count=0"
    )
    check = (
        "SELECT j.executor_handler,j.executor_route_strategy,j.schedule_type,j.schedule_conf,"
        "j.trigger_status,j.trigger_next_time,j.executor_param "
        "FROM xxl_job_info j JOIN xxl_job_group g ON g.id=j.job_group "
        f"WHERE {owned_jobs} ORDER BY j.executor_handler;\n"
    )
    updates = []
    for handler, (route, seconds, param) in JOBS.items():
        if enabled:
            # 命令重试保留已启用作业的下次调度时间。刚启用时给 Admin 一个完整周期。
            values = (
                f"j.trigger_next_time=IF(j.trigger_status=0 OR j.trigger_next_time=0,{CLOCK}+{int(seconds) * 1000},j.trigger_next_time), "
                f"j.schedule_type='FIX_RATE',j.schedule_conf='{seconds}',j.executor_param='{param}',j.trigger_status=1"
            )
        else:
            values = "j.trigger_status=0,j.trigger_next_time=0,j.schedule_type='NONE',j.schedule_conf='',j.executor_param=''"
        updates.append(
            "UPDATE xxl_job_info j JOIN xxl_job_group g ON g.id=j.job_group "
            f"SET {values} WHERE {owned_jobs} AND {registered} AND j.executor_handler='{handler}' AND j.executor_route_strategy='{route}';"
        )

    # SQL 断言与状态更新同事务。表只在此会话存在，断言失败时由 MySQL 回滚。
    guard = (
        "CREATE TEMPORARY TABLE daily_xxl_guard ("
        "ok TINYINT NOT NULL COMMENT '当前专用调度及两项固定作业的核对结果', CHECK (ok=1)) "
        "ENGINE=InnoDB COMMENT='日常调度交接事务断言';\n"
    )
    match_routes = " OR ".join(
        f"(j.executor_handler='{handler}' AND j.executor_route_strategy='{details[0]}')"
        for handler, details in JOBS.items()
    )
    assert_jobs = (
        "INSERT INTO daily_xxl_guard (ok) SELECT IF(COUNT(*)=2 AND COUNT(DISTINCT j.executor_handler)=2 "
        f"AND SUM(IF({registered} AND ({match_routes}),1,0))=2,1,0) "
        f"FROM xxl_job_info j JOIN xxl_job_group g ON g.id=j.job_group WHERE {owned_jobs};\n"
    )
    rows = mysql(guard + "START TRANSACTION;\n"
                 "SELECT lock_name FROM xxl_job_lock WHERE lock_name='schedule_lock' FOR UPDATE;\n"
                 "INSERT INTO daily_xxl_guard(ok) SELECT IF(COUNT(*)=1,1,0) FROM xxl_job_lock "
                 "WHERE lock_name='schedule_lock';\n"
                 + assert_jobs + "\n".join(updates) + "\n" + check + "COMMIT;").splitlines()
    if not rows or rows[0] != "schedule_lock" or len(rows) != len(JOBS) + 1:
        raise ValueError("未回读两项日常调度状态")

    jobs = []
    for row in rows[1:]:
        handler, route, schedule, period, active, next_time, param = row.split("\t")
        expected_route, seconds, expected_param = JOBS[handler]
        expected = (expected_route, "FIX_RATE", seconds, "1", expected_param) if enabled else (
                    expected_route, "NONE", "", "0", "")
        next_millis = int(next_time)
        valid_next = next_millis > 0 if enabled else next_millis == 0
        if (route, schedule, period, active, param) != expected or not valid_next:
            raise ValueError("两项日常调度未处于指定生命周期状态")
        jobs.append({"handler": handler, "enabled": enabled, "route": route, "nextTriggerMillis": next_millis})
    return jobs
