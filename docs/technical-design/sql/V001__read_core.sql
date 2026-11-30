-- 技术设计草案，实施时以 Flyway 审核提交。时间会话固定 UTC。
SET time_zone = '+00:00';

CREATE TABLE account (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  login_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '登录名称的归一化唯一键',
  person_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '受信任人员身份，同一人员多个账号用同一键',
  password_hash VARCHAR(255) NULL COMMENT '本地口令哈希，外部身份留空',
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '注册时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_account_login (login_key),
  KEY ix_account_person (person_key),
  CHECK (status IN ('ACTIVE','DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台账号与人员主体，供成员权限和独立核验';

CREATE TABLE workspace (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  workspace_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '稳定空间编码',
  space_type VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'PERSONAL、TEAM 或 REFERENCE',
  personal_account_id BIGINT UNSIGNED NULL COMMENT '个人空间归属账号，其他空间为空',
  name VARCHAR(160) NOT NULL COMMENT '空间名',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_workspace_key (workspace_key),
  UNIQUE KEY uq_workspace_personal (personal_account_id),
  FOREIGN KEY (personal_account_id) REFERENCES account (id),
  CHECK ((space_type='PERSONAL' AND personal_account_id IS NOT NULL) OR (space_type IN ('TEAM','REFERENCE') AND personal_account_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人或团队知识边界，公共参考由受控空间授权';

CREATE TABLE workspace_grant (
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '空间',
  account_id BIGINT UNSIGNED NOT NULL COMMENT '账号',
  role_code VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '平台角色动作集合编码',
  domain_code VARCHAR(191) COLLATE utf8mb4_bin NOT NULL DEFAULT '*' COMMENT '星号表示空间范围，其余为授权领域',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '授权时间',
  PRIMARY KEY (workspace_id,account_id,role_code,domain_code),
  KEY ix_grant_actor (account_id,workspace_id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (account_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='账号在一个空间内的角色与可选领域，用于实时授权';

CREATE TABLE policy_clock (
  id TINYINT UNSIGNED NOT NULL COMMENT '固定单行键',
  epoch BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '只增事件序号',
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '最近变更数据库时间',
  PRIMARY KEY (id),
  CHECK (id=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='单库授权与撤回变更序号，用于投影披露栅栏';

CREATE TABLE taxonomy_version (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  version_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '词表版本编码',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '登记日期',
  PRIMARY KEY (id),
  UNIQUE KEY uq_taxonomy_version (version_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='词表快照，卡片和发行记录固定使用';

CREATE TABLE taxonomy_term (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  taxonomy_id BIGINT UNSIGNED NOT NULL COMMENT '词表快照',
  dimension VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '领域、行业、终端、角色、模式或术语',
  term_code VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '跨版本稳定概念标识',
  label VARCHAR(200) NOT NULL COMMENT '显示名',
  definition TEXT NOT NULL COMMENT '定义与范围',
  parent_id BIGINT UNSIGNED NULL COMMENT '同版本同维度的父概念',
  PRIMARY KEY (id),
  UNIQUE KEY uq_term_code (taxonomy_id,dimension,term_code),
  UNIQUE KEY uq_term_parent_scope (taxonomy_id,dimension,id),
  FOREIGN KEY (taxonomy_id) REFERENCES taxonomy_version (id),
  FOREIGN KEY (taxonomy_id,dimension,parent_id) REFERENCES taxonomy_term (taxonomy_id,dimension,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='词表快照中的分面概念及业务术语';

CREATE TABLE term_alias (
  term_id BIGINT UNSIGNED NOT NULL COMMENT '词表概念',
  normalized_alias VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT 'NFKC及大小写折叠后的检索键',
  display_alias VARCHAR(191) NOT NULL COMMENT '可见名称或别名',
  PRIMARY KEY (term_id,normalized_alias),
  KEY ix_alias_lookup (normalized_alias,term_id),
  FOREIGN KEY (term_id) REFERENCES taxonomy_term (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='术语首选名称和同义检索入口，允许同形多义';

CREATE TABLE knowledge_item (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部引用主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '知识权威空间',
  stable_id VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '交换知识ID，不含版本',
  type_code VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '十二类受控知识项',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '首次登记时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_item_ref (workspace_id,stable_id),
  KEY ix_item_type (workspace_id,type_code,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间内知识身份，固定外部稳定ID及知识类型';

CREATE TABLE knowledge_version (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '版本内部主键',
  item_id BIGINT UNSIGNED NOT NULL COMMENT '知识身份',
  version_no INT UNSIGNED NOT NULL COMMENT '知识修订号',
  body_schema SMALLINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '内部类型化正文版本',
  taxonomy_id BIGINT UNSIGNED NOT NULL COMMENT '所用词表固定版本',
  title VARCHAR(240) NOT NULL COMMENT '作者标题',
  summary TEXT NOT NULL COMMENT '作者摘要',
  scope_text TEXT NOT NULL COMMENT '适用范围叙述',
  owner_label VARCHAR(240) NOT NULL COMMENT '申报维护责任',
  author_account_id BIGINT UNSIGNED NOT NULL COMMENT '接收方可审计的作者人员',
  declared_state VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '输入申报状态',
  state VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '受信任生命周期',
  access_tier VARCHAR(16) NOT NULL DEFAULT 'SPACE' COMMENT 'SPACE 或 PUBLIC 候选范围',
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '对当前行治理状态的并发 CAS',
  body JSON NOT NULL COMMENT '未解析类型正文，历史 JSON',
  wire_classification JSON NOT NULL COMMENT '作者分类原形，标量和数组仅在交换编码保留',
  applicability JSON NULL COMMENT '作者提供的独立适用条件',
  generation JSON NULL COMMENT '申报生成方式及运行引用',
  content_sha BINARY(32) NOT NULL COMMENT '规范化作者载荷摘要',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '版本创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_knowledge_identity (id,item_id),
  UNIQUE KEY uq_knowledge_exact (item_id,version_no),
  KEY ix_knowledge_review (state,created_at,id),
  FOREIGN KEY (item_id) REFERENCES knowledge_item (id),
  FOREIGN KEY (taxonomy_id) REFERENCES taxonomy_version (id),
  FOREIGN KEY (author_account_id) REFERENCES account (id),
  CHECK (version_no>0 AND body_schema>0),
  CHECK (state IN ('DRAFT','IN_REVIEW','PUBLISHED','DEPRECATED','WITHDRAWN')),
  CHECK (access_tier IN ('SPACE','PUBLIC'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡片精确版本与原始作者正文，治理状态独立维护';

CREATE TABLE version_facet (
  version_id BIGINT UNSIGNED NOT NULL COMMENT '知识版本',
  term_id BIGINT UNSIGNED NOT NULL COMMENT '匹配版本快照中的词表概念',
  is_primary BOOLEAN NOT NULL DEFAULT FALSE COMMENT '只给主领域标真',
  PRIMARY KEY (version_id,term_id),
  KEY ix_facet_lookup (term_id,version_id),
  FOREIGN KEY (version_id) REFERENCES knowledge_version (id),
  FOREIGN KEY (term_id) REFERENCES taxonomy_term (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='由作者分类确定性投影为分面倒排，按角色、端和模式过滤';

CREATE TABLE knowledge_claim (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '陈述内部引用',
  version_id BIGINT UNSIGNED NOT NULL COMMENT '所属知识版本',
  claim_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '卡内稳定陈述编号',
  position INT UNSIGNED NOT NULL COMMENT '原数组顺序',
  kind VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '陈述性质',
  claim_text TEXT NOT NULL COMMENT '原始陈述',
  declared_level VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '生产者申报证据等级',
  PRIMARY KEY (id),
  UNIQUE KEY uq_claim_ref (version_id,claim_key),
  UNIQUE KEY uq_claim_order (version_id,position),
  FOREIGN KEY (version_id) REFERENCES knowledge_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='关键陈述与申报证据等级，保留输入顺序';

CREATE TABLE source_record (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '精确来源内部主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '来源责任空间',
  source_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '导入用稳定标识',
  revision_no INT UNSIGNED NOT NULL COMMENT '来源登记修订号',
  metadata JSON NOT NULL COMMENT '来源发布者、题名、网址、许可等输入原形',
  attachment_key VARCHAR(220) NULL COMMENT '介质存储键，可授权读取',
  access_state VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT '受信任许可状态',
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '许可变更 CAS',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '登记时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_source_version (workspace_id,source_key,revision_no),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  CHECK (revision_no>0 AND access_state IN ('PENDING','ALLOWED','REVOKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='来源登记快照，保留许可判断依据及可选附件定位';

CREATE TABLE relation_version (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '关系版本主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '断言权威空间',
  stable_id VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '断言稳定标识',
  version_no INT UNSIGNED NOT NULL COMMENT '断言修订',
  source_vid BIGINT UNSIGNED NOT NULL COMMENT '源卡片精确版本',
  target_vid BIGINT UNSIGNED NOT NULL COMMENT '目标卡片精确版本',
  source_endpoint VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '交换原始源引用，审计记录',
  target_endpoint VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '交换原始目标引用，审计记录',
  type_code VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '受控断言类型',
  declared_state VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '申报生命周期',
  state VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '受信任生命周期',
  declared_level VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '申报证据等级',
  reason TEXT NOT NULL COMMENT '断言理由',
  condition_json JSON NULL COMMENT '结构化条件',
  is_primary BOOLEAN NULL COMMENT '仅HAS_SCENARIO指定主场景归属',
  strength VARCHAR(8) NULL COMMENT '仅REQUIRES指定硬或软',
  inherit_paths JSON NULL COMMENT '仅变体指从基线读取的指针',
  override_paths JSON NULL COMMENT '仅变体指业务覆盖位',
  from_day DATE NULL COMMENT '含起始日，按UTC日期解释',
  until_day DATE NULL COMMENT '不含结束日',
  assertion_sha BINARY(32) NOT NULL COMMENT '使用标准化方向与条件的语义摘要',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '记录时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_relation_exact (workspace_id,stable_id,version_no),
  KEY ix_relation_from (source_vid,type_code,target_vid),
  KEY ix_relation_to (target_vid,type_code,source_vid),
  KEY ix_relation_semantic (workspace_id,type_code,assertion_sha,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (source_vid) REFERENCES knowledge_version (id),
  FOREIGN KEY (target_vid) REFERENCES knowledge_version (id),
  CHECK (version_no>0 AND source_vid<>target_vid),
  CHECK (until_day IS NULL OR from_day IS NULL OR until_day>from_day),
  CHECK (state IN ('DRAFT','IN_REVIEW','PUBLISHED','DEPRECATED','WITHDRAWN')),
  CHECK ((type_code='HAS_SCENARIO' AND is_primary IS NOT NULL) OR (type_code<>'HAS_SCENARIO' AND is_primary IS NULL)),
  CHECK ((type_code='REQUIRES' AND strength IS NOT NULL AND strength IN ('HARD','SOFT')) OR (type_code<>'REQUIRES' AND strength IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='精确端点的关系断言版本，方向、条件与覆盖可独立维护';

CREATE TABLE evidence_link (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '证据关联主键',
  claim_id BIGINT UNSIGNED NULL COMMENT '陈述主键，二种归属恰选一',
  relation_id BIGINT UNSIGNED NULL COMMENT '关系版本主键，二种归属恰选一',
  source_id BIGINT UNSIGNED NOT NULL COMMENT '来源快照',
  position INT UNSIGNED NOT NULL COMMENT '证据数组顺序',
  locator TEXT NOT NULL COMMENT '章节、页码或授权定位',
  stance VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'SUPPORTS、CONTRADICTS、CONTEXT',
  PRIMARY KEY (id),
  UNIQUE KEY uq_claim_evidence_order (claim_id,position),
  UNIQUE KEY uq_rel_evidence_order (relation_id,position),
  KEY ix_evidence_source (source_id,id),
  FOREIGN KEY (claim_id) REFERENCES knowledge_claim (id),
  FOREIGN KEY (relation_id) REFERENCES relation_version (id),
  FOREIGN KEY (source_id) REFERENCES source_record (id),
  CHECK ((claim_id IS NULL)<>(relation_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='陈述或关系到精确来源的有序证据关联';

CREATE TABLE governance_record (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '历史记录编号',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '决定权威空间',
  target_kind VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'CARD、CLAIM、RELATION、SOURCE、COLLECTION',
  target_pk BIGINT UNSIGNED NOT NULL COMMENT '按类型由治理应用验证的数据库主键',
  decision VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'SUBMITTED、RETURNED、EXPLORATION_ALLOWED 等',
  effective_level VARCHAR(12) NULL COMMENT '人工判定的等级，非证据动作留空',
  actor_id BIGINT UNSIGNED NOT NULL COMMENT '执行账号',
  actor_person_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '执行时人员标识',
  reason TEXT NOT NULL COMMENT '人审理由或撤回依据',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '决定时间',
  PRIMARY KEY (id),
  KEY ix_governance_subject (target_kind,target_pk,id),
  KEY ix_governance_workspace (workspace_id,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (actor_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='追加审核、证据判断与撤回，保留实际人员及理由';

CREATE TABLE release_manifest (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '清单内部编号，可构成公共快照引用',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '发行权威空间',
  channel VARCHAR(16) NOT NULL COMMENT 'EXPLORE 或 FORMAL',
  sequence_no INT UNSIGNED NOT NULL COMMENT '同空间同频道递增版本',
  taxonomy_id BIGINT UNSIGNED NOT NULL COMMENT '该发行首选导航词表',
  author_id BIGINT UNSIGNED NOT NULL COMMENT '发布账号或初始化操作员',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '发行时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_release_sequence (workspace_id,channel,sequence_no),
  UNIQUE KEY uq_release_scope (workspace_id,channel,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (taxonomy_id) REFERENCES taxonomy_version (id),
  FOREIGN KEY (author_id) REFERENCES account (id),
  CHECK (channel IN ('EXPLORE','FORMAL') AND sequence_no>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间及用途的不可变完整发行清单，待验证与正式使用独立';

CREATE TABLE release_head (
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '空间',
  channel VARCHAR(16) NOT NULL COMMENT '与清单相同的用途频道',
  manifest_id BIGINT UNSIGNED NOT NULL COMMENT '当前清单',
  PRIMARY KEY (workspace_id,channel),
  FOREIGN KEY (workspace_id,channel,manifest_id) REFERENCES release_manifest (workspace_id,channel,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='读侧原子切换的当前发行指针';

CREATE TABLE release_card (
  manifest_id BIGINT UNSIGNED NOT NULL COMMENT '不可变发行清单',
  item_id BIGINT UNSIGNED NOT NULL COMMENT '知识身份，每个清单仅一版',
  version_id BIGINT UNSIGNED NOT NULL COMMENT '选定版本',
  PRIMARY KEY (manifest_id,item_id),
  UNIQUE KEY uq_release_card (manifest_id,version_id),
  KEY ix_release_card_reverse (version_id,manifest_id),
  FOREIGN KEY (manifest_id) REFERENCES release_manifest (id),
  FOREIGN KEY (version_id,item_id) REFERENCES knowledge_version (id,item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='发行内每个知识身份的精确版本，关闭后保留历史';

CREATE TABLE release_relation (
  manifest_id BIGINT UNSIGNED NOT NULL COMMENT '发行清单',
  relation_id BIGINT UNSIGNED NOT NULL COMMENT '精确关系断言',
  assertion_sha BINARY(32) NOT NULL COMMENT '发布范围内的语义唯一键',
  PRIMARY KEY (manifest_id,relation_id),
  UNIQUE KEY uq_release_assertion (manifest_id,assertion_sha),
  KEY ix_release_rel_reverse (relation_id,manifest_id),
  FOREIGN KEY (manifest_id) REFERENCES release_manifest (id),
  FOREIGN KEY (relation_id) REFERENCES relation_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='清单内封存的关系版本及已确认语义去重值';

CREATE TABLE collection_version (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '版本主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '编排权威空间',
  collection_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '编排稳定编码',
  version_no INT UNSIGNED NOT NULL COMMENT '精确引用版本',
  taxonomy_id BIGINT UNSIGNED NOT NULL COMMENT '词表版本',
  kind VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'CATALOG、MAP、SET、MENU、SOLUTION 或 PACKAGE',
  title VARCHAR(240) NOT NULL COMMENT '展示名',
  payload JSON NOT NULL COMMENT '固定编排元数据，包保留原始Manifest',
  state VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '受信编排状态',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '登记时点',
  PRIMARY KEY (id),
  UNIQUE KEY uq_collection_version (workspace_id,collection_key,version_no),
  KEY ix_collection_kind (workspace_id,kind,collection_key,version_no),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (taxonomy_id) REFERENCES taxonomy_version (id),
  CHECK (version_no>0 AND state IN ('DRAFT','PUBLISHED','WITHDRAWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='目录、地图、集合、菜单、方案与包的精确清单版本';

CREATE TABLE collection_entry (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  collection_id BIGINT UNSIGNED NOT NULL COMMENT '编排版本',
  entry_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '跨版本稳定节点编码',
  parent_id BIGINT UNSIGNED NULL COMMENT '同一个编排版本中的父节点',
  position INT UNSIGNED NOT NULL COMMENT '同一父节点下编排顺序',
  label VARCHAR(240) NOT NULL COMMENT '自定义显示名',
  entry_kind VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'GROUP、PLANNED、CARD、RELATION 或 DEPENDENCY',
  card_version_id BIGINT UNSIGNED NULL COMMENT '可选精确知识卡引用',
  relation_version_id BIGINT UNSIGNED NULL COMMENT '可选精确断言引用',
  dependency_id BIGINT UNSIGNED NULL COMMENT '可选精确依赖包版本',
  member_role VARCHAR(16) NULL COMMENT 'REQUIRED、RECOMMENDED、OPTIONAL',
  condition_json JSON NULL COMMENT '可选适用条件',
  note TEXT NULL COMMENT '编排理由及可披露缺口',
  PRIMARY KEY (id),
  UNIQUE KEY uq_entry_code (collection_id,entry_key),
  UNIQUE KEY uq_entry_parent_scope (collection_id,id),
  KEY ix_entry_navigation (collection_id,parent_id,position,id),
  KEY ix_entry_card (card_version_id,collection_id),
  FOREIGN KEY (collection_id) REFERENCES collection_version (id),
  FOREIGN KEY (collection_id,parent_id) REFERENCES collection_entry (collection_id,id),
  FOREIGN KEY (card_version_id) REFERENCES knowledge_version (id),
  FOREIGN KEY (relation_version_id) REFERENCES relation_version (id),
  FOREIGN KEY (dependency_id) REFERENCES collection_version (id),
  CHECK ((entry_kind IN ('GROUP','PLANNED') AND card_version_id IS NULL AND relation_version_id IS NULL AND dependency_id IS NULL) OR (entry_kind='CARD' AND card_version_id IS NOT NULL AND relation_version_id IS NULL AND dependency_id IS NULL) OR (entry_kind='RELATION' AND card_version_id IS NULL AND relation_version_id IS NOT NULL AND dependency_id IS NULL) OR (entry_kind='DEPENDENCY' AND card_version_id IS NULL AND relation_version_id IS NULL AND dependency_id IS NOT NULL)),
  CHECK (member_role IS NULL OR member_role IN ('REQUIRED','RECOMMENDED','OPTIONAL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='树形目录节点及集合、方案与包的显式成员';

CREATE TABLE release_collection (
  manifest_id BIGINT UNSIGNED NOT NULL COMMENT '发行清单',
  collection_id BIGINT UNSIGNED NOT NULL COMMENT '编排版本',
  PRIMARY KEY (manifest_id,collection_id),
  KEY ix_release_collection_reverse (collection_id,manifest_id),
  FOREIGN KEY (manifest_id) REFERENCES release_manifest (id),
  FOREIGN KEY (collection_id) REFERENCES collection_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='每个发行清单的可见目录、地图及其他编排精确版本';

CREATE TABLE search_document (
  version_id BIGINT UNSIGNED NOT NULL COMMENT '卡片精确版本',
  input_sha BINARY(32) NOT NULL COMMENT '投影输入版本与渲染器摘要',
  title VARCHAR(240) NOT NULL COMMENT '标题供搜索',
  search_text MEDIUMTEXT NOT NULL COMMENT '受控可索引片段，排除独立授权字段与证据材料',
  built_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '投影生成时间',
  PRIMARY KEY (version_id),
  FULLTEXT KEY ft_search (title,search_text) WITH PARSER ngram,
  FOREIGN KEY (version_id) REFERENCES knowledge_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='可重建的无秘密文本全文索引，结果由实时授权裁决';

CREATE TABLE audit_event (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '追加事件序号',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '操作空间',
  actor_id BIGINT UNSIGNED NOT NULL COMMENT '操作账号',
  action_code VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '稳定操作编码',
  target_ref VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '业务目标标识',
  trace_id VARCHAR(64) NULL COMMENT '追踪关联键',
  command_key VARCHAR(128) COLLATE utf8mb4_bin NULL COMMENT '同步写命令去重值，非命令事件为空',
  request_sha BINARY(32) NULL COMMENT '命令规范请求的摘要，命令键非空时必须提供',
  result_ref VARCHAR(220) NULL COMMENT '可重新授权查询的结果引用',
  details JSON NULL COMMENT '脱敏后的最小审计信息',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '操作提交时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_audit_command (workspace_id,actor_id,action_code,command_key),
  CHECK ((command_key IS NULL)=(request_sha IS NULL)),
  KEY ix_audit_space (workspace_id,id),
  KEY ix_audit_target (workspace_id,target_ref,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (actor_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='关键操作审计，保存可披露摘要与关联编号';

INSERT INTO policy_clock (id,epoch) VALUES (1,0);
