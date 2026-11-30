"""Compare MySQL ngram stopword policies on the released corpus without modifying indexes."""
import concurrent.futures
import subprocess
import time
import uuid

from verify_mvp import LocalMysql
from probe_mysql import MysqlProbe, literal

ASSESSMENT = {
    "店铺资质审核": "cap.shop.qualification",
    "商品新增编辑": "ux.product.editor",
    "订单异常与补偿": "ux.order.exception-queue",
    "优惠券活动配置": "ux.coupon.campaign-editor",
    "售后受理与验收": "ux.aftersale.case-detail",
    "商品 SKU": "ux.product.editor",
    "Webhook": "cap.integration.delivery",
    "SKU": "model.product.sku",
    "CPS": None,
}
DDL = """
CREATE TABLE search_compare (
  id VARCHAR(191) NOT NULL COMMENT '真实卡片 ID',
  title VARCHAR(240) NOT NULL COMMENT '真实标题',
  body MEDIUMTEXT NOT NULL COMMENT '真实搜索文本',
  PRIMARY KEY (id),
  FULLTEXT KEY ft_compare (title,body) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='现有发行语料的独立全文检索对照样本'
"""


def searches(db, table, identity, body, joins=""):
    results = {}
    for query in ASSESSMENT:
        score = f"MATCH(s.title,s.{body}) AGAINST({literal(query)} IN NATURAL LANGUAGE MODE)"
        rows = db.rows(f"SELECT JSON_ARRAY({identity},{score}) FROM {table} s {joins} WHERE {score}>0 "
                       f"ORDER BY {score} DESC,{identity} LIMIT 10")
        results[query] = [key for key, _ in rows]
    return results


def isolated(mode, corpus):
    name = "bizatlas-search-" + uuid.uuid4().hex[:10]
    subprocess.run(
        ["docker", "run", "-d", "--rm", "--name", name, "--network", "none",
         "--tmpfs", "/var/lib/mysql:rw,size=768m", "-e", "MYSQL_ALLOW_EMPTY_PASSWORD=yes",
         "-e", "MYSQL_DATABASE=bizatlas_probe", "mysql:8.4.11", "--default-time-zone=+00:00",
         "--ngram-token-size=2", "--innodb-buffer-pool-size=64M", f"--innodb-ft-enable-stopword={mode}"],
        check=True, capture_output=True,
    )
    db = MysqlProbe(name)
    try:
        deadline = time.monotonic() + 40
        while True:
            try:
                db.query("SELECT 1")
                break
            except subprocess.CalledProcessError:
                if time.monotonic() > deadline:
                    raise
                time.sleep(1)
        db.query(DDL + ";")
        db.query("INSERT INTO search_compare(id,title,body) VALUES " +
                 ",".join("(" + ",".join(map(literal, row)) + ")" for row in corpus))
        return searches(db, "search_compare", "s.id", "body")
    finally:
        subprocess.run(["docker", "stop", name], check=False, capture_output=True)


def main():
    local = LocalMysql()
    variables = local.rows(
        "SELECT JSON_ARRAY(@@version,@@ngram_token_size,@@global.innodb_ft_enable_stopword,"
        "@@session.innodb_ft_enable_stopword,@@global.time_zone,@@session.time_zone)"
    )[0]
    assert variables == ["8.4.11", 2, 1, 1, "+00:00", "+00:00"], variables
    assert "WITH PARSER `ngram`" in local.query("SHOW CREATE TABLE search_document")
    joins = "JOIN knowledge_version v ON v.id=s.version_id JOIN knowledge_item k ON k.id=v.item_id"
    corpus = local.rows(f"SELECT JSON_ARRAY(k.stable_id,s.title,s.search_text) FROM search_document s {joins} ORDER BY k.stable_id")
    runtime = searches(local, "search_document", "k.stable_id", "search_text", joins)
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as threads:
        on_task = threads.submit(isolated, "ON", corpus)
        off_task = threads.submit(isolated, "OFF", corpus)
        on, off = on_task.result(), off_task.result()
    # 重建对照索引与现有索引都使用同一份真实语料，核对实际运行的索引策略。
    assert runtime == on, (runtime, on)
    print(f"Runtime MySQL {variables[0]} / ngram {variables[1]} / stopword ON / UTC / {len(corpus)} indexed cards")
    for q, expected in ASSESSMENT.items():
        def ranking(values):
            return str(values.index(expected) + 1) if expected in values else ("—" if expected else f"{len(values)} hits")
        print(f"{q}: ON {ranking(on[q])}, OFF {ranking(off[q])}")
    assert all(expected in runtime[q] for q, expected in ASSESSMENT.items() if q != "Webhook" and expected)
    differences = [q for q in ASSESSMENT if on[q] != off[q]]
    print("ON/OFF top-ten differences:", ", ".join(differences) if differences else "none")
    print("PASS: live full-text index and isolated ON policy match for the query assessment")


if __name__ == "__main__":
    main()
