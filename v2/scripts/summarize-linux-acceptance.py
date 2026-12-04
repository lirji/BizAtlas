"""汇总本地或企业扩展窗口的回执及正式签收缺口。"""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
from runpy import run_path

STAGES = ("preflight", "health", "initial", "catch-up", "catch-up-repeat", "reverse", "projections",
          "steady", "cache-failure", "sealed-events", "backup", "restored", "restored-events", "restored-projections")
PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9]{1,18})?")
DB_ACTIONS = {"initial": "init-r81", "catch-up": "catch-up", "catch-up-repeat": "catch-up",
              "reverse": "reverse", "backup": "backup", "restored": "restore"}


def stage_pass(stage, record, project, recovery_project, local_services=None):
    if stage in DB_ACTIONS:
        expected_project = recovery_project if stage == "restored" else project
        if record["project"] != expected_project or record["action"] != DB_ACTIONS[stage] or record["status"] != "pass":
            return False
        if stage == "initial":
            return record["verifiedTables"] > 0 and len(record["domainTables"]) >= 4
        if stage in ("catch-up", "catch-up-repeat", "reverse"):
            count = record["affectedRows"]
            return (record["verifiedTables"] > 0 and (count == 0 if stage == "catch-up-repeat" else count > 0)
                    and (stage != "reverse" or record.get("formalWriteHandoff") is False))
        return len(record["schemas"]) == 8 and (stage != "restored" or record["databaseRpoRows"] == 0)
    if stage == "preflight":
        if local_services:
            return (record["passed"] is True and record["scope"] == "mac-docker" and record["profile"] == "local"
                    and record["fullScope"] is True and record["dockerCpus"] >= 4
                    and record["compose"]["project"] == project and local_services <= record["compose"]["services"].keys()
                    and set(record["plannedActiveServices"]) == record["compose"]["services"].keys())
        return (record["passed"] is True and record["scope"] == "linux-host" and record["dockerCpus"] >= 8
                and record["compose"]["project"] == project and len(record["compose"]["services"]) >= 28)
    if stage == "health":
        if local_services:
            return (record["passed"] is True and record["project"] == project and record["scope"] == "mac-docker"
                    and record["profile"] == "local" and record["fullScope"] is True
                    and local_services <= record["services"].keys() and set(record["services"].values()) == {"healthy"}
                    and re.fullmatch(r"[0-9a-f]{64}", record["topologySha256"]) is not None)
        return record["project"] == project and len(record["services"]) >= 28 and set(record["services"].values()) == {"healthy"}
    if stage in ("projections", "restored-projections"):
        expected_project = recovery_project if stage == "restored-projections" else project
        return (record["sequence"] == 81 and record["composeProject"] == expected_project
                and record["search"]["expected"] == record["search"]["matched"] == record["search"]["indexed"] == 175
                and all(record["graph"][key] is True for key in ("markerMatches", "nodesMatch", "edgesMatch"))
                and record["resourceStorage"]["objects"] == len({item["sha256"] for item in record["resources"]}) > 0)
    if stage == "steady":
        seconds = 7200
        if local_services:
            seconds = record["targetSeconds"]
            if (not 1800 <= seconds <= 3600 or record["acceptanceScope"] != "mac-docker-local"
                    or record["readClients"] != 4 or not re.fullmatch(r"[0-9a-f]{64}", record["topologySha256"])):
                return False
        return (record["project"] == project and record["state"] == "PASS" and record["mode"] == "STEADY"
                and record["durationSeconds"] >= seconds and record["resources"]["isolationVerified"] is True
                and record["resources"]["elapsedSeconds"] >= seconds and record["workflowCycles"]["complete"] >= 2
                and record["watermarkSamples"] >= 2 and record["finalRelevantEventsCaughtUp"] is True)
    if stage == "sealed-events":
        return (record["project"] == project and record["phase"] == "seal-events" and record["state"] == "passed"
                and len(record["events"]) >= 2)
    if stage == "restored-events":
        return (record["project"] == recovery_project and record["phase"] == "restore-events" and record["state"] == "passed"
                and record["sourceProject"] == project and record["verifiedEvents"] >= 2)
    return record["project"] == project and record["phase"] == stage and record["state"] == "passed"


def summarize(paths, project, recovery_project, recovery_seconds=None, *, profile="enterprise"):
    local_services = None
    if profile == "local":
        runtime = Path(__file__).resolve().parents[1] / "runtime" / "linux-acceptance.py"
        local_services = set(run_path(str(runtime))["LOCAL_REQUIRED"])
    receipts = {}
    parsed = {}
    for stage in STAGES:
        path = paths[stage]
        if not path:
            receipts[stage] = {"state": "PENDING"}
            continue
        source = path.read_bytes()
        try:
            record = json.loads(source)
            parsed[stage] = record
            passed = stage_pass(stage, record, project, recovery_project, local_services)
        except (ValueError, KeyError, TypeError):
            passed = False
        receipts[stage] = {"state": "PASS" if passed else "FAIL", "sha256": sha256(source).hexdigest(), "name": path.name}

    for original, followup, field in (("catch-up", "catch-up-repeat", "cutoffSha256"),
                                      ("backup", "restored", "manifestSha256"),
                                      ("projections", "restored-projections", "resourceManifestSha256")):
        if all(receipts[stage]["state"] == "PASS" for stage in (original, followup)):
            digest = parsed[original].get(field)
            if not digest or parsed[followup].get(field) != digest:
                receipts[followup].update(state="FAIL", reason="DIGEST_MISMATCH")

    if all(receipts[stage]["state"] == "PASS" for stage in ("sealed-events", "restored-events")):
        if parsed["restored-events"]["checkpointSha256"] != receipts["sealed-events"]["sha256"]:
            receipts["restored-events"].update(state="FAIL", reason="CHECKPOINT_MISMATCH")

    if local_services:
        if all(receipts[stage]["state"] == "PASS" for stage in ("preflight", "health")):
            if parsed["preflight"]["compose"]["services"].keys() != parsed["health"]["services"].keys():
                receipts["health"].update(state="FAIL", reason="TOPOLOGY_SCOPE_MISMATCH")
        if all(receipts[stage]["state"] == "PASS" for stage in ("health", "steady")):
            if parsed["health"]["topologySha256"] != parsed["steady"]["topologySha256"]:
                receipts["steady"].update(state="FAIL", reason="TOPOLOGY_MISMATCH")

    def covered(*phases):
        return "ENGINEERING_EVIDENCE_READY" if all(receipts[phase]["state"] == "PASS" for phase in phases) else "PENDING"

    recovery = covered("sealed-events", "backup", "restored", "restored-events", "restored-projections")
    rto_passed = recovery_seconds is not None and 0 < recovery_seconds <= 1800
    if recovery == "ENGINEERING_EVIDENCE_READY" and not rto_passed:
        recovery = "RTO_PENDING_OR_EXCEEDED"

    return {"project": project, "recoveryProject": recovery_project, "recoverySeconds": recovery_seconds,
            "acceptanceScope": "mac-docker-local" if local_services else "enterprise-extension",
            "recoveryTimeTargetSeconds": 1800,
            "state": "ENGINEERING_EVIDENCE_READY" if rto_passed and all(row["state"] == "PASS" for row in receipts.values()) else "PENDING",
            "receipts": receipts, "formalSwitchAuthorized": False,
            "formalGates": {
                "v1FrozenBaseline": "USE_EXISTING_R81_EVIDENCE",
                "allRolesAndFeatures": "REQUIRES_BROWSER_AND_BUSINESS_SIGNOFF",
                "fullContainerTopology": covered("preflight", "health", "projections", "steady"),
                "searchAndAssistant": "REQUIRES_INDEPENDENT_REVIEW_AND_MODEL_AUTHORIZATION",
                "historyAndDataReconciliation": covered("initial", "projections", "restored-projections"),
                "incrementalCatchupAndWriteHandoff": covered("catch-up", "catch-up-repeat", "steady"),
                "steadyLoadAndRecovery": covered("steady", "cache-failure"),
                "backupAndDisasterRecovery": recovery,
                "cutoverAndRollbackRehearsal": covered("reverse", "restored", "restored-events", "restored-projections"),
                "formalEntrySwitch": "REQUIRES_USER_APPROVAL",
            }}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True)
    parser.add_argument("--recovery-project", required=True)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--profile", choices=("local", "enterprise"), default="enterprise")
    parser.add_argument("--recovery-seconds", type=int, help="停写到恢复业务回读的实际总秒数")
    for stage in STAGES:
        parser.add_argument("--" + stage, type=Path)
    args = parser.parse_args()
    if (not PROJECT.fullmatch(args.project) or not PROJECT.fullmatch(args.recovery_project)
            or args.project == args.recovery_project):
        parser.error("主窗口与恢复窗口必须使用两个不同的独立项目")
    paths = {stage: getattr(args, stage.replace("-", "_")) for stage in STAGES}
    os.umask(0o077)
    result = summarize(paths, args.project, args.recovery_project, args.recovery_seconds, profile=args.profile)
    with args.output.open("x", encoding="utf-8") as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    return int(result["state"] != "ENGINEERING_EVIDENCE_READY")


if __name__ == "__main__":
    raise SystemExit(main())
