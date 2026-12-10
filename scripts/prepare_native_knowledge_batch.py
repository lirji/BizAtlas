"""Build a V2 exploration batch candidate from two adjacent repository releases.

This command only reads checked-in knowledge inputs and emits candidate JSON.
The digest binds the exact output bytes for subsequent approval and delivery.
"""

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

from jsonschema.exceptions import ValidationError

from verify_knowledge import (DATA, ROOT, load_seed, package_content, read, ref, release_plans,
                              require, validators, verify_design)


SCHEMA_VERSION = 1
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
MAX_IMAGE_BYTES = 8 * 1024 * 1024
MEDIA_ID = re.compile(r"[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")


def new_entries(before, after, label):
    """同一精确标识保持原件不变，差量仅携带新标识。"""
    for key, value in before.items():
        if key in after:
            require(value == after[key], f"{label} {key} changed without a new version")
    return {key: value for key, value in after.items() if key not in before}


def taxonomy(catalog):
    terms = {}

    def add(dimension, code, label, definition, **extras):
        term = dict(dimension=dimension, code=code, label=label, definition=definition, **extras)
        key = dimension, code
        require(key not in terms or terms[key] == term, f"conflicting taxonomy term {dimension}/{code}")
        terms[key] = term

    for topic, entry in catalog["topics"].items():
        add("topic", topic, entry["title"], entry["scope"])
        for domain, root in entry["domains"].items():
            # 同一领域可出现在不同专题，词表按既有规则沿用首次登记的定义。
            if ("domain", domain) not in terms:
                add("domain", domain, root["title"], root["definition"])
    for dimension, codes in catalog["classification"].items():
        for code in codes:
            # 已有分面展示名由权威库沿稳定编码继承，新编码无展示名时使用编码。
            add(dimension, code, code, "")
    for term in read(ROOT / "backend/src/main/resources/terms.json"):
        add("term", term["code"], term["label"], term["definition"],
            domain=term["domain"], aliases=term["aliases"])
    return {"version": catalog["version"], "terms": list(terms.values())}


def packages(plan, check):
    entries = {}
    for filename in plan["packages"]:
        package = read(DATA / "packages" / filename)
        check.validate(package)
        exact = ref(package)
        require(exact not in entries, f"duplicate package {exact}")
        entries[exact] = package
    return entries


def media_associations(sequence, design):
    associations = []
    for exact, article in design.get("reading", {}).items():
        illustration = article["example"].get("illustration")
        if not illustration:
            continue
        require((illustration["provenance"], illustration["reuse"]) == ("ORIGINAL", "AUTHORIZED_RESEARCH"),
                f"{exact}: media must be original and authorized for research")
        asset_id = illustration["assetId"]
        require(MEDIA_ID.fullmatch(asset_id), f"{exact}: invalid media identity")
        path = DATA / "illustrations" / f"{asset_id}.png"
        require(not path.is_symlink(), f"{asset_id}: expected a registered original PNG")
        with path.open("rb") as image:
            payload = image.read(MAX_IMAGE_BYTES + 1)
        require(len(payload) <= MAX_IMAGE_BYTES and payload.startswith(PNG_SIGNATURE),
                f"{asset_id}: expected a bounded PNG")
        identity, version = exact.rsplit("@", 1)
        associations.append(dict(sequence=sequence, knowledgeId=identity, version=int(version),
                                 assetId=asset_id, sha256=hashlib.sha256(payload).hexdigest()))
    return associations


def prepare(sequence):
    plans = release_plans()
    if sequence is None:
        sequence = len(plans)
    require(2 <= sequence <= len(plans), f"release R{sequence} has no adjacent repository baseline")
    base, candidate = plans[sequence - 2:sequence]
    checks = validators()
    base_sources, base_cards, base_relations = load_seed(checks, base)
    sources, cards, relations = load_seed(checks, candidate)
    verify_design(candidate, cards)

    base_catalog, catalog = (read(DATA / plan["catalog"]) for plan in (base, candidate))
    base_design, design = ({key: read(DATA / path) for key, path in plan.get("design", {}).items()}
                           for plan in (base, candidate))
    base_packs, all_packs = (packages(plan, checks["knowledge-package.schema.json"]) for plan in (base, candidate))
    changed_packs = new_entries(base_packs, all_packs, "package")
    if changed_packs:
        _, archive_cards, archive_relations = load_seed(checks, candidate, archive=True)
        # 新包依赖可引用历史包，关系闭包须按依赖包自身的词表快照复核。
        pending = list(changed_packs)
        visited = set()
        needed_scopes = set()
        while pending:
            exact = pending.pop()
            if exact not in visited:
                require(exact in all_packs, f"missing package dependency {exact}")
                visited.add(exact)
                package = all_packs[exact]
                needed_scopes.add(package["taxonomyVersion"])
                pending.extend(package["dependsOn"])

        relation_scopes = {base_catalog["version"]: base_relations, catalog["version"]: relations}
        for plan in reversed(plans[:sequence]):
            if needed_scopes <= relation_scopes.keys():
                break
            version = read(DATA / plan["catalog"])["version"]
            if version in needed_scopes and version not in relation_scopes:
                _, _, relation_scopes[version] = load_seed(checks, plan)
        require(needed_scopes <= relation_scopes.keys(), "unknown taxonomy in package dependencies")
        for exact in changed_packs:
            package_content(exact, all_packs, archive_cards, archive_relations, sources, edge_scope=relation_scopes)

    require(base_sources.keys() <= sources.keys(), "a registered source disappeared from the candidate registry")
    changed_sources = new_entries(base_sources, sources, "source")
    active_identities = {card["id"] for card in cards.values()}
    require(all(card["id"] in active_identities for card in base_cards.values()),
            "a knowledge identity disappeared from the candidate")
    changed_cards = new_entries(base_cards, cards, "knowledge card")
    changed_relations = new_entries(base_relations, relations, "relation")
    base_media = media_associations(sequence - 1, base_design)
    candidate_media = media_associations(sequence, design)

    card_entries = []
    for exact, card in changed_cards.items():
        # 变体继承需要运行期验证权限与精确关系，结构化样例沿设计集合保留。
        entry = {"ref": exact, "card": card, "body": card["body"]}
        if exact in design.get("structured", {}):
            entry["structured"] = design["structured"][exact]
        card_entries.append(entry)

    manifest = {
        "schemaVersion": SCHEMA_VERSION,
        "candidateRelease": sequence,
        "baseRelease": sequence - 1,
        "taxonomy": taxonomy(catalog) if catalog["version"] != base_catalog["version"] else None,
        "cards": card_entries,
        "sources": changed_sources,
        "relations": list(changed_relations.values()),
        "packages": list(changed_packs.values()),
        "catalog": catalog,
        "design": design,
        "media": candidate_media,
    }
    summary = {
        "cards": len(card_entries),
        "sources": len(changed_sources),
        "relations": len(changed_relations),
        "packages": len(changed_packs),
        "replacedCards": len(base_cards.keys() - cards.keys()),
        "relationsWithInactiveEndpoints": len(base_relations.keys() - relations.keys()),
        "mediaAssociations": len(candidate_media),
        "newMediaObjects": len({record["sha256"] for record in candidate_media}
                               - {record["sha256"] for record in base_media}),
    }
    return manifest, summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release", nargs="?", type=int, help="candidate sequence, defaults to the newest repository release")
    parser.add_argument("--output", type=Path, help="write candidate JSON to a new file instead of stdout")
    args = parser.parse_args()
    try:
        manifest, summary = prepare(args.release)
        # 保留正文展示字段顺序和原始证据顺序，摘要绑定实际交付字节。
        encoded = (json.dumps(manifest, ensure_ascii=False, separators=(",", ":"), allow_nan=False) + "\n").encode()
        if args.output:
            with args.output.open("xb") as target:
                target.write(encoded)
        else:
            sys.stdout.buffer.write(encoded)
        print(json.dumps({"sha256": hashlib.sha256(encoded).hexdigest(), **summary}, ensure_ascii=False),
              file=sys.stderr)
    except ValidationError as failure:
        parser.exit(2, f"{failure.json_path}: {failure.message}\n")
    except (KeyError, OSError, ValueError) as failure:
        parser.exit(2, f"{failure}\n")


if __name__ == "__main__":
    main()
