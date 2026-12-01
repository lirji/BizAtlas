"""Inventory exact release evidence and reproduce source coverage without reading private data."""

import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit, urlunsplit
from urllib.request import Request, urlopen
import json

from verify_knowledge import DATA, load_seed, read, ref, release_plans, validators


INDEX = DATA / "sources/research-index.json"
DIMENSIONS = ("domestic", "international", "open-source", "help", "rule", "api", "product", "operations",
              "commercial", "engineering", "research", "visual", "real-case", "implementation")
LABELS = ("国内", "海外", "开源", "帮助", "规则", "API", "产品", "运营", "经营", "研发", "研究", "视觉", "案例", "实现")


def canonical(url):
    p = urlsplit(url)
    return urlunsplit((p.scheme, p.netloc.lower(), p.path.rstrip("/"), p.query, ""))


def index_for(sources):
    index = read(INDEX)["registered"]
    if missing := sources.keys() - index.keys():
        raise ValueError("来源研究目录缺少登记 " + ", ".join(sorted(missing)))
    return {key: index[key] for key in sources}


def probe(url):
    # 状态只说明网络响应。跳转、身份校验或脚本壳均由后续原文复核确定。
    request = Request(url, headers={"User-Agent": "BizAtlas-Source-Audit/1.0", "Accept": "text/html,application/json"})
    try:
        with urlopen(request, timeout=9) as response:
            final = response.geturl()
            return {"status": "RESPONDED" if canonical(final) == canonical(url) else "REDIRECTED",
                    "http": response.status, "finalUrl": final}
    except HTTPError as error:
        with error:
            status = {401: "RESTRICTED", 403: "RESTRICTED", 404: "MISSING", 410: "MISSING", 429: "RATE_LIMITED"}
            return {"status": status.get(error.code, "HTTP_ERROR"), "http": error.code}
    except (TimeoutError, URLError, OSError) as error:
        detail = getattr(error, "reason", error)
        return {"status": "UNCONFIRMED", "errorType": type(detail).__name__}


def probe_registry(sources):
    urls = sorted({canonical(source["url"]) for source in sources.values()})
    with ThreadPoolExecutor(max_workers=6) as pool:
        results = dict(zip(urls, pool.map(probe, urls)))
    return {"checkedAt": datetime.now(timezone.utc).isoformat(), "urls": results}


def claims_by_source(cards, edges, sources):
    citations = {key: [] for key in sources}
    supported_by_card = defaultdict(set)
    e0_only = []
    for exact, card in cards.items():
        if all(a["level"] == "E0" for a in card["claims"]):
            e0_only.append(exact)
        for claim in card["claims"]:
            for evidence in claim.get("evidence", []):
                citations[evidence["source"]].append({"card": exact, "id": claim["id"], "kind": claim["kind"],
                    "level": claim["level"], "text": claim["text"], "locator": evidence["locator"], "stance": evidence["stance"]})
                if evidence["stance"] == "SUPPORTS" and claim["level"] in {"E1", "E2"}:
                    supported_by_card[exact].add(evidence["source"])
    for exact, edge in edges.items():
        for evidence in edge.get("evidence", []):
            citations[evidence["source"]].append({"relation": exact, "kind": edge["type"], "level": edge["evidenceLevel"],
                "text": edge["reason"], "locator": evidence["locator"], "stance": evidence["stance"]})
    return citations, supported_by_card, e0_only


def summarize(refs, supporting, sources, index):
    identifiers = sorted({key for exact in refs for key in supporting.get(exact, ())})
    by_dimension = {dim: set() for dim in DIMENSIONS}
    products = set()
    for key in identifiers:
        item = index[key]
        products.add(item["product"])
        product = item["product"]
        locator = canonical(sources[key]["url"])
        count_by_product = {"domestic", "international", "open-source"}
        for dim in item["dimensions"]:
            by_dimension[dim].add(product if dim in count_by_product else locator)
    return {"cards": len(refs), "supportedCards": sum(bool(supporting.get(exact)) for exact in refs),
            "sourceIds": identifiers, "products": sorted(products),
            "coverage": {dim: len(by_dimension[dim]) for dim in DIMENSIONS}}


def audit(plan, availability):
    sources, cards, edges = load_seed(validators(), plan)
    index = index_for(sources)
    citations, supporting, e0_only = claims_by_source(cards, edges, sources)
    catalog = read(DATA / plan["catalog"])
    modules = {}
    topic_rows = {}
    domain_rows = {}
    primary = defaultdict(set)
    by_topic = defaultdict(set)
    for exact, card in cards.items():
        classification = card["classification"]
        primary[classification["domain"]].add(exact)
        by_topic[classification["topic"]].add(exact)
    for topic, data in catalog["topics"].items():
        topic_rows[topic] = {"title": data["title"], **summarize(by_topic[topic], supporting, sources, index)}
        for group in data["moduleGroups"]:
            for module in group["modules"]:
                refs = set(module["refs"])
                modules[module["key"]] = {"title": module["title"], "topic": topic,
                    **summarize(refs, supporting, sources, index)}
        for domain, data in data["domains"].items():
            domain_rows[domain] = {"title": data["title"], **summarize(primary[domain], supporting, sources, index)}
    packs = {}
    for path in plan["packages"]:
        item = read(DATA / "packages" / path)
        refs = {m["ref"] for m in item["members"]}
        packs[ref(item)] = {"title": item["title"], **summarize(refs, supporting, sources, index)}
    urls_by_publisher = defaultdict(set)
    supported_claims_by_publisher = defaultdict(set)
    used_by_evidence = set()
    for key, source in sources.items():
        url = canonical(source["url"])
        publisher = index[key]["publisherGroup"]
        urls_by_publisher[publisher].add(url)
        for item in citations[key]:
            if "card" in item and item["stance"] == "SUPPORTS" and item["level"] in {"E1", "E2"}:
                supported_claims_by_publisher[publisher].add((item["card"], item["id"]))
        if citations[key]:
            used_by_evidence.add(key)
    registered = {key: {**source, **index[key], "used": key in used_by_evidence, "citations": citations[key],
                       "accessProbe": availability.get("urls", {}).get(canonical(source["url"]))} for key, source in sources.items()}
    reading = read(DATA / plan["design"]["reading"]) if plan.get("design", {}).get("reading") else {}
    illustration = {exact: a["example"]["illustration"] for exact, a in reading.items() if "illustration" in a["example"]}
    return {"release": plan["sequence"], "cards": len(cards), "relations": len(edges),
            "e1Claims": sum(a["level"] == "E1" for c in cards.values() for a in c["claims"]),
            "e2Claims": sum(a["level"] == "E2" for c in cards.values() for a in c["claims"]),
            "supportedCards": len(supporting), "unsupportedCards": sorted(cards.keys() - supporting.keys()),
            "onlyE0Cards": sorted(e0_only), "registered": registered, "originalIllustrations": illustration,
            "probeTime": availability.get("checkedAt"), "duplicateUrls": {
                url: keys for url, keys in aliases(registered).items() if len(keys) > 1},
            "publisherConcentration": {key: {"uniqueUrls": len(urls), "supportedClaims": len(supported_claims_by_publisher[key])}
                                       for key, urls in sorted(urls_by_publisher.items(), key=lambda item: (-len(item[1]), item[0]))},
            "topics": topic_rows, "domains": domain_rows, "modules": modules, "packages": packs,
            "provenanceLimit": "现有发行没有逐卡创作者方式字段。E0 或缺少支持均不能推定为 AI 生成。"}


def aliases(registered):
    result = defaultdict(list)
    for key, entry in registered.items():
        result[canonical(entry["url"])].append(key)
    return result


def matrix(report):
    registered = report["registered"]
    unique = aliases(registered)
    probes = Counter((registered[keys[0]]["accessProbe"] or {}).get("status", "未探测") for keys in unique.values())
    gap = sum(not row["supportedCards"] for row in report["modules"].values())
    lines = [f"# 探索发行 {report['release']} · 来源覆盖审计", "",
             f"登记 {len(registered)} 条来源，对应 {len(unique)} 个去重 URL。"
             f"其中 {sum(entry['used'] for entry in registered.values())} 条登记被卡片陈述或关系直接引用。",
             f"共 {report['cards']} 张卡片和 {report['relations']} 条关系。"
             f"{report['supportedCards']} 张卡片有 E1/E2 支持，{len(report['unsupportedCards'])} 张没有。"
             f"E1 陈述 {report['e1Claims']} 条，E2 陈述 {report['e2Claims']} 条。",
             f"{len(report['modules'])} 个模块中，{gap} 个没有直接支持的卡片。",
             f"已登记原创图 {len(report['originalIllustrations'])} 张，与外部视觉证据独立统计。",
             report["provenanceLimit"], "", "## 探测及集中度", "",
             f"探测时间 {report['probeTime'] or '未运行'}。响应分布 " + "、".join(f"{name} {count}" for name, count in sorted(probes.items())) + "。",
             "HTTP 响应与跳转需人工核对文档内容。URL 别名见同发行 JSON 回执。", "",
             "| 出版者组 | 去重 URL | 支持的独立陈述 |", "| --- | ---: | ---: |"]
    for name, row in report["publisherConcentration"].items():
        lines.append(f"| {name} | {row['uniqueUrls']} | {row['supportedClaims']} |")
    lines += ["", "## 覆盖矩阵", "", "国内、海外及开源按不同研究产品计，其余列按不同直接支持来源 URL 计。"
              "同一来源可计入适用的研究职责。0 表示该发行没有对应的直接证据。"
              "研究目录的候选和未连到陈述的研究资料独立维护。", ""]
    for section, title in (("topics", "专题"), ("domains", "主归属领域"), ("modules", "系统模块"), ("packages", "研究包版本")):
        lines += [f"### {title}", "", "| 项目 | 有来源/全部 | " + " | ".join(LABELS) + " |",
                  "| --- | ---: | " + " | ".join(["---:"] * len(DIMENSIONS)) + " |"]
        for key, row in report[section].items():
            coverage = " | ".join(str(row["coverage"][dim]) for dim in DIMENSIONS)
            lines.append(f"| {row['title']} `{key}` | {row['supportedCards']}/{row['cards']} | {coverage} |")
        lines.append("")
    return "\n".join(lines)


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", required=True, type=int)
    parser.add_argument("--out", required=True, type=Path)
    probe_args = parser.add_mutually_exclusive_group()
    probe_args.add_argument("--probe", type=Path)
    probe_args.add_argument("--probe-file", type=Path)
    args = parser.parse_args()
    plan = next((p for p in release_plans() if p["sequence"] == args.release), None)
    if plan is None:
        parser.error("release not found")
    availability = read(args.probe_file) if args.probe_file else {}
    if args.probe:
        availability = probe_registry(read(DATA / plan["sources"]))
        write(args.probe, availability)
    report = audit(plan, availability)
    write(args.out.with_suffix(".json"), report)
    args.out.with_suffix(".md").write_text(matrix(report))
    print(f"PASS release {args.release}: {report['cards']} cards, {len(report['registered'])} sources, "
          f"{len(report['modules'])} modules, {len(report['packages'])} packages")


if __name__ == "__main__":
    main()
