import csv
import io
import json
from pathlib import Path
import runpy
import unittest
from uuid import UUID

SCRIPTS = Path(__file__).resolve().parents[1]
GOVERNANCE = runpy.run_path(str(SCRIPTS / "verify-rehearsal-governance.py"))
TOPIC = GOVERNANCE["TOPIC"]
EVENT_ID = "3d1d5108-3e7a-4072-8b49-26b77b7ed57a"
KNOWLEDGE_ID = "editor.n654bd79f-d8d1-4ce1-9758-93e5e376a3bb"
PUBLISHED = GOVERNANCE["EVENT_TYPES"]["publish"]
WITHDRAWN = GOVERNANCE["EVENT_TYPES"]["withdraw"]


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

    def test_unrelated_output_and_non_rehearsal_http_port_fail_closed(self):
        with self.assertRaises(ValueError):
            GOVERNANCE["event_messages"](f"id 1 34 prefix@wrong-topic@K@{EVENT_ID}@id@9", EVENT_ID)
        for origin in ("https://127.0.0.1:28800", "http://127.0.0.1:15173", "http://127.0.0.1:28800#x",
                       "http://example.org:28800"):
            with self.assertRaises(ValueError):
                GOVERNANCE["check_origin"](origin)


if __name__ == "__main__":
    unittest.main()
