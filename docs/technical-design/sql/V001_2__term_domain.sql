-- 术语关联领域独立于同维度导航父节点。
ALTER TABLE taxonomy_term
  ADD COLUMN domain_association_id BIGINT UNSIGNED NULL COMMENT '术语所归属的词表领域，其他维度为空',
  ADD CONSTRAINT fk_term_associated_domain FOREIGN KEY (domain_association_id) REFERENCES taxonomy_term (id);
