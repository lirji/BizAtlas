CREATE TABLE catalog_release (
    release_no INT UNSIGNED NOT NULL COMMENT '参考目录的源探索发行编号',
    source_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '源目录 JSON 文件的 SHA-256',
    PRIMARY KEY (release_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='V2 可重建的参考目录发行投影';

CREATE TABLE catalog_module (
    release_no INT UNSIGNED NOT NULL COMMENT '关联参考目录发行编号',
    module_key VARCHAR(117) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '源发行的稳定模块键',
    topic_key VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '源发行的所属知识专题键',
    title VARCHAR(180) NOT NULL COMMENT '源发行中的模块标题',
    summary VARCHAR(1800) NOT NULL COMMENT '可公开的模块职责说明',
    PRIMARY KEY (release_no, module_key),
    CONSTRAINT fk_catalog_module_release FOREIGN KEY (release_no) REFERENCES catalog_release (release_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='固定发行中的参考目录模块元数据，知识正文由权威服务提供';
