ALTER TABLE draft_illustration
  ADD COLUMN superseded_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '同一工作稿中接替这张图的素材标识；空值表示仍在当前草稿使用',
  ADD CONSTRAINT uq_draft_media_successor UNIQUE (workspace_id,author_account_id,draft_id,superseded_by),
  ADD CONSTRAINT fk_draft_media_successor FOREIGN KEY (workspace_id,author_account_id,draft_id,superseded_by)
    REFERENCES draft_illustration(workspace_id,author_account_id,draft_id,id);
