"""Validate the shared mobile wire examples with a Draft 2020-12 JSON Schema validator."""

import copy
import json
import unittest
from pathlib import Path

from jsonschema import Draft202012Validator


ROOT = Path(__file__).resolve().parent


class MobileContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.schema = json.loads((ROOT / "protocol.schema.json").read_text())
        cls.example = json.loads((ROOT / "examples" / "gallery-selection.json").read_text())

    def validator(self, name):
        return Draft202012Validator({"$defs": self.schema["$defs"], "$ref": f"#/$defs/{name}"})

    def test_shared_examples_match_wire_types(self):
        Draft202012Validator.check_schema(self.schema)
        for field, name in (("turn", "TurnCommand"), ("event", "RunEvent"),
                            ("snapshot", "RunSnapshot"), ("error", "RunError")):
            with self.subTest(field=field):
                self.validator(name).validate(self.example[field])
                Draft202012Validator(self.schema).validate(self.example[field])

    def test_queued_run_receipt_does_not_require_an_event_yet(self):
        receipt = {"schemaVersion": 1, "runId": "r1", "status": "queued", "lastSequence": 0}
        self.validator("RunReceipt").validate(receipt)
        Draft202012Validator(self.schema).validate(receipt)

    def test_event_payload_must_match_its_discriminator(self):
        event = dict(self.example["event"], type="text.delta")
        self.assertFalse(self.validator("RunEvent").is_valid(event))

    def test_client_cannot_send_unsupported_version_or_zero_position(self):
        for change in ("version", "position"):
            command = copy.deepcopy(self.example["turn"])
            if change == "version":
                command["schemaVersion"] = 2
            else:
                command["selectedRefs"][0]["position"] = 0
            with self.subTest(change=change):
                self.assertFalse(self.validator("TurnCommand").is_valid(command))

    def test_event_and_snapshot_cursors_have_distinct_lower_bounds(self):
        event = dict(self.example["event"], seq=0)
        self.assertFalse(self.validator("RunEvent").is_valid(event))
        snapshot = dict(self.example["snapshot"], throughSequence=-1)
        self.assertFalse(self.validator("RunSnapshot").is_valid(snapshot))
        snapshot["throughSequence"] = 0
        self.validator("RunSnapshot").validate(snapshot)


if __name__ == "__main__":
    unittest.main()
