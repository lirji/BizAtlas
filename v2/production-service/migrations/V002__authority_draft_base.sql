-- 仅在 Production 工作稿库保存精确引用。发行和版本仍归知识权威管理。
ALTER TABLE knowledge_draft
  ADD COLUMN authority_base_id VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '由知识权威签发的新知识稳定标识',
  ADD COLUMN authority_base_version INT UNSIGNED NULL COMMENT '权威基准的精确知识版本',
  ADD COLUMN authority_base_release INT UNSIGNED NULL COMMENT '确认权威知识基准的精确探索发行',
  ADD CONSTRAINT chk_knowledge_draft_authority_base CHECK (
    (authority_base_id IS NULL AND authority_base_version IS NULL AND authority_base_release IS NULL)
    OR (authority_base_id IS NOT NULL AND authority_base_version IS NOT NULL AND authority_base_version > 0
      AND authority_base_release IS NOT NULL AND authority_base_release >= 1000000000
      AND base_version_id IS NULL AND base_release IS NULL)
  );
