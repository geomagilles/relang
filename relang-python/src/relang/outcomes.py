"""Integer limits and structured guest outcomes shared by the two clients."""

import base64
import re
from dataclasses import dataclass
from typing import Optional

from ._proto import resumable_state_pb2 as state


@dataclass(frozen=True)
class IntegerProfile:
    magnitude_bits: int = 1 << 20
    numeric_input_bytes: int = 1 << 20
    snapshot_bytes: int = 1 << 24

    def __post_init__(self):
        for limit in (self.magnitude_bits, self.numeric_input_bytes, self.snapshot_bytes):
            if type(limit) is not int or not 0 < limit < 1 << 31:
                raise ValueError("Integer profile requires positive limits up to 2147483647")

    def _json(self):
        return dict(accountingVersion=1, magnitudeBits=str(self.magnitude_bits),
                    numericInputBytes=str(self.numeric_input_bytes), snapshotBytes=str(self.snapshot_bytes))

    def _proto(self):
        return state.IntegerProfile(accounting_version=1, magnitude_bits=self.magnitude_bits,
                                    numeric_input_bytes=self.numeric_input_bytes, snapshot_bytes=self.snapshot_bytes)


_IDENTIFIER = r"[A-Za-z_][A-Za-z0-9_]*"
_RECORD_PATH = re.compile(rf"\$(?:\.\.\.|(?:\.{_IDENTIFIER}|\[(?:0|[1-9][0-9]*)\])*)")
_RECORD_TYPE = re.compile(rf"(\[*){_IDENTIFIER}(?:\.{_IDENTIFIER})*\??((?:\]\??)*)")


def _valid_record_error(text):
    if type(text) is not str or len(text) > 512:
        return False
    path, _, rest = text.partition(" expected ")
    expected, _, observed = rest.partition(" observed ")
    if not _RECORD_PATH.fullmatch(path) or observed not in {
        "object", "array", "string", "number", "boolean", "null", "missing", "malformed"
    }:
        return False
    if expected == "...":
        return True
    match = _RECORD_TYPE.fullmatch(expected)
    return match is not None and len(match[1]) == match[2].count("]")


@dataclass(frozen=True)
class Panic:
    panic_id: str
    code: str
    module: str
    start_utf16: int
    end_utf16: int
    record_error: Optional[str] = None

    def _check(self, execution_id):
        encoded = base64.urlsafe_b64encode(execution_id.encode()).rstrip(b"=").decode()
        if (self.panic_id != "p1." + encoded or type(self.module) is not str
                or any(c in self.module for c in ("\\", ":", "\x00"))
                or any(not part.strip() or part in (".", "..") for part in self.module.split("/"))
                or self.code not in {
                    "INTEGER_ZERO_DIVISOR", "TIME_ZERO_DIVISOR", "TIME_OVERFLOW", "INVALID_REQUEST",
                    "NONFINITE_JSON", "INVALID_NUMERIC_CAST", "LIST_BOUNDS", "INVALID_RECORD_CAST", "ABSENT_OPTIONAL",
                    "INVALID_CONCURRENCY", "OVERLAPPING_LIMITS"
                } or type(self.start_utf16) is not int or type(self.end_utf16) is not int
                or (self.code == "INVALID_RECORD_CAST" and
                    (self.end_utf16 != self.start_utf16 + 2 or not _valid_record_error(self.record_error)))
                or (self.code != "INVALID_RECORD_CAST" and self.record_error is not None)
                or (self.code in ("INVALID_CONCURRENCY", "OVERLAPPING_LIMITS")
                    and self.end_utf16 != self.start_utf16 + len("concurrency"))
                or (self.code in ("LIST_BOUNDS", "ABSENT_OPTIONAL") and self.end_utf16 != self.start_utf16 + 1)
                or not 0 <= self.start_utf16 < self.end_utf16 < 1 << 31):
            raise ValueError("Invalid panic record")
        return self


@dataclass(frozen=True)
class ResourceDiagnostic:
    kind: str
    bound: int
    location: Optional[str]
    disposition: str

    def __post_init__(self):
        if (self.kind not in ("bits", "input", "snapshot") or type(self.bound) is not int
                or not 0 < self.bound < 1 << 64 or self.disposition not in ("reject", "retain", "suspend")):
            raise ValueError("Invalid resource diagnostic")


@dataclass(frozen=True)
class PolicyError:
    family: str
    operation: str
    setting: str
    location: Optional[str]

    def __post_init__(self):
        if not (self.family and self.operation and self.setting):
            raise ValueError("Incomplete policy error")
