"""复用 V2 原生发行准备工具，验证隔离的 R83 知识候选。"""

import argparse
import hashlib
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory

from jsonschema.exceptions import ValidationError

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "scripts"))
import prepare_native_knowledge_batch as native
import verify_knowledge as verify

BASE_RELEASE = 82
CANDIDATE_RELEASE = 83
BASE_DIGEST = "d5029cd1090e4cbfdd8d8deddb8c2fa9375821a49935cc99a9d3d4a55a8c0da3"
PROJECT = "project-milestone-dependencies"
SEARCH = "discovery-zero-result-triage"
PROJECT_PACK = "module.project-delivery-dependencies.json"
SEARCH_PACK = "module.search-operations-v2.json"


def encode(manifest):
    """采用原生制品的编码，校验摘要时包含末行换行。"""
    return (json.dumps(manifest, ensure_ascii=False, separators=(",", ":"), allow_nan=False) + "\n").encode()


def add_new_records(existing, *additions):
    for records in additions:
        verify.require(not (existing.keys() & records.keys()), "候选试算发现重复的来源或原型标识")
        existing.update(records)
    return existing


def stage(data, target, plans):
    """在临时目录装配词表和设计快照，保留 R82 及更早的原始资料。"""
    base = plans[-1]
    project = data / "drafts" / PROJECT
    search = data / "drafts" / SEARCH
    project_registration = verify.read(project / "registration.json")
    search_registration = verify.read(search / "registration.json")
    verify.require((project_registration["baseRelease"], project_registration["candidateRelease"])
                   == (BASE_RELEASE, CANDIDATE_RELEASE), "项目候选依赖版本变化")
    catalog = verify.read(data / base["catalog"])
    catalog["version"] = f"seed-{CANDIDATE_RELEASE}"
    project_topic = catalog["topics"][project_registration["topic"]]
    domain = project_registration["domain"]
    domain_key = domain.pop("key")
    verify.require(domain_key not in project_topic["domains"], "项目候选的领域标识与 R82 重复")
    project_topic["domains"][domain_key] = domain
    project_topic["moduleGroups"].append({"title": domain["title"], "modules": [project_registration["module"]]})
    search_module = next(module for group in catalog["topics"]["discovery"]["moduleGroups"]
                         for module in group["modules"] if module["key"] == search_registration["module"])
    search_batch = verify.read(search / "batch.json")
    search_module["refs"].extend(map(verify.ref, search_batch["cards"]))
    search_module["researchPack"] = verify.ref(verify.read(search / SEARCH_PACK))

    menus = verify.read(data / base["design"]["menus"])
    old_menu = search_registration["supersededMenu"]
    verify.require(sum(verify.ref(menu) == old_menu for menu in menus) == 1, "原搜索岗位菜单缺失")
    menus = [search_registration["menu"] if verify.ref(menu) == old_menu else menu for menu in menus]
    menus.extend(project_registration["menus"])
    structured = add_new_records(verify.read(data / base["design"]["structured"]),
                                 project_registration["structured"], search_registration["structured"])
    sources = add_new_records(verify.read(data / base["sources"]),
                              project_registration["sources"], verify.read(search / "sources.json"))

    plan = dict(base, sequence=CANDIDATE_RELEASE, catalog="catalogs/seed-83.json", sources="sources/registry-83.json",
                batches=[*base["batches"], PROJECT, SEARCH], packages=[*base["packages"], PROJECT_PACK, SEARCH_PACK],
                design=dict(base["design"], menus="product-design/menus-seed-83.json",
                            structured="product-design/structured-seed-83.json"))
    snapshots = {
        "releases.json": [*plans, plan], plan["catalog"]: catalog, plan["sources"]: sources,
        plan["design"]["menus"]: menus, plan["design"]["structured"]: structured,
    }
    # 历史输入只读复用，新增快照写到临时目录。
    changed_folders = {"catalogs", "sources", "product-design", "packages"}
    for path in data.iterdir():
        destination = target / path.name
        if path.name in changed_folders:
            destination.mkdir()
            for child in path.iterdir():
                (destination / child.name).symlink_to(child)
        elif path.name != "releases.json":
            destination.symlink_to(path, target_is_directory=path.is_dir())
    (target / PROJECT).symlink_to(project, target_is_directory=True)
    (target / SEARCH).symlink_to(search, target_is_directory=True)
    (target / "packages" / PROJECT_PACK).symlink_to(project / PROJECT_PACK)
    (target / "packages" / SEARCH_PACK).symlink_to(search / SEARCH_PACK)
    for path, value in snapshots.items():
        with (target / path).open("xb") as stream:
            stream.write(encode(value))
    return plan


def compare_release(target, base_sources, base_cards, base_edges, sources, cards, edges):
    """复核 R82 内容原样继承及 R83 新增引用都在有效选集中。"""
    for label, old, current in (("来源", base_sources, sources), ("卡片", base_cards, cards), ("关系", base_edges, edges)):
        verify.require(all(current.get(key) == value for key, value in old.items()), f"R83 覆写了 R82 {label}")
    for folder in (PROJECT, SEARCH):
        batch = verify.read(target / folder / "batch.json")
        new_refs = {verify.ref(card) for card in batch["cards"]}
        expected_edges = {verify.ref(edge) for edge in batch["relations"]}
        verify.require(new_refs <= cards.keys() and not new_refs.intersection(base_cards), f"{folder} 卡片标识冲突")
        verify.require(expected_edges <= edges.keys() and not expected_edges.intersection(base_edges),
                       f"{folder} 关系端点版本无效或标识冲突")
    # 原生包写入使用当前清单中的有效关系，不接受只存在于历史归档中的精确边。
    for filename in (PROJECT_PACK, SEARCH_PACK):
        package = verify.read(target / "packages" / filename)
        verify.require(set(package["relations"]) <= edges.keys(), f"{verify.ref(package)} 引用了未激活关系")


def prepare(output):
    """逐项验证有效引用与历史保留，输出可提交审核的候选字节。"""
    data = verify.DATA
    plans = verify.release_plans()
    verify.require(plans[-1]["sequence"] == BASE_RELEASE, "R83 候选要求 R82 仓库基线")
    base_manifest, _ = native.prepare(BASE_RELEASE)
    verify.require(hashlib.sha256(encode(base_manifest)).hexdigest() == BASE_DIGEST,
                   "R82 装配结果与已复核候选摘要不同")
    checks = verify.validators()
    base_sources, base_cards, base_edges = verify.load_seed(checks, plans[-1])
    with TemporaryDirectory(prefix="bizatlas-r83-candidate-") as temporary:
        target = Path(temporary)
        plan = stage(data, target, plans)
        verify.DATA = native.DATA = target
        try:
            sources, cards, edges = verify.load_seed(checks, plan)
            compare_release(target, base_sources, base_cards, base_edges, sources, cards, edges)
            manifest, summary = native.prepare(CANDIDATE_RELEASE)
        finally:
            verify.DATA = native.DATA = data
    artifacts = encode(manifest)
    if output:
        with output.open("xb") as stream:
            stream.write(artifacts)
    print(json.dumps({"baseSha256": BASE_DIGEST, "candidateSha256": hashlib.sha256(artifacts).hexdigest(),
                      "effectiveCards": len(cards), "effectiveRelations": len(edges), "effectiveSources": len(sources),
                      "candidateBytes": len(artifacts),
                      **summary}, ensure_ascii=False, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="写出候选至尚不存在的文件")
    try:
        prepare(parser.parse_args().output)
    except (KeyError, OSError, StopIteration, ValueError, ValidationError) as error:
        parser.exit(2, f"{error}\n")


if __name__ == "__main__":
    main()
