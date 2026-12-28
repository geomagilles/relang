"""RFC 003 examples. Trusted, tiny fixtures only. No production decoder or store."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

LIMIT = 1 << 63
LEFT = (1 << 64) - 1


def large(n):
    if -LIMIT <= n < LIMIT:
        raise ValueError("compact only")
    bits = (n if n >= 0 else ~n).bit_length() + 1
    return n.to_bytes((bits + 7) // 8, "big", signed=True)


def decode(payload):
    value = int.from_bytes(payload, "big", signed=True)
    if large(value) != payload:
        raise ValueError("redundant sign extension")
    return value


def admit(reader, version, semantics):
    if (version, semantics) != reader:
        raise ValueError("incompatible")


def encode(n, codec):
    payload = large(n)
    if codec == "json":
        return json.dumps({"$int": payload.hex()}).encode()
    # LocalValue field 17, wire type 2. Fixture lengths fit one byte.
    return b"\x8a\x01" + bytes([len(payload)]) + payload


def recover():
    # The file models the committed generation. The reply is still in the inbox.
    state = json.loads(Path("live").read_text())
    raw = Path("operand").read_bytes()
    if state["codec"] == "json":
        payload = bytes.fromhex(json.loads(raw)["$int"])
    else:
        payload = raw[3:]
        assert raw[:3] == b"\x8a\x01" + bytes([len(payload)])
    assert state["pending"] == "op1" and state["sent"] == ["op1"]
    result = decode(payload) + state["reply"]
    print(result if abs(result).bit_length() <= state["bits"] else "ResourceLimit")


def response_kind(state, commands, diagnostic):
    if state is not None and diagnostic is None:
        return "commit"
    if state is None and not commands and diagnostic in ("retain", "reject", "suspend"):
        return diagnostic
    raise ValueError("invalid step response")


def fenced_result(canceled, overdue, remaining, owner="Running"):
    if owner in ("Failed", "Canceled", "Panicked"):
        return "ActionCanceled"
    if canceled:
        return "ActionCanceled"
    if overdue:
        return "ActionTimedOut"
    return "retry" if remaining else "ActionFailed"


def disposition(result):
    if result == "EventRefused":
        return "rejected"
    if result in ("PROGRAM_FAILED", "INTEGRITY_FAULT", "TRANSPORT_LIMIT"):
        return "quarantined"
    return "pending"


def next_event(inputs):
    return min((event for event in inputs if event["state"] == "pending"),
               key=lambda event: event["ordinal"])


def tick_can_expire(event, ledger):
    prefix = ledger[:event["ledgerThrough"]]
    return not prefix or prefix[-1] == "safe"


class Examples(unittest.TestCase):
    def test_step(self):
        self.assertEqual(response_kind("checkpoint", ["A", "B"], None), "commit")
        for disposition in ["retain", "reject", "suspend"]:
            self.assertEqual(response_kind(None, [], disposition), disposition)
            self.assertRaises(ValueError, response_kind, None, ["B"], disposition)
            self.assertRaises(ValueError, response_kind, "state", [], disposition)
        self.assertRaises(ValueError, response_kind, None, [], None)

    def test_host_only_updates(self):
        checkpoint = b"full"
        budget = len(checkpoint)
        host = dict(profile=dict(bits=64, input=20), blockers=[], ledger=[])
        spawn = dict(spawnProfile=host["profile"].copy())
        host["ledger"].append("send A")
        host["blockers"].append(("A", "bits", 65))
        host["ledger"].append("send B")
        host["blockers"].extend([("B", "input", 21), ("C", "unknown", None)])
        host["profile"]["bits"] = 128
        restored = json.loads(json.dumps(host))
        remaining = [op for op, kind, needed in restored["blockers"]
                     if kind == "unknown" or restored["profile"][kind] < needed]
        self.assertEqual(remaining, ["B", "C"])
        self.assertEqual(spawn["spawnProfile"]["bits"], 64)
        self.assertEqual(restored["ledger"], ["send A", "send B"])
        restored["lifecycle"] = "Canceled"
        self.assertEqual(len(checkpoint), budget)

    def test_recovery_records(self):
        self.assertEqual(disposition("INVALID_REQUEST"), "pending")
        self.assertEqual(disposition("EventRefused"), "rejected")
        for fault in ("PROGRAM_FAILED", "INTEGRITY_FAULT", "TRANSPORT_LIMIT"):
            self.assertEqual(disposition(fault), "quarantined")
        self.assertEqual(fenced_result(False, False, 1, "Completed"), "retry")
        self.assertEqual(fenced_result(False, False, 1, "Canceled"), "ActionCanceled")
        for owner in ("Completed", "Canceled", "Failed", "Panicked"):
            terminal = {}
            for arrival in ["reserved", "late"]:
                terminal.setdefault("op", dict(owner=owner, value=LEFT, arrival=arrival))
            self.assertEqual(len(terminal), 1)
            self.assertEqual(terminal["op"]["value"], LEFT)
        action = json.loads(json.dumps(dict(deadline=100, attemptLimit=2)))
        for now, expected in [(99, "retry"), (100, "ActionTimedOut"), (101, "ActionTimedOut")]:
            self.assertEqual(fenced_result(False, now >= action["deadline"],
                                           action["attemptLimit"] - 1, "Completed"), expected)
        self.assertEqual(fenced_result(True, False, 2), "ActionCanceled")
        self.assertEqual(fenced_result(True, True, 0), "ActionCanceled")
        self.assertEqual(fenced_result(True, False, 1), "ActionCanceled")
        self.assertEqual(fenced_result(False, True, 0), "ActionTimedOut")
        self.assertEqual(fenced_result(False, False, 0), "ActionFailed")
        self.assertEqual(fenced_result(False, False, 1), "retry")
        ledger = ["uncertain"]
        old_tick = dict(ledgerThrough=len(ledger))
        ledger.append("safe")
        self.assertFalse(tick_can_expire(old_tick, ledger))
        self.assertTrue(tick_can_expire(dict(ledgerThrough=len(ledger)), ledger))
        for first, second in [("tick", "reply"), ("reply", "tick")]:
            host = dict(runner=dict(moduleSha256="a" * 64, original="runtime2"),
                        checkpoint=None, start=dict(bits=64, clock=17),
                        profile=dict(bits=128), inputs=[first, second],
                        policy=dict(setting="deadline"), outbox=[])
            restored = json.loads(json.dumps(host))
            request = {**restored["start"], **restored["profile"], "clock": 86405000}
            self.assertEqual(request, dict(bits=128, clock=86405000))
            self.assertEqual(restored["runner"], host["runner"])
            self.assertEqual(restored["policy"]["setting"], "deadline")
            events = [dict(ordinal=i, state="pending", kind=kind, ledgerThrough=1)
                      for i, kind in enumerate(restored["inputs"], 4)]
            self.assertEqual(next_event(events[::-1])["kind"], first)
            tick = next(event for event in events if event["kind"] == "tick")
            self.assertFalse(tick_can_expire(tick, ["uncertain", "success"]))
            self.assertTrue(tick_can_expire(tick, ["safe", "uncertain"]))
            match = dict(ordinal=3, state="pending", kind="match", acceptedAt=5000)
            events.extend([dict(ordinal=1, state="buffered"), dict(ordinal=2, state="rejected"), match])
            self.assertEqual(next_event(events), match)
            match["state"] = "consumed"
            self.assertEqual(next_event(events)["kind"], first)
            restored["outbox"].append(dict(operationId="B", body="arg", acknowledgedAt=None))
            restored["checkpoint"] = "next"
            command = json.loads(json.dumps(restored))["outbox"][0]
            self.assertEqual(command["body"], "arg")
            self.assertIsNone(command["acknowledgedAt"])

    def test_action_schema(self):
        rfc = Path(__file__).with_name("003-arbitrary-integer-snapshots.md").read_text()
        action = rfc.split("Action   {", 1)[1].split("}", 1)[0]
        for field in ("intent:Ref", "resultContract:Ref", "deadline:millis?", "bindingId:string"):
            self.assertIn(field, action)
        blobs = {"intent": b"dispatch fixture", "resultContract": b"ReLang-dispatch-result/1"}
        def ref(value):
            return dict(size=str(len(value)), sha256=hashlib.sha256(value).hexdigest())

        def valid(record):
            return (record.get("actionName") == "pay"
                    and record.get("bindingId") == "dispatch/pay"
                    and all(record.get(key) == ref(value) for key, value in blobs.items()))

        self.assertIn("string action_name = 1", rfc)
        self.assertIn("actionName:string,", action)
        self.assertIn('"TRANSPORT_LIMIT"', rfc)
        self.assertIn("transportBound:count?", rfc)
        refs = {key: ref(value) for key, value in blobs.items()}
        refs["bindingId"] = "dispatch/pay"
        refs["actionName"] = "pay"
        self.assertFalse(valid({**refs, "actionName": None}))
        self.assertTrue(valid(json.loads(json.dumps(refs))))
        self.assertFalse(valid({**refs, "bindingId": "host/pay"}))
        for key in refs:
            self.assertFalse(valid({k: v for k, v in refs.items() if k != key}))
            self.assertFalse(valid({**refs, key: ref(b"corrupt")}))

    def test_wire(self):
        for n, expected in [(LIMIT, "008000000000000000"),
                            (-LIMIT - 1, "ff7fffffffffffffff"),
                            (LEFT, "00ffffffffffffffff"),
                            (LEFT + 1, "010000000000000000")]:
            payload = bytes.fromhex(expected)
            self.assertEqual(large(n), payload)
            self.assertEqual(decode(payload), n)
        for payload in [b"", b"\x00", b"\xff", b"\x80" + bytes(7),
                        b"\x00" + large(LEFT), b"\xff" + large(-LIMIT - 1)]:
            self.assertRaises(ValueError, decode, payload)

    def test_small_only(self):
        for reader in [(1, "legacy"), (2, "exact")]:
            admit(reader, *reader)
            for candidate in [(1, "legacy"), (2, "exact"), (2, "legacy"),
                              (1, "exact"), (3, "exact")]:
                if candidate != reader:
                    self.assertRaises(ValueError, admit, reader, *candidate)

    def test_cutover(self):
        for codec in ["json", "proto"]:
            with self.subTest(codec=codec), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                (root / "operand").write_bytes(encode(LEFT, codec))
                for name, bits in [("live", 64), ("candidate", 65)]:
                    (root / name).write_text(json.dumps(dict(
                        codec=codec, bits=bits, pending="op1", sent=["op1"], reply=1)))
                for expected in ["ResourceLimit", str(LEFT + 1)]:
                    if expected != "ResourceLimit":
                        os.replace(root / "candidate", root / "live")
                    actual = subprocess.check_output(
                        [sys.executable, str(Path(__file__).resolve()), "recover"],
                        cwd=root, text=True)
                    self.assertEqual(actual.strip(), expected)


if __name__ == "__main__":
    if sys.argv[1:] == ["recover"]:
        recover()
    else:
        unittest.main()
