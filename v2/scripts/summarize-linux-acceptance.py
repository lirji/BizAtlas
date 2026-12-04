"""汇总独立 Linux 验收回执，保留证据摘要和正式签收缺口。"""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re

STAGES = ("preflight", "health", "initial", "catch-up", "catch-up-repeat", "reverse", "projections",
          "steady", "cache-failure", "sealed-events", "backup", "restored", "restored-events", "restored-projections")
PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9]{1,18})?")
DB_ACTIONS = {"initial": "init-r81", "catch-up": "catch-up", "catch-up-repeat": "catch-up",
              "reverse": "reverse", "backup": "backup", "restored": "restore"}


def stage_pass(stage, record, project, recovery_project):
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
        return (record["passed"] is True and record["scope"] == "linux-host" and record["dockerCpus"] >= 8
                and record["compose"]["project"] == project and len(record["compose"]["services"]) >= 28)
    if stage == "health":
        return record["project"] == project and len(record["services"]) >= 28 and set(record["services"].values()) == {"healthy"}
    if stage in ("projections", "restored-projections"):
        expected_project = recovery_project if stage == "restored-projections" else project
        return (record["sequence"] == 81 and record["composeProject"] == expected_project
                and record["search"]["expected"] == record["search"]["matched"] == record["search"]["indexed"] == 175
                and all(record["graph"][key] is True for key in ("markerMatches", "nodesMatch", "edgesMatch"))
                and record["resourceStorage"]["objects"] == len({item["sha256"] for item in record["resources"]}) > 0)
    if stage == "steady":
        return (record["project"] == project and record["state"] == "PASS" and record["mode"] == "STEADY"
                and record["durationSeconds"] >= 7200 and record["resources"]["isolationVerified"] is True
                and record["resources"]["elapsedSeconds"] >= 7200 and record["workflowCycles"]["complete"] >= 2
                and record["watermarkSamples"] >= 2 and record["finalRelevantEventsCaughtUp"] is True)
    if stage == "sealed-events":
        return (record["project"] == project and record["phase"] == "seal-events" and record["state"] == "passed"
                and len(record["events"]) >= 2)
    if stage == "restored-events":
        return (record["project"] == recovery_project and record["phase"] == "restore-events" and record["state"] == "passed"
                and record["sourceProject"] == project and record["verifiedEvents"] >= 2)
    return record["project"] == project and record["phase"] == stage and record["state"] == "passed"


def summarize(paths, project, recovery_project, recovery_seconds=None):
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
            passed = stage_pass(stage, record, project, recovery_project)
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

    def covered(*phases):
        return "ENGINEERING_EVIDENCE_READY" if all(receipts[phase]["state"] == "PASS" for phase in phases) else "PENDING"

    recovery = covered("sealed-events", "backup", "restored", "restored-events", "restored-projections")
    rto_passed = recovery_seconds is not None and 0 < recovery_seconds <= 1800
    if recovery == "ENGINEERING_EVIDENCE_READY" and not rto_passed:
        recovery = "RTO_PENDING_OR_EXCEEDED"

    return {"project": project, "recoveryProject": recovery_project, "recoverySeconds": recovery_seconds,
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
    parser.add_argument("--recovery-seconds", type=int, help="停写到恢复业务回读的实际总秒数")
    for stage in STAGES:
        parser.add_argument("--" + stage, type=Path)
    args = parser.parse_args()
    if (not PROJECT.fullmatch(args.project) or not PROJECT.fullmatch(args.recovery_project)
            or args.project == args.recovery_project):
        parser.error("主窗口与恢复窗口必须使用两个不同的独立项目")
    paths = {stage: getattr(args, stage.replace("-", "_")) for stage in STAGES}
    os.umask(0o077)
    result = summarize(paths, args.project, args.recovery_project, args.recovery_seconds)
    with args.output.open("x", encoding="utf-8") as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    return int(result["state"] != "ENGINEERING_EVIDENCE_READY")


if __name__ == "__main__":
    raise SystemExit(main())
