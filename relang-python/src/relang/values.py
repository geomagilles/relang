"""Lossless conversions for self-contained ReLang LocalValue messages."""

import math
from dataclasses import dataclass
from enum import Enum
from types import MappingProxyType
from typing import Mapping, Optional, Union

from google.protobuf.message import DecodeError

from ._proto.resumable_state_pb2 import LocalValue, MapValue, RecordValue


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
    """A message or a structured ReLang failure with its metadata."""

    message: Union[str, Record]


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
        if isinstance(value.message, Record):
            return LocalValue(failure=_record(value.message, remaining))
        return LocalValue(failure_message=_text(value.message))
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


def _encode(value: object, depth: int) -> bytes:
    try:
        return _message(value, depth).SerializeToString(deterministic=True)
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
        return Failure(_read_record(value.failure, bits))
    if kind == "failure_message":
        return Failure(value.failure_message)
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
        return _read(message, magnitude_bits)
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
