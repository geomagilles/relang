"""Lossless conversions for self-contained ReLang LocalValue messages."""

import base64
import hashlib
import json
import math
import uuid
from dataclasses import dataclass
from enum import Enum
from types import MappingProxyType
from typing import Mapping, Optional

from google.protobuf.message import DecodeError

from ._proto.resumable_state_pb2 import LocalValue, MapValue, RecordValue


class _Unit(Enum):
    UNIT = "unit"


UNIT = _Unit.UNIT
_PAYMENT_ACTIONS = ("payments.charge", "payments.transfer")


@dataclass(frozen=True)
class HandleRef:
    """An opaque, execution-local reference in managed output. Never a reply value."""

    operation_id: str


@dataclass(frozen=True)
class Duration:
    millis: int


@dataclass(frozen=True)
class Timestamp:
    millis: int


@dataclass(frozen=True)
class Json:
    """The original JSON text, including whitespace and number spellings."""

    text: str


@dataclass(frozen=True)
class Map:
    """An ordered, read-only mapping with the declared key type even when empty."""

    key_type: type
    entries: Mapping

    def __post_init__(self):
        if self.key_type is not int and self.key_type is not str:
            raise TypeError("Expected int or str as the ReLang map key type")
        if not isinstance(self.entries, Mapping):
            raise TypeError("Expected a mapping")
        copied = dict(self.entries)
        if any(type(key) is not self.key_type for key in copied):
            raise TypeError("Unexpected ReLang map key type")
        object.__setattr__(self, "entries", MappingProxyType(copied))


@dataclass(frozen=True)
class Record:
    type_name: str
    fields: dict[str, object]


@dataclass(frozen=True)
class Failure:
    """A runtime failure with its variant, operation identity and metadata."""

    message: Record

    def __repr__(self):
        if not isinstance(self.message, Record):
            return "Failure(<invalid>)"
        meta = self.message.fields.get("meta")
        identity = meta.fields.get("id") if isinstance(meta, Record) else None
        return f"Failure({self.message.type_name!r}, id={identity!r})"

    def __eq__(self, other):
        if not isinstance(other, Failure):
            return NotImplemented
        # A shared child may be reachable along exponentially many paths.
        pending = [(self, other)]
        seen = set()
        while pending:
            left, right = pending.pop()
            if left is right:
                continue
            if type(left) is not type(right):
                return False
            if isinstance(left, Failure):
                pair = (id(left), id(right))
                if pair in seen:
                    continue
                seen.add(pair)
                pending.append((left.message, right.message))
            elif isinstance(left, Record):
                if left.type_name != right.type_name or left.fields.keys() != right.fields.keys():
                    return False
                pending.extend((value, right.fields[key]) for key, value in left.fields.items())
            elif isinstance(left, list):
                if len(left) != len(right):
                    return False
                pending.extend(zip(left, right))
            elif left != right:
                return False
        return True

    @classmethod
    def dispatch(cls, execution_id: str, operation_id: str, failed_at: int, action: str, reason: str, *,
                 parent_execution_id: Optional[str] = None):
        """Create a failed step reply for a specific dispatch. Retain the same observation on replay."""
        return cls._action(execution_id, operation_id, failed_at, action, "dispatch",
                           Record("DispatchError", {"reason": _text(reason)}), parent_execution_id)

    @classmethod
    def payment(cls, execution_id: str, operation_id: str, failed_at: int, action: str, reason: str, *,
                 parent_execution_id: Optional[str] = None):
        """Report a payment provider outage. A business decline is a successful Record."""
        if action not in _PAYMENT_ACTIONS:
            raise ValueError("Unknown payment action")
        return cls._action(execution_id, operation_id, failed_at, action, "payments",
                           Record("ProviderUnavailable", {"reason": _text(reason)}), parent_execution_id)

    @classmethod
    def http(cls, execution_id: str, operation_id: str, failed_at: int, error: Record, *,
             parent_execution_id: Optional[str] = None):
        """Report an HttpStatus, InvalidResponse or InvalidRequest for a linked GET."""
        _validate_http_error(error)
        return cls._action(execution_id, operation_id, failed_at, "http.get", "http", error, parent_execution_id)

    @classmethod
    def _action(cls, execution_id, operation_id, failed_at, action, family, error, parent_execution_id):
        _text(execution_id, name=True)
        _text(operation_id, name=True)
        _text(action, name=True)
        # Match ReLangFailure.dispatch, including Java String.length() for non-BMP names.
        length = len(execution_id.encode("utf-16-le")) // 2
        key = f"{length}:{execution_id}{operation_id}/ActionFailed/operation-failure"
        digest = hashlib.md5(key.encode("utf-8"), usedforsecurity=False).digest()
        if parent_execution_id is not None:
            _text(parent_execution_id, name=True)
        ref = Record("ExecutionRef", {"executionId": execution_id, "functionName": None,
                                      "parentExecutionId": parent_execution_id})
        meta = Record("FailureMeta", {"execution": ref, "failedAt": Timestamp(_int64(failed_at)),
                                      "id": str(uuid.UUID(bytes=digest, version=3)), "sourceId": operation_id})
        return cls(Record("ActionFailed", {"actionError": error,
                                            "actionName": action, "actionType": family, "meta": meta}))


def _validate_http_error(error: Record):
    if not isinstance(error, Record) or type(error.fields) is not dict:
        raise ValueError("Expected HTTP error record")
    fields = error.fields
    if error.type_name == "InvalidRequest" and fields.keys() == {"reason"} and type(fields["reason"]) is str:
        return
    if (error.type_name == "InvalidResponse" and fields.keys() == {"message", "partialData"}
            and type(fields["message"]) is str and (fields["partialData"] is None or type(fields["partialData"]) is bytes)):
        return
    if error.type_name == "HttpStatus" and fields.keys() == {"status", "statusText", "headers", "body"}:
        status = fields["status"]
        headers = fields["headers"]
        if (type(status) is int and 100 <= status <= 599 and not 200 <= status < 300
                and type(fields["statusText"]) is str and (fields["body"] is None or type(fields["body"]) is bytes)
                and isinstance(headers, Json) and type(headers.text) is str):
            # Preserve every header, including repeated keys. Tuples distinguish objects from arrays.
            entries = json.loads(headers.text, object_pairs_hook=tuple)
            if type(entries) is tuple and all(type(v) is str or type(v) is list and all(type(s) is str for s in v)
                                              for _, v in entries):
                return
    raise ValueError("Invalid HTTP action error")


def _failure_id(record: Record) -> str:
    if not isinstance(record, Record) or type(record.fields) is not dict:
        raise ValueError("Expected a failure record")
    meta = record.fields.get("meta")
    if not isinstance(meta, Record) or meta.type_name != "FailureMeta" or set(meta.fields) != {
            "id", "sourceId", "execution", "failedAt"} or not isinstance(meta.fields["failedAt"], Timestamp):
        raise ValueError("Invalid failure metadata")
    ref = meta.fields["execution"]
    if not isinstance(ref, Record) or ref.type_name != "ExecutionRef" or set(ref.fields) != {
            "executionId", "functionName", "parentExecutionId"}:
        raise ValueError("Invalid execution reference")
    for value in (meta.fields["sourceId"], ref.fields["executionId"], meta.fields["id"]):
        if type(value) is not str or not value.strip():
            raise ValueError("Missing failure identity")
    return meta.fields["id"]


_FAILURE_FIELDS = {
    "ActionFailed": {"meta", "actionType", "actionName", "actionError"},
    "ActionTimedOut": {"meta", "actionType", "actionName", "timeout"},
    "ActionCanceled": {"meta", "actionType", "actionName", "canceledAt", "reason"},
    "FunctionFailed": {"meta", "functionName", "childExecutionId", "cause"},
    "FunctionTimedOut": {"meta", "functionName", "timeout"},
    "FunctionCanceled": {"meta", "functionName", "canceledAt"},
    "FunctionPanicked": {"meta", "functionName", "childExecutionId", "panicId"},
    "AndFailed": {"meta", "cause"},
    "OrFailed": {"meta", "causes"},
    "CompensationFailed": {"meta", "original", "failures"},
}


def _validate_failure(record: Record):
    fields = record.fields
    if fields.keys() != _FAILURE_FIELDS.get(record.type_name):
        raise ValueError("Unknown failure or incorrect fields")
    _failure_id(record)
    execution = fields["meta"].fields["execution"].fields
    for name in ("functionName", "parentExecutionId"):
        if execution[name] is not None:
            _text(execution[name], name=True)
    for name in ("actionType", "functionName", "childExecutionId", "panicId"):
        if name in fields:
            _text(fields[name], name=True)
    if "panicId" in fields:
        encoded = base64.urlsafe_b64encode(fields["childExecutionId"].encode()).rstrip(b"=").decode()
        if fields["panicId"] != "p1." + encoded:
            raise ValueError("Panic belongs to another execution")
    if fields.get("actionName") is not None:
        _text(fields["actionName"], name=True)
    if "actionError" in fields:
        error = fields["actionError"]
        tags = {"host": ("HostError",), "dispatch": ("DispatchError",)}.get(fields["actionType"], ())
        if fields["actionType"] == "payments" and fields["actionName"] in _PAYMENT_ACTIONS:
            tags = ("ProviderUnavailable", "InvalidRequest")
        if fields["actionType"] == "http" and fields["actionName"] == "http.get":
            _validate_http_error(error)
        elif not isinstance(error, Record) or error.type_name not in tags or error.fields.keys() != {"reason"} \
                or type(error.fields["reason"]) is not str:
            raise ValueError("Invalid action error")
    if "timeout" in fields and (not isinstance(fields["timeout"], Duration) or fields["timeout"].millis <= 0):
        raise ValueError("Invalid timeout")
    if "canceledAt" in fields and not isinstance(fields["canceledAt"], Timestamp):
        raise ValueError("Invalid cancellation time")
    if "reason" in fields:
        reason = fields["reason"]
        if not isinstance(reason, Record) or reason.type_name != "CancellationReason" or reason.fields.keys() != {"code"} \
                or reason.fields["code"] not in ("requested", "parent", "owner", "compensation"):
            raise ValueError("Invalid cancellation reason")
    if "cause" in fields or "causes" in fields:
        causes = fields.get("causes", [fields.get("cause")])
        expected = execution["executionId"]
        if type(causes) is not list or ("causes" in fields and len(causes) < 2):
            raise ValueError("Invalid causes")
        for cause in causes:
            if not isinstance(cause, Failure):
                raise ValueError("Invalid cause")
            _failure_id(cause.message)
            if "childExecutionId" not in fields and cause.message.fields["meta"].fields[
                    "execution"].fields["executionId"] != expected:
                raise ValueError("Wrong cause execution")
    if "failures" in fields:
        if fields["original"] is not None and not isinstance(fields["original"], Failure):
            raise ValueError("Invalid original failure")
        if type(fields["failures"]) is not list or not fields["failures"]:
            raise ValueError("Missing corrections")
        corrections = set()
        for entry in fields["failures"]:
            if not isinstance(entry, Record) or entry.type_name != "CompensationError" \
                    or entry.fields.keys() != {"operationId", "cause"} or not isinstance(entry.fields["cause"], Failure):
                raise ValueError("Invalid correction")
            _text(entry.fields["operationId"], name=True)
            key = _failure_id(entry.fields["cause"].message)
            if key in corrections:
                raise ValueError("Duplicate correction")
            corrections.add(key)


def _edges(record, convert):
    fields = record.fields.copy()
    if record.type_name == "AndFailed":
        if set(fields) != {"meta", "cause"}:
            raise ValueError("Missing decisive cause")
        fields["cause"] = convert(fields["cause"])
    elif record.type_name == "OrFailed":
        if set(fields) != {"meta", "causes"} or type(fields["causes"]) is not list or len(fields["causes"]) < 2:
            raise ValueError("Invalid race causes")
        fields["causes"] = [convert(cause) for cause in fields["causes"]]
    return Record(record.type_name, fields)


def _pack_failure(failure: Failure) -> Record:
    # Each edge refers to a previously listed node. Reusing an operand takes one more ID.
    nodes = {}
    seen = set()
    active = set()

    def visit(item):
        if not isinstance(item, Failure) or id(item) in active:
            raise ValueError("Invalid or cyclic failure")
        key = _failure_id(item.message)
        if id(item) not in seen:
            _validate_failure(item.message)
            active.add(id(item))
            node = _edges(item.message, visit)
            if nodes.setdefault(key, node) != node:
                raise ValueError("Conflicting failure identity")
            active.remove(id(item))
            seen.add(id(item))
        return key

    root = nodes.pop(visit(failure))
    if nodes:
        root.fields["$nodes"] = list(nodes.values())
    return root


def _unpack_failure(root: Record) -> Failure:
    _failure_id(root)
    if root.type_name not in ("AndFailed", "OrFailed"):
        _validate_failure(root)
        return Failure(root)
    nodes = {}

    def resolve(key):
        if type(key) is not str or key not in nodes:
            raise ValueError("Unknown or cyclic failure reference")
        return nodes[key]

    records = root.fields.pop("$nodes", None)
    if type(records) is not list:
        raise ValueError("Missing failure graph")
    for record in records:
        key = _failure_id(record)
        if key in nodes:
            raise ValueError("Duplicate failure identity")
        nodes[key] = Failure(_edges(record, resolve))
    result = Failure(_edges(root, resolve))
    if _pack_failure(result).fields.get("$nodes") != records:
        raise ValueError("Unreachable or unordered failure evidence")
    return result


def _int64(value: int) -> int:
    if type(value) is not int:
        raise TypeError("Expected an integer")
    if not -(1 << 63) <= value < (1 << 63):
        raise ValueError("Integer outside signed 64-bit range")
    return value


def _integer(value: int) -> LocalValue:
    if -(1 << 63) <= value < (1 << 63):
        return LocalValue(long_value=value)
    # Reserve one sign bit. For negatives count the bits below the sign extension.
    bits = (value if value >= 0 else ~value).bit_length()
    return LocalValue(big_integer_value=value.to_bytes(bits // 8 + 1, "big", signed=True))


def _text(value: str, *, name: bool = False) -> str:
    if type(value) is not str:
        raise TypeError("Expected a string")
    if name and not value.strip():
        raise ValueError("Empty identifier")
    return value


# Reserve space in protobuf's 100-message budget for the enclosing checkpoint,
# map entry, handle and reply. Records also have a field message per child.
_MAX_VALUE_DEPTH = 96


def _record(record: Record, remaining: int) -> RecordValue:
    if remaining < 1:
        raise ValueError("Excessively nested ReLang value")
    result = RecordValue(type_name=_text(record.type_name, name=True))
    if type(record.fields) is not dict:
        raise TypeError("Record fields must be a dict")
    for key, value in record.fields.items():
        result.fields.add(name=_text(key, name=True), value=_message(value, remaining - 3))
    return result


def _message(value: object, remaining: int) -> LocalValue:
    if remaining < 0:
        raise ValueError("Cyclic or excessively nested ReLang value")
    if isinstance(value, HandleRef):
        raise ValueError("A managed handle cannot be transferred to another event")
    if value is None:
        return LocalValue(none_value=True)
    if value is UNIT:
        return LocalValue(unit_value=True)
    if type(value) is bool:
        return LocalValue(bool_value=value)
    if type(value) is int:
        return _integer(value)
    if type(value) is float:
        # StateValueCodec normalizes all NaN payloads, including nested values.
        return LocalValue(double_value=math.nan if math.isnan(value) else value)
    if type(value) is str:
        return LocalValue(string_value=value)
    if type(value) is bytes:
        return LocalValue(bytes_value=value)
    if isinstance(value, Duration):
        return LocalValue(duration_millis=_int64(value.millis))
    if isinstance(value, Timestamp):
        return LocalValue(timestamp_millis=_int64(value.millis))
    if isinstance(value, Json):
        return LocalValue(json_text=_text(value.text))
    if isinstance(value, Record):
        return LocalValue(record_value=_record(value, remaining))
    if isinstance(value, Failure):
        if not isinstance(value.message, Record):
            raise TypeError("Expected a structured failure")
        return LocalValue(failure=_record(_pack_failure(value), remaining))
    if isinstance(value, Map):
        if remaining < 1:
            raise ValueError("Excessively nested ReLang value")
        result = LocalValue()
        result.map_value.key_kind = MapValue.INT if value.key_type is int else MapValue.STRING
        for key, item in value.entries.items():
            result.map_value.entries.add(key=_message(key, remaining - 3),
                                         value=_message(item, remaining - 3))
        return result
    if type(value) is list:
        if remaining < 1:
            raise ValueError("Excessively nested ReLang value")
        result = LocalValue()
        result.list_value.SetInParent()  # An empty list still selects the oneof.
        result.list_value.elements.extend(_message(item, remaining - 2) for item in value)
        return result
    if type(value) is tuple:
        if len(value) != 2:
            raise ValueError("A product needs exactly two components")
        result = LocalValue()
        result.product_value.components.extend(_message(item, remaining - 2) for item in value)
        return result
    raise TypeError(f"Unsupported ReLang value: {type(value).__name__}")


def encode(value: object) -> bytes:
    """Encode one value. Use lists for lists, pairs for products and Record for records."""
    return _encode(value, _MAX_VALUE_DEPTH)


def _check_failure_ids(value):
    pending = [value]
    identities = {}
    seen = set()
    while pending:
        item = pending.pop()
        if id(item) in seen:
            continue
        seen.add(id(item))
        if isinstance(item, Failure):
            if not isinstance(item.message, Record):
                raise TypeError("Expected a structured failure")
            key = _failure_id(item.message)
            # Compare direct edges without recursively expanding shared causes.
            node = _edges(item.message, lambda child: _failure_id(child.message))
            if identities.setdefault(key, node) != node:
                raise ValueError("Conflicting failure identity")
            pending.append(item.message)
        elif isinstance(item, Record):
            pending.extend(item.fields.values())
        elif isinstance(item, Map):
            pending.extend(item.entries.values())
        elif isinstance(item, (list, tuple)):
            pending.extend(item)


def _encode(value: object, depth: int) -> bytes:
    try:
        message = _message(value, depth)
        _check_failure_ids(value)
        return message.SerializeToString(deterministic=True)
    except (RecursionError, DecodeError) as exc:
        raise ValueError("Cyclic or excessively nested ReLang value") from exc


def _read_record(message: RecordValue, bits: Optional[int]) -> Record:
    fields = {}
    for field in message.fields:
        if field.name in fields:
            raise ValueError(f"Duplicate record field {field.name!r}")
        fields[field.name] = _read(field.value, bits)
    return Record(message.type_name, fields)


def _read(value: LocalValue, bits: Optional[int]) -> object:
    kind = value.WhichOneof("value")
    if kind in ("double_value", "string_value", "bool_value", "bytes_value"):
        return getattr(value, kind)
    if kind in ("long_value", "big_integer_value"):
        number = value.long_value
        if kind == "big_integer_value":
            payload = value.big_integer_value
            if bits is not None and len(payload) > bits // 8 + 1:
                raise ValueError("Integer exceeds magnitude limit")
            # A leading byte is redundant if the top two bytes fit in one signed byte.
            if len(payload) <= 8 or int.from_bytes(payload[:2], "big", signed=True) in range(-128, 128):
                raise ValueError("Noncanonical large integer")
            number = int.from_bytes(payload, "big", signed=True)
        if bits is not None and number.bit_length() > bits:
            raise ValueError("Integer exceeds magnitude limit")
        return number
    if kind == "awaitable_ref":
        return HandleRef(_text(value.awaitable_ref, name=True))
    if kind in ("unit_value", "none_value") and not getattr(value, kind):
        raise ValueError("Invalid unit or absence marker")
    if kind == "unit_value":
        return UNIT
    if kind == "none_value":
        return None
    if kind == "timestamp_millis":
        return Timestamp(value.timestamp_millis)
    if kind == "duration_millis":
        return Duration(value.duration_millis)
    if kind == "json_text":
        return Json(value.json_text)
    if kind == "record_value":
        return _read_record(value.record_value, bits)
    if kind == "failure":
        return _unpack_failure(_read_record(value.failure, bits))
    if kind == "failure_message":
        raise ValueError("A failure needs an originating operation")
    if kind == "map_value":
        mapping = value.map_value
        key_type = {MapValue.INT: int, MapValue.STRING: str}.get(mapping.key_kind)
        if key_type is None:
            raise ValueError("Unknown ReLang map key type")
        entries = {}
        for entry in mapping.entries:
            key = _read(entry.key, bits)
            if type(key) is not key_type or key in entries:
                raise ValueError("Invalid or duplicate ReLang map key")
            entries[key] = _read(entry.value, bits)
        return Map(key_type, entries)
    if kind == "list_value":
        return [_read(item, bits) for item in value.list_value.elements]
    if kind == "product_value":
        if len(value.product_value.components) != 2:
            raise ValueError("A product needs exactly two components")
        return tuple(_read(item, bits) for item in value.product_value.components)
    raise ValueError("Expected a self-contained LocalValue")


def _decode_managed(data: bytes, magnitude_bits: Optional[int] = None) -> object:
    """A trusted runner may describe handles, even within nested values."""
    if type(data) is not bytes:
        raise TypeError("Expected LocalValue bytes")
    try:
        # Protobuf merges duplicate fields and preserves unknown fields. Neither
        # is canonical, including within a record containing a managed handle.
        message = LocalValue.FromString(data)
        message.DiscardUnknownFields()
        if message.SerializeToString(deterministic=True) != data:
            raise ValueError("Noncanonical LocalValue")
        result = _read(message, magnitude_bits)
        _check_failure_ids(result)
        return result
    except DecodeError as exc:
        raise ValueError("Malformed LocalValue") from exc


def decode(data: bytes, *, magnitude_bits: Optional[int] = None) -> object:
    """Decode a canonical LocalValue, rejecting handle references and unknown fields."""
    if magnitude_bits is not None and (type(magnitude_bits) is not int or magnitude_bits <= 0):
        raise ValueError("Expected a positive magnitude limit")
    value = _decode_managed(data, magnitude_bits)
    if _encode(value, 100) != data:
        raise ValueError("Noncanonical LocalValue")
    return value
