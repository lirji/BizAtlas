ALTER TABLE catalog_release
    ADD COLUMN retired TINYINT(1) NOT NULL DEFAULT 0 COMMENT '批次撤回后保留发行与来源摘要墓碑，目录查询停止使用该版本';
