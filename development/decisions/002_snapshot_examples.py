"""RFC 002 examples. Trusted, tiny fixtures only. No production decoder or store."""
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


class Examples(unittest.TestCase):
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
