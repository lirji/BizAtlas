import csv
from hashlib import sha256
import io
import json
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from uuid import UUID

SCRIPTS = Path(__file__).resolve().parents[1]
GOVERNANCE = runpy.run_path(str(SCRIPTS / "verify-rehearsal-governance.py"))
TOPIC = GOVERNANCE["TOPIC"]
EVENT_ID = "3d1d5108-3e7a-4072-8b49-26b77b7ed57a"
KNOWLEDGE_ID = "editor.n654bd79f-d8d1-4ce1-9758-93e5e376a3bb"
PUBLISHED = GOVERNANCE["EVENT_TYPES"]["publish"]
WITHDRAWN = GOVERNANCE["EVENT_TYPES"]["withdraw"]
WITHDRAWAL_ID = "86777dff-352c-4b96-96ad-f073728aee16"


class BrokerProjectionFixture:
    def __init__(self, kind, *, graph_offset=35, outbox="confirmed", graph_epoch=102, include_text=False):
        self.kind = kind
        self.outbox = outbox
        self.graph_offset = graph_offset
        self.graph_epoch = graph_epoch
        self.include_text = include_text
        self.event = {"eventId": EVENT_ID, "type": PUBLISHED if kind == "publish" else WITHDRAWN, "workspace": "reference",
                      "knowledgeId": KNOWLEDGE_ID, "version": 1, "originSequence": 1000000000, "policyEpoch": 102}

    def mysql(self, _):
        return "\t".join((EVENT_ID, self.event["type"], KNOWLEDGE_ID, "1", "1000000000", "102", self.outbox))

    def admin(self, command, _, value, *_rest):
        if command == "queryMsgByKey":
            key = _rest[1]
            return f"#Message ID    #QID    #Offset    #IndexKey\nid 1 34 1796284800000@{TOPIC}@K@{key}@id@182"
        next_offset = self.graph_offset if "graph" in value else 35
        return ("#Topic #Broker Name #QID #Broker Offset #Consumer Offset #Diff #Inflight #LastTime\n"
                f"{TOPIC} broker-a 0 25 25 0 0 2026-12-04 10:59:08\n"
                f"{TOPIC} broker-a 1 35 {next_offset} {35 - next_offset} 0 2026-12-04 10:59:09\n")

    def elastic(self, path):
        if "-journal/" in path:
            return self.event
        projected = {"workspace": "reference", "sequence": 1000000000, "knowledgeId": KNOWLEDGE_ID,
                     "version": 1, "eventId": EVENT_ID, "policyEpoch": 102}
        if self.kind == "withdraw":
            return projected | {"state": "WITHDRAWN"} | ({"indexedText": "隐藏正文"} if self.include_text else {})
        return projected | {"indexedText": "构拟文本", "inputSha256": "e" * 64}

    def neo4j(self, query):
        if "ReferenceWithdrawal" in query:
            return f"v.eventId, v.epoch\n{EVENT_ID}, {self.graph_epoch}"
        data = io.StringIO()
        csv.writer(data, doublequote=False, escapechar="\\", quoting=csv.QUOTE_NONNUMERIC).writerow(
            [json.dumps(self.event), 1000000000, self.graph_epoch])
        return "body, sequence, epoch\n" + data.getvalue().strip()


class RecoveryFixture:
    project = "bizatlas-v2-acceptance-dr"

    def __init__(self, *, same_server=False, pending=False):
        self.trace = []
        self.same_server = same_server
        self.pending = pending

    def require_quiet(self, recovery=False):
        self.trace.append(("fenced", recovery))

    def check_service(self, service):
        pass

    def check_port(self, service, port, origin):
        pass

    def check_governance_topic(self):
        pass

    def mysql(self, _):
        server = ("source" if self.same_server else "target").encode().hex()
        return (f"{server}\t2026-12-04 00:00:00.000\t103\n"
                f"{EVENT_ID}\t{PUBLISHED}\t{KNOWLEDGE_ID}\t1\t1000000000\t102\t2026-12-03 00:00:00\n"
                f"{WITHDRAWAL_ID}\t{WITHDRAWN}\t{KNOWLEDGE_ID}\t1\t1000000000\t103\t"
                + ("pending" if self.pending else "2026-12-04 00:00:00"))

    def replay(self, event_id, command_id):
        self.trace.append(("replay", event_id, command_id))
        return {"eventId": event_id, "commandId": command_id, "targetTopic": TOPIC, "brokerMessageId": event_id}

    def consume(self, kind, token, polls, *, timeout):
        self.trace.append(("consume", kind))


class GovernanceEvidenceTest(unittest.TestCase):
    def test_release_and_withdrawal_require_both_physical_groups_and_durable_receipts(self):
        for kind in ("publish", "withdraw"):
            result = GOVERNANCE["verify_event"](BrokerProjectionFixture(kind), UUID(EVENT_ID))
            self.assertEqual("passed", result["state"])
            self.assertEqual(kind == "withdraw", result["withdrawalMarkers"])
            self.assertEqual(34, result["messages"][0]["offset"])

    def test_same_offset_means_the_event_remains_unacknowledged(self):
        fixture = BrokerProjectionFixture("withdraw", graph_offset=34)
        with self.assertRaisesRegex(ValueError, "未同时确认"):
            GOVERNANCE["verify_event"](fixture, UUID(EVENT_ID))

    def test_broker_seen_with_unconfirmed_outbox_is_not_a_pass(self):
        fixture = BrokerProjectionFixture("withdraw", outbox="pending")
        with self.assertRaisesRegex(ValueError, "Outbox 未确认"):
            GOVERNANCE["verify_event"](fixture, UUID(EVENT_ID))

    def test_withdrawal_document_cannot_keep_indexed_text_or_wrong_epoch(self):
        fixtures = (BrokerProjectionFixture("withdraw", include_text=True),
                    BrokerProjectionFixture("withdraw", graph_epoch=101))
        for fixture in fixtures:
            with self.assertRaises(ValueError):
                GOVERNANCE["verify_event"](fixture, UUID(EVENT_ID))

    def test_common_watermark_uses_the_slower_consumer_group(self):
        result = GOVERNANCE["common_positions"](BrokerProjectionFixture("withdraw", graph_offset=33))
        self.assertFalse(result["caughtUpAtObservation"])
        self.assertEqual(33, result["watermarks"]["withdraw"]["common"][1]["nextOffset"])

    def test_final_tail_proof_uses_relevant_events_even_when_raw_offsets_differ(self):
        result = GOVERNANCE["common_positions"](BrokerProjectionFixture("withdraw", graph_offset=33))
        self.assertFalse(result["caughtUpAtObservation"])
        checks = []
        def verify(_, event, allow_superseded=False):
            checks.append((event, allow_superseded))
            return {"state": "passed"}

        statements = SimpleNamespace(mysql=lambda _: f"0\n{PUBLISHED}\t{EVENT_ID}\n{WITHDRAWN}\t{WITHDRAWAL_ID}")
        with patch.dict(GOVERNANCE["verify_tail"].__globals__, {"verify_event": verify}):
            GOVERNANCE["verify_tail"](statements, result)
            self.assertEqual([(EVENT_ID, True), (WITHDRAWAL_ID, False)], checks)
            self.assertTrue(result["relevantEventsCaughtUp"])
            self.assertFalse(result["caughtUpAtObservation"])
            statements.mysql = lambda _: "1"
            with self.assertRaisesRegex(ValueError, "未确认"):
                GOVERNANCE["verify_tail"](statements, result)
            self.assertFalse(result["relevantEventsCaughtUp"])

    def test_checkpoint_rejects_pending_outbox_instead_of_dropping_rows(self):
        with self.assertRaisesRegex(ValueError, "待发送"):
            GOVERNANCE["seal_events"](RecoveryFixture(pending=True))

    def test_restore_replays_withdrawal_first_and_rejects_same_mysql_server(self):
        original = RecoveryFixture(same_server=True)
        manifest = GOVERNANCE["seal_events"](original) | {"phase": "seal-events", "project": "bizatlas-v2-acceptance"}
        with TemporaryDirectory() as folder:
            checkpoint = Path(folder) / "checkpoint.json"
            checkpoint.write_text(json.dumps(manifest))
            args = SimpleNamespace(checkpoint=checkpoint, checkpoint_sha256=sha256(checkpoint.read_bytes()).hexdigest(),
                                   config="fixture")
            result = {}
            target = RecoveryFixture()
            bindings = GOVERNANCE["restore_events"].__globals__
            def evidence(_, event, allow_superseded=False):
                return {"state": "passed", "publicationSupersededByWithdrawal": allow_superseded}

            with patch.dict(bindings, {"load_config": lambda _: {"issuer": "http://127.0.0.1:28819/realms/bizatlas-v2"},
                                       "verify_event": evidence}):
                GOVERNANCE["restore_events"](args, target, result)
                self.assertEqual(2, result["verifiedEvents"])
                self.assertEqual(1, result["supersededPublications"])
                runs = [entry[:2] for entry in target.trace if entry[0] != "fenced"]
                self.assertEqual([("replay", WITHDRAWAL_ID), ("consume", "withdraw"),
                                  ("replay", EVENT_ID), ("consume", "publish")], runs)
                with self.assertRaisesRegex(ValueError, "仍连接原 MySQL"):
                    GOVERNANCE["restore_events"](args, RecoveryFixture(same_server=True), {})

    def test_daily_observation_uses_the_live_topic_and_only_registered_projects(self):
        topic = GOVERNANCE["DAILY_TOPIC"]
        position = f"{topic} broker-a 1 35 35 0 0 2026-12-04 10:59:09"
        self.assertEqual(35, GOVERNANCE["positions"](position, topic)[("broker-a", 1)]["nextOffset"])
        with self.assertRaises(ValueError):
            GOVERNANCE["positions"](position)
        with self.assertRaises(ValueError):
            GOVERNANCE["DailyTopology"]("bizatlas-v2-acceptance-macrecovery")

    def test_replay_uses_structured_receipt_before_shutdown_logs(self):
        event = {"commandId": EVENT_ID, "eventId": WITHDRAWAL_ID, "targetTopic": TOPIC, "brokerMessageId": "012A"}
        result = GOVERNANCE["exact_replay_receipt"]("Spring startup\n" + json.dumps(event)
                                                  + '\n{"message":"Hikari shutdown complete"}')
        self.assertEqual(event, result)

    def test_unrelated_output_and_non_rehearsal_http_port_fail_closed(self):
        with self.assertRaises(ValueError):
            GOVERNANCE["event_messages"](f"id 1 34 prefix@wrong-topic@K@{EVENT_ID}@id@9", EVENT_ID)
        for origin in ("https://127.0.0.1:28800", "http://127.0.0.1:15173", "http://127.0.0.1:28800#x",
                       "http://example.org:28800"):
            with self.assertRaises(ValueError):
                GOVERNANCE["check_origin"](origin)


if __name__ == "__main__":
    unittest.main()
