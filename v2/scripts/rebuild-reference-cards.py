"""Install an exact reference release's private full-text baseline in Elasticsearch."""

import argparse
import base64
import hashlib
from importlib import import_module
import json
import os
import re
import secrets
import sys
from time import monotonic
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from reference_elasticsearch import Elasticsearch, NoRedirect


INDEX_DEFINITION = Path(__file__).resolve().parents[1] / "elasticsearch" / "knowledge-publication-index.json"
CARD_ID = re.compile(r"[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+")
PAGE_SIZE = 20
MAX_PAGE_BYTES = 8 * 1024 * 1024
MAX_RELEASE_BYTES = 64 * 1024 * 1024


class Authority:
    def __init__(self, origin, sequence, token=None):
        parsed = urlsplit(origin)
        if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
                or parsed.username or parsed.password or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
            raise ValueError("全文回填只从已配置的本机权威读取")
        self.url = f"{origin.rstrip('/')}/api/v2/knowledge/reference/releases/{sequence}/search-documents"
        self.sequence = sequence
        self.token = token if token is not None else os.environ["BIZATLAS_V2_SEARCH_REBUILD_BEARER"]
        self.opener = build_opener(ProxyHandler({}), NoRedirect())

    def page(self, after=None, epoch=None):
        query = {}
        if epoch is not None:
            query["policyEpoch"] = epoch
        if after is not None:
            query["after"] = after
        url = self.url + ("?" + urlencode(query) if query else "")
        token = self.token() if callable(self.token) else self.token
        try:
            with self.opener.open(Request(url, headers={"Authorization": "Bearer " + token}), timeout=12) as reply:
                raw = reply.read(MAX_PAGE_BYTES + 1)
        except HTTPError as error:
            with error:
                raise RuntimeError(f"权威分页失败，未确认新的全文基线 HTTP {error.code}") from None
        if len(raw) > MAX_PAGE_BYTES:
            raise RuntimeError("权威分页超出单页读取预算")
        page = json.loads(raw)
        revision = page["policyEpoch"]
        documents = page["documents"]
        if (page["sequence"] != self.sequence or type(revision) is not int or revision < 1
                or epoch is not None and revision != epoch or not isinstance(documents, list) or len(documents) > PAGE_SIZE):
            raise RuntimeError("权威分页发行、策略修订或大小不符合契约")
        return revision, documents, len(raw)


class DailyRebuildIdentity:
    """仅在已绑定日常项目的回环 Keycloak 续签全文维护令牌。"""

    def __init__(self, release, issuer, secret):
        self.release = release
        self.issuer = issuer
        self.opener = build_opener(ProxyHandler({}), NoRedirect())
        basic = base64.b64encode((release.DAILY_CLIENT + ":" + secret).encode("ascii")).decode("ascii")
        form = urlencode({"grant_type": "client_credentials", "scope": release.DAILY_SCOPE}).encode("ascii")
        self.request = Request(issuer + "/protocol/openid-connect/token", method="POST", data=form,
                               headers={"Authorization": "Basic " + basic,
                                        "Content-Type": "application/x-www-form-urlencoded"})
        self.token = ""
        self.refresh_at = 0

    def __call__(self):
        now = monotonic()
        if now >= self.refresh_at:
            try:
                with self.opener.open(self.request, timeout=8) as response:
                    raw = response.read(16 * 1024 + 1)
            except HTTPError as error:
                error.close()
                raise RuntimeError(f"日常全文凭据续签失败 HTTP {error.code}") from None
            if len(raw) > 16 * 1024:
                raise RuntimeError("日常全文凭据回执超出预算")
            grant = json.loads(raw)
            claims = self.release.daily_token_claims(grant["access_token"], self.issuer)
            expected = {self.release.DAILY_SCOPE}
            lifetime = grant["expires_in"]
            if (str(grant.get("token_type", "")).lower() != "bearer" or type(lifetime) is not int
                    or not 30 <= lifetime <= 3600 or claims.get("azp") != self.release.DAILY_CLIENT
                    or set(claims.get("scope", "").split()) != expected
                    or set(grant.get("scope", "").split()) != expected):
                raise RuntimeError("日常全文凭据未限定独立客户端及要求用途")
            self.token = grant["access_token"]
            self.refresh_at = now + lifetime - 20
        return self.token


def source_documents(authority, expected):
    result = {}
    epoch, after, total_bytes = None, None, 0
    while True:
        epoch, rows, size = authority.page(after, epoch)
        total_bytes += size
        if total_bytes > MAX_RELEASE_BYTES or len(result) + len(rows) > expected:
            raise RuntimeError("权威全文基线超出约定文档数量或读取预算")
        if not rows:
            break
        for row in rows:
            key, version = row["knowledgeId"], row["version"]
            if (len(key) > 191 or not CARD_ID.fullmatch(key) or after is not None and key <= after
                    or type(version) is not int or not 1 <= version <= 0xFFFF_FFFF
                    or not re.fullmatch(r"[a-f0-9]{64}", row["inputSha256"]) or not isinstance(row["title"], str)
                    or not isinstance(row["indexedText"], str) or len(row["indexedText"]) > 65536 or type(row["truncated"]) is not bool):
                raise RuntimeError("权威全文基线出现重复、顺序错误或无效引用")
            after = key
            document_id = f"{authority.sequence}~{key}~{version}"
            result[document_id] = {"workspace": "reference", "sequence": authority.sequence, "policyEpoch": epoch,
                                   **{field: row[field] for field in ("knowledgeId", "version", "inputSha256", "title", "indexedText", "truncated")}}
    if len(result) != expected:
        raise RuntimeError("权威全文基线数量与精确发行登记不一致")
    return epoch, after, result


def install_documents(engine, index, documents):
    definition = json.loads(INDEX_DEFINITION.read_bytes())
    definition["settings"] = {"number_of_shards": 1, "number_of_replicas": 0}
    engine.send("PUT", f"/{index}", definition)
    ids = list(documents)
    for start in range(0, len(ids), PAGE_SIZE):
        batch = ids[start:start + PAGE_SIZE]
        parts = []
        for key in batch:
            parts.extend(({"create": {"_id": key}}, documents[key]))
        payload = "".join(json.dumps(part, ensure_ascii=False) + "\n" for part in parts).encode()
        receipt = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
        if receipt.get("errors") or len(receipt["items"]) != len(batch):
            raise RuntimeError("索引批次写入未得到逐条确认")
    engine.send("PUT", f"/{index}/_block/write")
    engine.send("POST", f"/{index}/_refresh")
    return verify_documents(engine, index, documents)


def verify_documents(engine, index, documents):
    """按输入顺序逐条回读完整文档，以同样的规则校验已安装候选。"""
    ids = list(documents)
    digest = hashlib.sha256()
    for start in range(0, len(ids), PAGE_SIZE):
        batch = ids[start:start + PAGE_SIZE]
        readback = engine.send("POST", f"/{index}/_mget", {"ids": batch})["docs"]
        if len(readback) != len(batch):
            raise RuntimeError("索引全文回读条数不一致")
        for key, stored in zip(batch, readback, strict=True):
            if stored.get("_id") != key or stored.get("_source") != documents[key]:
                raise RuntimeError("索引全文或精确引用与权威输入不一致")
            digest.update(json.dumps(stored["_source"], sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode() + b"\n")
    if engine.send("GET", f"/{index}/_count")["count"] != len(ids):
        raise RuntimeError("索引全文对账条数不一致")
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    if sys.version_info < (3, 11):
        parser.error("索引重建需要 Python 3.11 或更新版本")
    parser.add_argument("--authority", required=True)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--sequence", required=True, type=int)
    parser.add_argument("--expected", required=True, type=int)
    parser.add_argument("--compose-project", help="指定独立 Linux 验收项目")
    parser.add_argument("--env-file", type=Path, help="专用 Compose 环境文件")
    parser.add_argument("--fixture-config", type=Path, help="私有角色配置，由当前 Keycloak 换发短期令牌")
    parser.add_argument("--daily-project", help="在已登记且处于受控窗口的日常项目内安装 R81 全文")
    parser.add_argument("--keycloak", help="日常目标 Keycloak 回环地址")
    parser.add_argument("--rebuild-secret-file", type=Path, help="日常独立全文维护客户端的私有凭据文件")
    args = parser.parse_args()
    if (not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,23}", args.namespace) or not 1 <= args.sequence < 1_000_000_000
            or not 1 <= args.expected <= 50_000):
        parser.error("需要隔离索引空间、已导入的 V1 精确发行及验收数量")
    fixture_inputs = (args.compose_project, args.env_file, args.fixture_config)
    token = None
    project = None
    release = import_module("verify-reference-release")
    if (args.namespace == release.DAILY_NAMESPACE) != bool(args.daily_project):
        parser.error("daily 全文须显式绑定到日常项目")
    if args.daily_project:
        if any(fixture_inputs) or args.sequence != release.DAILY_RELEASE or not (args.keycloak and args.rebuild_secret_file):
            parser.error("日常全文需要 R81、目标 Keycloak 及独立维护账户")
        project = release.ReferenceProject(args.daily_project, daily=True)
        project.require_rebuild_window(args.origin, args.authority)
        issuer = project.installed_issuer("authority", args.keycloak)
        secret = release.private_credential(args.rebuild_secret_file, r"[A-Za-z0-9_-]{24,128}", "全文维护凭据")
        token = DailyRebuildIdentity(release, issuer, secret)
    elif args.keycloak or args.rebuild_secret_file:
        parser.error("日常维护凭据应与日常项目一起使用")
    if any(fixture_inputs):
        if not all(fixture_inputs) or args.namespace != "acceptance":
            parser.error("Linux 预演需提供专用项目、环境、身份配置及 acceptance 索引空间")
        governance = import_module("verify-rehearsal-governance")
        topology = governance.Topology(args.compose_project, args.env_file)
        config = governance.load_config(args.fixture_config)
        topology.check_port("authority", 18814, args.authority)
        topology.check_port("elasticsearch", 9200, args.origin)
        topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + governance.REALM))
        token = governance.login(config, "projection")
    alias = f"bizatlas-v2-reference-sandbox-{args.namespace}-r{args.sequence}"
    index = f"{alias}-{secrets.token_hex(6)}"
    engine = Elasticsearch(args.origin)
    authority = Authority(args.authority, args.sequence, token)
    previous = engine.send("GET", f"/_alias/{alias}", missing=True)
    epoch, last_key, documents = source_documents(authority, args.expected)
    digest = install_documents(engine, index, documents)
    if authority.page(last_key, epoch)[1]:
        raise RuntimeError("发现未安装的权威全文条目")
    actions = [{"remove": {"index": active, "alias": alias, "must_exist": True}} for active in previous]
    # 写阻断已建立，唯一写入目标标记用于阻止并发首次安装形成多目标别名。
    actions.append({"add": {"index": index, "alias": alias, "is_write_index": True}})
    if project:
        project.require_rebuild_window(args.origin, args.authority)
    receipt = engine.send("POST", "/_aliases", {"actions": actions})
    if not receipt.get("acknowledged") or receipt.get("errors"):
        raise RuntimeError("索引未确认全文别名切换")
    if project:
        live = engine.send("GET", f"/_alias/{alias}")
        if set(live) != {index} or engine.send("GET", f"/{alias}/_count")["count"] != len(documents):
            raise RuntimeError("日常全文别名回读与已对账的索引不符")
    print(json.dumps({"alias": alias, "index": index, "sequence": args.sequence, "documents": len(documents),
                      "policyEpoch": epoch, "contentSha256": digest, "previousIndices": sorted(previous)}))


if __name__ == "__main__":
    main()
