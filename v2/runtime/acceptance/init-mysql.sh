#!/bin/sh
# 由 MySQL 官方镜像在空数据卷内运行。每个领域保留自己的账号和 Schema。
set -eu
create_domain() {
    schema="$1"
    account="$2"
    password="$3"
    case "$password" in
        ''|*[!a-zA-Z0-9_-]*) printf '%s\n' "验收账号凭据字符无效: $account" >&2; return 1 ;;
    esac
    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS \`$schema\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
CREATE USER IF NOT EXISTS '$account'@'%' IDENTIFIED BY '$password';
GRANT ALL PRIVILEGES ON \`$schema\`.* TO '$account'@'%';
SQL
}
create_domain bizatlas_v2_catalog catalog "$ACCEPTANCE_CATALOG_DB_PASSWORD"
create_domain bizatlas_v2_governance_sandbox_acceptance authority "$ACCEPTANCE_AUTHORITY_DB_PASSWORD"
create_domain bizatlas_v2_planning_write_acceptance planning "$ACCEPTANCE_PLANNING_DB_PASSWORD"
create_domain bizatlas_v2_production_write_acceptance production "$ACCEPTANCE_PRODUCTION_DB_PASSWORD"
create_domain bizatlas_v2_assistant_history_write_acceptance assistant "$ACCEPTANCE_ASSISTANT_DB_PASSWORD"
create_domain bizatlas_v2_reconciliation_acceptance reconciliation "$ACCEPTANCE_RECONCILIATION_DB_PASSWORD"
create_domain bizatlas_v2_keycloak keycloak "$ACCEPTANCE_KEYCLOAK_DB_PASSWORD"
create_domain bizatlas_v2_xxl_job xxl_job "$ACCEPTANCE_XXL_DB_PASSWORD"
