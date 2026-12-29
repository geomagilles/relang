"""Lossless conversions for self-contained ReLang LocalValue messages."""

import math
from dataclasses import dataclass
from enum import Enum
from typing import Union

from google.protobuf.message import DecodeError

from ._proto.resumable_state_pb2 import LocalValue, RecordValue


class _Unit(Enum):
    UNIT = "unit"


UNIT = _Unit.UNIT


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
class Record:
    type_name: str
    fields: dict[str, object]


@dataclass(frozen=True)
class Failure:
    """A message or a structured ReLang failure with its metadata."""

    message: Union[str, Record]


def _int64(value: int) -> int:
    if type(value) is not int:
        raise TypeError("Expected an integer")
    if not -(1 << 63) <= value < (1 << 63):
        raise ValueError("Integer outside signed 64-bit range")
    return value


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
        return LocalValue(long_value=_int64(value))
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
        if isinstance(value.message, Record):
            return LocalValue(failure=_record(value.message, remaining))
        return LocalValue(failure_message=_text(value.message))
    if type(value) is list:
        if remaining < 1:
            raise ValueError("Excessively nested ReLang value")
        result = LocalValue()
        result.list_value.SetInParent()  # An empty list still selects the oneof.
        result.list_value.elements.extend(_message(item, remaining - 2) for item in value)
        return result
    if type(value) is tuple:
        if len(value) < 2:
            raise ValueError("A product needs at least two components")
        result = LocalValue()
        result.product_value.components.extend(_message(item, remaining - 2) for item in value)
        return result
    raise TypeError(f"Unsupported ReLang value: {type(value).__name__}")


def encode(value: object) -> bytes:
    """Encode one value. Use lists for lists, tuples for products and Record for records."""
    return _encode(value, _MAX_VALUE_DEPTH)


def _encode(value: object, depth: int) -> bytes:
    try:
        return _message(value, depth).SerializeToString(deterministic=True)
    except (RecursionError, DecodeError) as exc:
        raise ValueError("Cyclic or excessively nested ReLang value") from exc


def _read_record(message: RecordValue) -> Record:
    fields = {}
    for field in message.fields:
        if field.name in fields:
            raise ValueError(f"Duplicate record field {field.name!r}")
        fields[field.name] = _read(field.value)
    return Record(message.type_name, fields)


def _read(value: LocalValue) -> object:
    kind = value.WhichOneof("value")
    if kind in ("long_value", "double_value", "string_value", "bool_value", "bytes_value"):
        return getattr(value, kind)
    if kind == "awaitable_ref":
        return HandleRef(_text(value.awaitable_ref, name=True))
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
        return _read_record(value.record_value)
    if kind == "failure":
        return Failure(_read_record(value.failure))
    if kind == "failure_message":
        return Failure(value.failure_message)
    if kind == "list_value":
        return [_read(item) for item in value.list_value.elements]
    if kind == "product_value":
        return tuple(_read(item) for item in value.product_value.components)
    raise ValueError("Expected a self-contained LocalValue")


def _decode_managed(data: bytes) -> object:
    """A trusted runner may describe handles, even within nested values."""
    if type(data) is not bytes:
        raise TypeError("Expected LocalValue bytes")
    try:
        return _read(LocalValue.FromString(data))
    except DecodeError as exc:
        raise ValueError("Malformed LocalValue") from exc


def decode(data: bytes) -> object:
    """Decode a canonical LocalValue, rejecting handle references and unknown fields."""
    value = _decode_managed(data)
    if _encode(value, 100) != data:
        raise ValueError("Noncanonical LocalValue")
    return value
