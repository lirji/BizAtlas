"""Validate the Stage 05 knowledge files and import fixtures without product services."""

import argparse
import json
import re
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker
from referencing import Registry, Resource

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "knowledge-data"
FIXTURES = ROOT / "fixtures" / "import"
SCHEMAS = ROOT / "schemas"


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def unique_keys(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"Duplicate JSON key: {key}")
        result[key] = value
    return result


def invalid_number(value):
    raise ValueError(f"Invalid JSON number: {value}")


def read(path):
    text = path.read_text(encoding="utf-8")
    if path.suffix == ".md":
        fence = re.compile(r"^(~~~|\x60\x60\x60)json[ \t]*\r?\n(.*?)^\1[ \t]*$", re.M | re.S)
        matches = fence.findall(text)
        require(len(matches) == 1, f"{path}: expected exactly one JSON exchange block")
        text = matches[0][1]
    return json.loads(text, object_pairs_hook=unique_keys, parse_constant=invalid_number,
                      parse_float=invalid_number)


def ref(record):
    return f"{record['id']}@{record['version']}"


def resolve(edge, local):
    return {
        key: local.get(value.removeprefix("local:"), value)
        if key in {"source", "target"} and value.startswith("local:") else value
        for key, value in edge.items()
    }


def validators():
    schema_files = {path.name: read(path) for path in SCHEMAS.glob("*.schema.json")}
    registry = Registry().with_resources(
        (name, Resource.from_contents(schema)) for name, schema in schema_files.items()
    )
    for schema in schema_files.values():
        Draft202012Validator.check_schema(schema)
    return {
        name: Draft202012Validator(schema, registry=registry, format_checker=FormatChecker())
        for name, schema in schema_files.items()
    }


def validate_conditions(conditions, vocab, context):
    choices = {"domain": {d for topic in vocab["topics"].values() for d in topic["domains"]},
               **vocab["classification"], "bulkPolicy": {"partial", "atomic"},
               "grantsOperatingQualification": {True, False}}
    for key, values in conditions.items():
        require(key in choices, f"{context}: unknown condition key {key}")
        require(values == "ANY" or set(values) <= set(choices[key]), f"{context}: invalid condition value")


def validate_relationships(cards, edges, vocab):
    allowed_types = {
        "CONTAINS": ("CAPABILITY", "CAPABILITY"),
        "HAS_SCENARIO": ("CAPABILITY", "SCENARIO"),
        "REALIZED_BY": ("SCENARIO", "FUNCTION"),
        "GOVERNS": ("RULE", {"CAPABILITY", "SCENARIO", "FUNCTION"}),
        "REQUIRES": ({"CAPABILITY", "SCENARIO", "FUNCTION"}, {"CAPABILITY", "SCENARIO", "FUNCTION"}),
    }
    seen = set()
    parents, homes, scenarios, variants, hard = {}, {}, set(), {}, {}
    for name, edge in edges.items():
        a, b, kind = edge["source"], edge["target"], edge["type"]
        require(a != b and a in cards and b in cards, f"{name}: invalid endpoint")
        require(edge["state"] == "DRAFT" and edge["evidenceLevel"] == "E0", f"{name}: seed relationship must be DRAFT/E0")
        first, second = cards[a], cards[b]
        first_type, second_type = first["type"], second["type"]
        conditions = edge.get("conditions", {})
        validate_conditions(conditions, vocab, name)
        if edge.get("effectiveFrom") and edge.get("effectiveUntil"):
            require(edge["effectiveFrom"] < edge["effectiveUntil"], f"{name}: invalid effective interval")
        endpoints = tuple(sorted((a, b))) if kind in {"RELATED_TO", "CONFLICTS_WITH", "ALTERNATIVE_TO"} else (a, b)
        identity = (kind, endpoints, tuple(sorted((k, tuple(sorted(v)) if isinstance(v, list) else v) for k, v in conditions.items())))
        require(identity not in seen, f"{name}: duplicate relationship")
        seen.add(identity)
        if kind in allowed_types:
            a_type, b_type = allowed_types[kind]
            require(first_type in ({a_type} if isinstance(a_type, str) else a_type)
                    and second_type in ({b_type} if isinstance(b_type, str) else b_type), f"{name}: invalid relation direction")
        if kind == "CONTAINS":
            require(int(second["body"]["level"][1]) == int(first["body"]["level"][1]) + 1, f"{name}: non-adjacent tree levels")
            require(b not in parents and first["classification"]["domain"] == second["classification"]["domain"], f"{name}: invalid main parent")
            parents[b] = a
        if kind == "HAS_SCENARIO":
            scenarios.add(a)
            if edge["primary"]:
                require(b not in homes, f"{b}: multiple primary capabilities")
                homes[b] = a
        if kind == "VARIANT_OF":
            require(first_type == second_type and a not in variants, f"{name}: invalid base type or multiple bases")
            variants[a] = b
            if first_type == "CAPABILITY":
                levels = first["body"]["level"], second["body"]["level"]
                require(levels[0] == levels[1] or levels == ("L3", "L2"), f"{name}: incompatible capability levels")
            allowed = set(second["body"]) - {"level"}
            inherit = {p.rsplit("/", 1)[1] for p in edge["inherit"]}
            override = {p.rsplit("/", 1)[1] for p in edge["override"]}
            require((inherit | override) <= allowed and not inherit & override, f"{name}: invalid field allowlist")
            require(not inherit & set(first["body"]) and override <= set(first["body"]), f"{name}: inherited field must have a single value")
        if kind == "REQUIRES" and edge["strength"] == "HARD":
            hard.setdefault(a, []).append(b)
    for start, base in variants.items():
        require(base not in variants, f"{start}: chained variants are not supported")
    for start in hard:
        walk_hard(hard, start, set())
    for id, card in cards.items():
        if card["type"] == "CAPABILITY" and card["body"]["level"] != "L1":
            require(id in parents and id in scenarios, f"{id}: needs parent and representative scenario")
        if card["type"] == "SCENARIO":
            require(id in homes, f"{id}: scenario missing primary capability")
        needed = {"CAPABILITY": "outcome", "UX_PATTERN": "layout"}.get(card["type"])
        if needed and needed not in card["body"]:
            base = variants.get(id)
            require(base and needed in cards[base]["body"] and any(
                e["type"] == "VARIANT_OF" and e["source"] == id and f"/body/{needed}" in e["inherit"]
                for e in edges.values()), f"{id}: effective body missing {needed}")


def walk_hard(hard, node, visiting):
    # Seed assets use no conditional hard cycle. Future overlapping conditions require review.
    require(node not in visiting, f"{node}: hard dependency cycle requires review")
    for target in hard.get(node, []):
        walk_hard(hard, target, visiting | {node})


def release_plans():
    plans = read(DATA / "releases.json")
    require([plan["sequence"] for plan in plans] == list(range(1, len(plans) + 1)), "Explore release sequence must be contiguous")
    for before, after in zip(plans, plans[1:]):
        for kind in ("batches", "packages"):
            require(set(before[kind]) <= set(after[kind]), f"Release {after['sequence']} dropped {kind}")
    return plans


def load_seed(checks, plan=None, archive=False):
    plans = release_plans()
    plan = plans[-1] if plan is None else plan
    sources = read(DATA / plan["sources"])
    vocab = read(DATA / plan["catalog"])
    vocabularies = {v["version"]: v for v in (read(DATA / release["catalog"]) for release in plans
                                                   if release["sequence"] <= plan["sequence"])}
    for key, metadata in sources.items():
        require(metadata["url"].startswith("https://") and metadata["access"] == "PUBLIC"
                and metadata["reuse"] == "PARAPHRASE_LINK_ONLY", f"{key}: unsafe repository source policy")
    cards, edges = {}, {}
    domains = {domain for topic in vocab["topics"].values() for domain in topic["domains"]}
    for folder in plan["batches"]:
        file = DATA / folder / "batch.json"
        batch = read(file)
        checks["knowledge-batch.schema.json"].validate(batch)
        require(batch["taxonomyVersion"] in vocabularies, f"{file}: taxonomy version")
        batch_vocab = vocabularies[batch["taxonomyVersion"]]
        rendering = file.with_name("README.md").read_text(encoding="utf-8")
        local = {c["id"]: ref(c) for c in batch["cards"]}
        require(len(local) == len(batch["cards"]), f"{file}: ambiguous local identifiers")
        for card in batch["cards"]:
            key = ref(card)
            require(key not in cards and card["state"] == "DRAFT", f"{file}: invalid seed identity or state {key}")
            require(f"**{key}**" in rendering and all(v in rendering for v in card["body"].values()), f"{key}: stale reading view")
            topic = batch_vocab["topics"][card["classification"]["topic"]]
            allowed_domains = topic["domains"] if card["type"] == "CAPABILITY" else domains
            require(card["classification"]["domain"] in allowed_domains, f"{key}: invalid domain")
            classification = card["classification"]
            related = set(classification.get("relatedDomains", []))
            require(related <= domains and classification["domain"] not in related, f"{key}: invalid related domain")
            for field, choices in batch_vocab["classification"].items():
                values = classification.get(field, [])
                selected = [values] if isinstance(values, str) else values
                require(set(selected) <= set(choices), f"{key}: unknown {field}")
            validate_conditions(card.get("applicability", {}), vocab, key)
            require(len({c["id"] for c in card["claims"]}) == len(card["claims"]), f"{key}: duplicate claim IDs")
            for claim in card["claims"]:
                require(claim["level"] in {"E0", "E1"}, f"{key}: candidate claims are limited to E0/E1")
                if claim["level"] == "E1":
                    require(any(e["stance"] == "SUPPORTS" for e in claim["evidence"]), f"{key}: E1 needs a supporting source")
                for evidence in claim.get("evidence", []):
                    require(evidence["source"] in sources, f"{key}: unknown source")
            cards[key] = card
        for edge in batch["relations"]:
            key = ref(edge)
            require(key not in edges, f"{key}: duplicate assertion")
            edges[key] = resolve(edge, local)
    if archive:
        return sources, cards, edges
    selected = {}
    for exact, item in cards.items():
        old = selected.get(item["id"])
        if old is None or cards[old]["version"] < item["version"]:
            selected[item["id"]] = exact
    cards = {exact: cards[exact] for exact in selected.values()}
    edges = {exact: edge for exact, edge in edges.items() if edge["source"] in cards and edge["target"] in cards}
    validate_relationships(cards, edges, vocab)
    verify_catalogs(vocab, cards, edges)
    return sources, cards, edges


def verify_catalogs(vocab, cards, edges):
    topics = vocab["topics"]
    parent = {e["target"]: e["source"] for e in edges.values() if e["type"] == "CONTAINS"}
    in_catalog = set()

    def check_node(node, depth, domain, parent_ref):
        require(node["level"] == f"L{depth}", f"{node['title']}: wrong catalog depth")
        if node["status"] == "CANDIDATE":
            key = node["ref"]
            card = cards[key]
            require(card["body"]["level"] == node["level"] and card["classification"]["domain"] == domain
                    and parent.get(key) == parent_ref, f"{key}: catalog tree contradicts seed")
            in_catalog.add(key)
        else:
            require(node["status"] == "PLANNED" and "ref" not in node, f"{node['title']}: invalid placeholder")
        for child in node["children"]:
            check_node(child, depth + 1, domain, node.get("ref"))

    for topic in topics.values():
        require(set(topic["related"]) <= set(topics), f"{topic['title']}: unknown related topic")
        for domain, root in topic["domains"].items():
            require(root["level"] == "L0" and root["status"] == "CATALOG", f"{domain}: invalid catalog root")
            for node in root["groups"]:
                check_node(node, 1, domain, None)
    require(in_catalog == {id for id, c in cards.items() if c["type"] == "CAPABILITY"}, "Catalog missing seed capabilities")


def verify_design(plan, cards):
    catalog = read(DATA / plan["catalog"])
    research_packages = {
        ref(package): package for file in plan["packages"]
        if (package := read(DATA / "packages" / file))["use"] == "RESEARCH"
    }
    modules = {}
    for topic_key, topic in catalog["topics"].items():
        for group in topic.get("moduleGroups", []):
            for module in group["modules"]:
                key = module["key"]
                require(key.startswith(f"module.{topic_key}.") and key not in modules, f"{key}: invalid module key")
                require(module["domain"] in topic["domains"], f"{key}: missing L0 reference")
                require(len(set(module["refs"])) == len(module["refs"]) and set(module["refs"]) <= cards.keys(),
                        f"{key}: missing or duplicate knowledge reference")
                if pack_ref := module.get("researchPack"):
                    package = research_packages.get(pack_ref)
                    require(package and package["kind"] in {"MODULE", "SOLUTION"},
                            f"{key}: research pack is not registered in this release")
                    members = {member["ref"] for member in package["members"]}
                    require(members <= cards.keys() and members.intersection(module["refs"]),
                            f"{key}: research pack does not match the release and module")
                    if package["kind"] == "SOLUTION":
                        # 行业方案需要一个同发行的核心模块包，以精确的必选成员连接业务模块。
                        anchors = {member["ref"] for member in package["members"] if member["role"] == "REQUIRED"}
                        anchors.intersection_update(module["refs"])
                        dependencies = [research_packages[dependency] for dependency in package.get("dependsOn", [])
                                        if dependency in research_packages]
                        require(any(dependency["kind"] == "MODULE"
                                    and any(member["ref"] in anchors for member in dependency["members"])
                                    for dependency in dependencies), f"{key}: industry solution needs its core module pack")
                modules[key] = module
    if "design" not in plan:
        return
    if calculation_path := plan["design"].get("calculations"):
        verify_calculations(read(DATA / calculation_path), cards)
    if teaching_path := plan["design"].get("teaching"):
        verify_teaching(read(DATA / teaching_path), cards, modules)
    if reading_path := plan["design"].get("reading"):
        contract = read(ROOT / "docs/technical-design/openapi.draft.json")
        check = Draft202012Validator(contract["components"]["schemas"]["KnowledgeReading"])
        for exact, article in read(DATA / reading_path).items():
            require(exact in cards, f"{exact}: editorial article has no active card in release {plan['sequence']}")
            check.validate(article)
            if illustration := article["example"].get("illustration"):
                image = DATA / "illustrations" / (illustration["assetId"] + ".png")
                require(image.is_file() and image.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"),
                        f"{exact}: original illustration must reference a bundled PNG")
                annotations = illustration["annotations"]
                require(len({note["label"] for note in annotations}) == len(annotations),
                        f"{exact}: illustration annotation labels must be distinct")
            funnel = article["example"].get("funnel", [])
            require(all(a["value"] >= b["value"] for a, b in zip(funnel, funnel[1:])),
                    f"{exact}: illustrative funnel has increasing counts")
            if comparison := article["example"].get("comparison"):
                rows = comparison["rows"]
                require(len({row["label"] for row in rows}) == len(rows)
                        and all(len(row["values"]) == len(comparison["columns"]) for row in rows),
                        f"{exact}: illustrative comparison must use distinct stages and aligned columns")
    menus = read(DATA / plan["design"]["menus"])
    designs = read(DATA / plan["design"]["structured"])
    schema = read(ROOT / "docs/technical-design/ux-structured.draft.schema.json")
    for sample_id, sample in designs.items():
        require(cards[sample_id]["type"] == "UX_PATTERN", f"{sample_id}: preview must refer to a UX card")
        Draft202012Validator(schema).validate(sample)
        field_keys = {f["key"] for f in sample["fields"]}
        require(all(f["bindsTo"] in field_keys for f in sample["filters"])
                and all(f["field"] in field_keys for f in sample.get("sort", [])), f"{sample_id}: invalid preview field")
        require(set(sample["references"]) <= cards.keys(), f"{sample_id}: unknown design reference")
        if prototype := sample.get("prototype"):
            actions = {action["key"] for action in sample["actions"]}
            steps = prototype["steps"]
            require(len({step["key"] for step in steps}) == len(steps), f"{sample_id}: duplicate prototype steps")
            require(all(set(step["fields"]) <= field_keys and set(step["actions"]) <= actions for step in steps),
                    f"{sample_id}: step points to a missing prototype field or action")
            require(all(field.get("description") for field in sample["fields"]),
                    f"{sample_id}: prototype fields need business definitions")
            require(all(cards[action["functionRef"]]["type"] == "FUNCTION"
                        for action in sample["actions"] if "functionRef" in action), f"{sample_id}: invalid action reference")
            require(all(cards[metric["metricRef"]]["type"] == "METRIC" for metric in sample.get("metrics", [])),
                    f"{sample_id}: invalid metric reference")
    seen_menus = set()
    for menu in menus:
        key = ref(menu)
        require(key not in seen_menus and menu["terminal"] in catalog["classification"]["terminal"], f"{key}: invalid menu")
        seen_menus.add(key)
        parent = modules[menu["module"]]
        paths = set()
        for entry in menu["entries"]:
            path = tuple(entry["path"])
            require(1 <= len(path) <= 3 and all(path) and path not in paths, f"{key}: invalid menu path")
            paths.add(path)
            target = entry["ref"]
            require(target in parent["refs"] and cards[target]["type"] == "UX_PATTERN", f"{key}: menu page outside module")


def verify_calculations(definitions, cards):
    """Reject unbound and unbounded calculation definitions before publishing the release."""
    def expression(node, fields, exact, depth=0):
        require(depth <= 3, f"{exact}: formula nesting exceeds supported depth")
        if isinstance(node, str):
            require(node in fields, f"{exact}: unregistered calculation field {node}")
            return {node}
        if type(node) is int:
            require(0 <= node <= 1_000_000, f"{exact}: formula constant out of range")
            return set()
        require(isinstance(node, dict) and set(node) == {"op", "args"}
                and node["op"] in {"ADD", "SUBTRACT", "MULTIPLY", "DIVIDE", "PERCENT"}
                and isinstance(node["args"], list) and len(node["args"]) == 2,
                f"{exact}: malformed business formula")
        return set().union(*(expression(value, fields, exact, depth + 1) for value in node["args"]))

    def text_list(value, limit, size):
        return isinstance(value, list) and 0 < len(value) <= limit and all(
            isinstance(text, str) and 0 < len(text.strip()) <= size for text in value)

    require(isinstance(definitions, dict), "Calculation definitions must be keyed by exact knowledge reference")
    for exact, definition in definitions.items():
        require(exact in cards and cards[exact]["type"] in {"RULE", "METRIC", "CHECK"},
                f"{exact}: formula must cite readable rule, metric or check")
        require(isinstance(definition, dict) and set(definition) == {"facts", "formulas", "conditions"}
                and text_list(definition["conditions"], 2, 100),
                f"{exact}: calculation needs conditions and bounded fields")
        fields = set()
        facts = definition["facts"]
        require(isinstance(facts, list) and 0 < len(facts) <= 8, f"{exact}: invalid calculation facts")
        for fact in facts:
            require(set(fact) == {"key", "label", "templates", "whole"}
                    and re.fullmatch("[a-z][a-z0-9-]{0,30}", fact["key"])
                    and fact["key"] not in fields and type(fact["whole"]) is bool
                    and text_list([fact["label"]], 1, 30) and text_list(fact["templates"], 8, 50)
                    and all(t.count("{value}") == 1 and t.replace("{value}", "").strip() for t in fact["templates"]),
                    f"{exact}: invalid or duplicate numeric fact")
            fields.add(fact["key"])
        formulas = definition["formulas"]
        require(isinstance(formulas, list) and 0 < len(formulas) <= 4, f"{exact}: invalid number of formulas")
        labels = set()
        for formula in formulas:
            keys = {"label", "signals", "expression", "unit", "scale"}
            require(keys <= set(formula) <= keys | {"minimum", "maximum", "lessThanOrEqual"}
                    and text_list([formula["label"]], 1, 30) and formula["label"] not in labels
                    and text_list([formula["unit"]], 1, 10) and text_list(formula["signals"], 8, 30)
                    and type(formula["scale"]) is int and 0 <= formula["scale"] <= 6,
                    f"{exact}: invalid or duplicate formula")
            if "minimum" in formula or "maximum" in formula:
                require(all(type(formula[key]) in {int, float} for key in {"minimum", "maximum"} & formula.keys())
                        and formula.get("minimum", float("-inf")) <= formula.get("maximum", float("inf")),
                        f"{exact}: invalid formula bounds")
            used_fields = expression(formula["expression"], fields, exact)
            bounds = formula.get("lessThanOrEqual", [])
            require(isinstance(bounds, list) and len(bounds) <= 3 and all(
                isinstance(pair, list) and len(pair) == 2 and pair[0] != pair[1]
                and all(isinstance(field, str) and field in used_fields for field in pair) for pair in bounds
            ), f"{exact}: comparison must bind two distinct formula operands")
            labels.add(formula["label"])


def verify_teaching(teaching, cards, modules):
    require(set(teaching) <= {"flows", "modules", "retained", "presentations", "completeness"}, "Unknown teaching entry")
    schemas = read(ROOT / "docs/technical-design/openapi.draft.json")["components"]
    presentations = read(DATA / "product-design/map-presentations.json")["flows"]

    def links(record, context):
        entries = record["links"]
        references = [entry["ref"] for entry in entries]
        require(len(references) == len(set(references)), f"{context}: repeated learning reference")
        for entry in entries:
            require(set(entry) == {"ref", "purpose"} and entry["ref"] in cards,
                    f"{context}: unknown learning reference")
        return {**record, "links": [{**entry, "title": cards[entry["ref"]]["title"]} for entry in entries]}

    def check(name, record):
        Draft202012Validator({"components": schemas, "$ref": f"#/components/schemas/{name}"}).validate(record)

    enriched_presentations = teaching.get("presentations", {})
    for exact, item in enriched_presentations.items():
        require(exact in cards and cards[exact]["type"] == "FLOW", f"{exact}: missing presentation source")
        check("FlowPresentation", item)
        require(not any("related" in step or "guide" in step for step in item["steps"]) and "transitions" not in item,
                f"{exact}: keep approved references in notes and state transitions in the checked presentation index")
        body = cards[exact]["body"]
        separator = "→" if item["separator"] == "ARROW" else "；"
        parts = [part.strip() for part in body["steps"].split(separator) if part.strip()]
        require(len(parts) == len(item["steps"]), f"{exact}: presentation must match text order and length")
        require(not item["branches"], f"{exact}: keep approved branches in the checked presentation index")
    for exact, notes in teaching.get("flows", {}).items():
        require(exact in cards and cards[exact]["type"] == "FLOW", f"{exact}: missing active flow")
        labels = [step["label"] for step in (enriched_presentations.get(exact) or presentations[exact])["steps"]]
        require([note["step"] for note in notes] == labels, f"{exact}: notes must match the exact ordered steps")
        for note in notes:
            check("FlowStepGuide", links(note, exact))
    for module, guides in teaching.get("modules", {}).items():
        require(module in modules, f"{module}: unknown guide module")
        require(len({guide["key"] for guide in guides}) == len(guides), f"{module}: duplicate topic guide")
        for guide in guides:
            chapters = guide["chapters"]
            require(len({chapter["key"] for chapter in chapters}) == len(chapters), f"{module}: duplicate chapter")
            anchors = {entry["ref"] for chapter in chapters for entry in chapter["links"]}
            require(anchors.intersection(modules[module]["refs"]), f"{module}: missing module anchor")
            check("ModuleGuide", {**guide, "chapters": [links(chapter, module) for chapter in chapters]})
    for exact, reason in teaching.get("retained", {}).items():
        require(exact in cards and isinstance(reason, str) and bool(reason.strip()), f"{exact}: invalid review record")
    concerns = schemas["schemas"]["ModuleCompletenessFinding"]["properties"]["concern"]["enum"]
    for key, findings in teaching.get("completeness", {}).items():
        require(key in modules and isinstance(findings, list) and bool(findings), f"{key}: invalid module assessment")
        seen = set()
        for finding in findings:
            require(set(finding) == {"concern", "note", "refs"} and finding["concern"] in concerns
                    and finding["concern"] not in seen and isinstance(finding["note"], str) and bool(finding["note"].strip()),
                    f"{key}: invalid or repeated module finding")
            refs = finding["refs"]
            require(isinstance(refs, list) and bool(refs) and len(refs) == len(set(refs))
                    and set(refs) <= set(modules[key]["refs"]) & cards.keys(), f"{key}: finding needs exact readable module members")
            seen.add(finding["concern"])


def verify_map_presentations(cards, edges, plans):
    data = read(DATA / "product-design/map-presentations.json")
    for exact, spec in data["flows"].items():
        body = cards[exact]["body"]
        require(cards[exact]["type"] == "FLOW", f"{exact}: presentation needs a FLOW card")
        separator = "→" if spec["separator"] == "ARROW" else "；"
        steps = [part.strip() for part in body["steps"].split(separator) if part.strip()]
        branches = [part.strip() for part in body["branches"].split("；") if part.strip()]
        require(len(steps) == len(spec["steps"]), f"{exact}: step selection differs from source")
        require(all(0 <= branch["clause"] < len(branches) and 0 <= branch["step"] < len(steps)
                    for branch in spec["branches"]), f"{exact}: branch does not map to a source clause")
        neighbors = {edge["target"] if edge["source"] == exact else edge["source"]
                     for edge in edges.values() if exact in (edge["source"], edge["target"])}
        for step in spec["steps"]:
            require(set(step.get("related", [])) <= neighbors, f"{exact}: step reference needs a knowledge relationship")
        for transition in spec.get("transitions", []):
            require(transition["evidence"] in body["steps"] or transition["evidence"] in body["branches"],
                    f"{exact}: state transition needs an exact excerpt")
    for module, review in data["modules"].items():
        while review:
            plan = next(p for p in plans if p["sequence"] == review["since"])
            catalog = read(DATA / plan["catalog"])
            modules = {m["key"]: set(m["refs"]) for topic in catalog["topics"].values()
                       for group in topic.get("moduleGroups", []) for m in group["modules"]}
            require(module in modules and set(review["anchors"]) <= modules[module],
                    f"{module}: review must match the source release and module")
            if review["since"] >= 46 and review["depth"] in {"D2", "D3"}:
                teaching = read(DATA / plan["design"]["teaching"])
                task_refs = {link["ref"] for guide in teaching.get("modules", {}).get(module, [])
                             for chapter in guide["chapters"] if chapter["key"] == "acceptance"
                             for link in chapter["links"]}
                require(any(exact in task_refs and cards[exact]["type"] == "CHECK" for exact in review["anchors"]),
                        f"{module}: D2/D3 needs the scoped task and its exact check in the module guide")
            previous = review.get("previous")
            require(previous is None or previous["since"] < review["since"],
                    f"{module}: historical reviews must predate the current review")
            review = previous


def verify_baseline_audit(edges):
    """Replay the four V1.1 qualification and audit conditions against the seeded assertion."""
    matrix = read(ROOT / "examples" / "验证矩阵.md")
    baseline = matrix["assertion"]
    audit = edges["rel.shop.admission-audit@2"]
    require(audit["type"] == baseline["type"] and audit["strength"] == baseline["strength"]
            and audit["conditions"] == baseline["when"], "Audit applicability changed from V1.1")
    migrated = {}
    for old, new in (("from", "source"), ("to", "target")):
        require(baseline[old].split("@")[0] == audit[new].split("@")[0], "Audit endpoints changed identity")
        migrated[baseline[old]] = audit[new]
    condition, applicable = next(iter(audit["conditions"].items()))
    for case in matrix["cases"]:
        selected = {migrated.get(value, value) for value in case["selected"]}
        if condition not in case["context"]:
            result = "unknown"
        elif case["context"][condition] not in applicable:
            result = "not_applicable"
        else:
            result = "satisfied" if audit["target"] in selected else "missing"
        require(result == case["expectedCheck"], f"V1.1 audit: {case['name']}")


def package_content(key, packages, cards, edges, sources, visited=frozenset(), edge_scope=None):
    require(key not in visited and key in packages, "Missing or cyclic package reference")
    manifest = packages[key]
    require(manifest["use"] == "RESEARCH", "Local output only supports research assets")
    members = {m["ref"]: cards[m["ref"]] for m in manifest["members"]}
    require(len(members) == len(manifest["members"]), f"{key}: duplicate member")
    relations = {r: edges[r] for r in manifest["relations"]}
    for dep in manifest["dependsOn"]:
        inner = package_content(dep, packages, cards, edges, sources, visited | {key}, edge_scope)
        members.update(inner["cards"])
        relations.update(inner["relations"])
    for relation in relations.values():
        require(relation["source"] in members and relation["target"] in members, f"{key}: package is not closed")
    scoped_relations = edge_scope.get(manifest["taxonomyVersion"], edges) if edge_scope else edges
    for relation in scoped_relations.values():
        needs_target = relation["type"] == "VARIANT_OF" or (
            relation["type"] == "REQUIRES" and relation["strength"] == "HARD")
        if relation["source"] in members and needs_target:
            require(relation["target"] in members and ref(relation) in relations, f"{key}: missing base or hard dependency")
    source_ids = {e["source"] for card in members.values() for claim in card["claims"] for e in claim.get("evidence", [])}
    source_ids.update(e["source"] for relation in relations.values() for e in relation.get("evidence", []))
    selected = {id: sources[id] for id in sorted(source_ids)}
    require(all(s["access"] == "PUBLIC" and s["reuse"] == "PARAPHRASE_LINK_ONLY" for s in selected.values()),
            "Local output contains a source without approved repository disclosure")
    return {"manifest": manifest, "cards": members, "relations": relations, "sources": selected}


def pointer(parts):
    return "/" + "/".join(str(p).replace("~", "~0").replace("/", "~1") for p in parts)


def result(code, path=""):
    return {"code": code, "pointer": path}


def check_import_case(case, card_schema):
    """Evaluate a fixture in isolation using in-memory identities, no persistent writes."""
    catalog, receipts = {}, {}
    for step in case["steps"]:
        batch = read(FIXTURES / step["file"])
        for key in ("batchId", "revision"):
            if key in step:
                batch[key] = step[key]
        id = batch["batchId"], batch["revision"]
        if id in receipts:
            previous, receipt = receipts[id]
            actual = (receipt | {"replayed": True}) if previous == batch else {
                "status": "REJECTED", "items": [result("BATCH_CONFLICT", "/revision")]}
        else:
            items, blocked = [], set()
            locals = {c["id"]: ref(c) for c in batch["cards"]}

            def upsert(record, location):
                key = ref(record)
                if key in catalog:
                    return result("DUPLICATE") if catalog[key] == record else result("VERSION_CONFLICT", location)
                catalog[key] = record
                return result("IMPORTED_DRAFT")

            for i, card in enumerate(batch["cards"]):
                prefix = ("cards", i)
                error = next(card_schema.iter_errors(card), None)
                if error:
                    require(error.validator == "required", f"{case['id']}: unexpected structural failure")
                    missing = next(field for field in error.validator_value if field not in error.instance)
                    outcome = result("REQUIRED_FIELD", pointer((*prefix, *error.absolute_path, missing)))
                else:
                    outcome = upsert(card, pointer(prefix))
                if outcome["code"] not in {"IMPORTED_DRAFT", "DUPLICATE"}:
                    blocked.add(ref(card))
                items.append(outcome)
            for i, raw in enumerate(batch["relations"]):
                relation = resolve(raw, locals)
                outcome = None
                for endpoint in ("source", "target"):
                    value = relation[endpoint]
                    location = pointer(("relations", i, endpoint))
                    if value in blocked:
                        outcome = result("DEPENDENCY_BLOCKED", location)
                        break
                    if value in case.get("inaccessible", []) or value not in catalog:
                        outcome = result("REFERENCE_UNAVAILABLE", location)
                        break
                items.append(outcome or upsert(relation, pointer(("relations", i))))
            good = sum(item["code"] in {"IMPORTED_DRAFT", "DUPLICATE"} for item in items)
            actual = {"status": "COMPLETED" if good == len(items) else ("PARTIAL" if good else "REJECTED"), "items": items}
            receipts[id] = batch, actual
        expected = {field: step[field] for field in ("status", "items", "replayed") if field in step}
        require(actual == expected, f"{case['id']} {step['file']}: expected {expected}, got {actual}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", help="Output one checked research package by exact ID and version")
    args = parser.parse_args()
    checks = validators()
    releases = release_plans()
    edge_scope = {}
    for plan in releases:
        sources, cards, edges = load_seed(checks, plan)
        edge_scope[read(DATA / plan["catalog"])["version"]] = edges
        verify_baseline_audit(edges)
        verify_design(plan, cards)
    _, archived_cards, archived_edges = load_seed(checks, releases[-1], archive=True)
    verify_map_presentations(archived_cards, archived_edges, releases)
    packages = {}
    for name in releases[-1]["packages"]:
        path = DATA / "packages" / name
        manifest = read(path)
        checks["knowledge-package.schema.json"].validate(manifest)
        require(ref(manifest) not in packages, "Duplicate package identity")
        packages[ref(manifest)] = manifest
    require({p["kind"] for p in packages.values()} == {
        "DOMAIN", "MODULE", "TOPIC", "PRODUCT_DESIGN", "SOLUTION", "AI_DEVELOPMENT"
    }, "Missing package kind")
    require({p.name for p in (DATA / "packages").glob("*.json")} == set(releases[-1]["packages"]), "Unregistered package")
    require({p.parent.name for p in DATA.glob("*/batch.json")} == set(releases[-1]["batches"]), "Unregistered batch")
    for key in packages:
        package_content(key, packages, archived_cards, archived_edges, sources, edge_scope=edge_scope)
    normal = read(FIXTURES / "normal.json")
    checks["knowledge-batch.schema.json"].validate(normal)
    require(normal == read(FIXTURES / "normal.md"), "Markdown/JSON payload mismatch")
    cases = read(FIXTURES / "scenarios.json")
    for case in cases:
        check_import_case(case, checks["knowledge-card.schema.json"])
    if args.package:
        print(json.dumps(package_content(args.package, packages, archived_cards, archived_edges, sources, edge_scope=edge_scope), ensure_ascii=False, indent=2))
    else:
        e1 = sum(claim["level"] == "E1" for card in cards.values() for claim in card["claims"])
        print(f"PASS: {len(cards)} cards, {len(edges)} assertions, {e1} E1 claims, {len(packages)} packages, {len(cases)} fixture scenarios; V1.1 audit conditions and Markdown/JSON equivalence")


if __name__ == "__main__":
    main()
