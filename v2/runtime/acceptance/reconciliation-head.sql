-- Authority 只发布参考空间当前探索版的核验元数据。单条查询固定同一读视图，不披露正文或凭据。
-- 历史导入版没有原生发行事件，保留清单身份供执行器精确核对冻结目录。
USE bizatlas_v2_governance_sandbox_acceptance;
CREATE OR REPLACE DEFINER='authority_read'@'%' SQL SECURITY DEFINER VIEW reconciliation_head AS
SELECT m.id AS manifest_id, m.sequence_no AS release_no, e.event_id,
       LOWER(HEX(b.payload_sha)) AS batch_sha, LOWER(HEX(s.input_sha)) AS search_sha,
       s.row_count AS expected_cards, e.policy_epoch, c.epoch AS head_epoch,
       (SELECT COUNT(*) FROM exploration_batch_projection_input i
         JOIN exploration_batch_projection_receipt r
           ON r.event_id=e.event_id AND r.component=i.component
          AND r.row_count=i.row_count AND r.input_sha=i.input_sha
         WHERE i.event_id=COALESCE(e.prepared_event_id,e.event_id)
           AND i.component IN ('catalog','search','graph','media')
           AND e.published_at IS NOT NULL) AS verified_components
FROM workspace w
JOIN policy_clock c ON c.id=1
JOIN release_head h ON h.workspace_id=w.id AND h.channel='EXPLORE'
JOIN release_manifest m ON m.id=h.manifest_id AND m.workspace_id=w.id
                       AND m.channel=h.channel AND m.withdrawn_at IS NULL
LEFT JOIN (exploration_batch_review b JOIN exploration_batch_outbox e
           ON e.batch_id=b.id AND e.event_type='ExplorationBatchPublished.v1')
       ON b.workspace_id=w.id AND b.candidate_sequence=m.sequence_no AND b.status='APPROVED'
LEFT JOIN exploration_batch_projection_input s
       ON s.event_id=COALESCE(e.prepared_event_id,e.event_id) AND s.component='search'
WHERE w.workspace_key='reference' AND w.space_type='REFERENCE';
GRANT SELECT ON bizatlas_v2_governance_sandbox_acceptance.reconciliation_head TO 'reconciliation'@'%';
