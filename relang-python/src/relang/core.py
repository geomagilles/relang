"""Drive one compiled ReLang step at a time. The caller owns persistence and dispatch."""

from dataclasses import dataclass
from typing import Optional, Sequence

from google.protobuf.message import DecodeError

from . import values
from ._native import ClosedError, LibraryError, Native, NativeError
from ._proto import step_pb2 as step

__all__ = ["Module", "Response", "Command", "ClosedError", "LibraryError", "NativeError"]


@dataclass(frozen=True)
class Command:
    operation_id: str
    action: str
    argument: object


@dataclass(frozen=True)
class Response:
    """Save state and the newly issued commands together before invoking any provider."""

    state: bytes
    commands: tuple[Command, ...]
    execution_id: str
    module_id: str
    created_at: int
    position: str
    blockers: tuple[str, ...]
    awaited_handle_id: Optional[str]
    result: object
    wire: bytes

    @property
    def done(self) -> bool:
        """A completed program can itself return None."""
        return self.position in ("result", "canceled")


def _response(wire: bytes) -> Response:
    try:
        message = step.StepResponse.FromString(wire)
        state = message.state
        position = state.WhichOneof("position")
        if not position or not state.execution_id or not state.module_id or not state.HasField("created_at"):
            raise ValueError("Missing state or execution identity")
        commands = tuple(
            Command(values._text(c.operation_id, name=True), values._text(c.action, name=True),
                    values.decode(c.argument.SerializeToString()))
            for c in message.commands
        )
        result = values.decode(state.result.SerializeToString()) if position == "result" else None
        return Response(
            state=state.SerializeToString(deterministic=True),
            commands=commands,
            execution_id=state.execution_id,
            module_id=state.module_id,
            created_at=state.created_at,
            position=position,
            blockers=tuple(state.blockers),
            awaited_handle_id=state.checkpoint.awaited_handle_id if position == "checkpoint" else None,
            result=result,
            wire=wire,
        )
    except (DecodeError, ValueError) as exc:
        raise LibraryError("Malformed native step response") from exc


def _sequence(items: Sequence) -> Sequence:
    if not isinstance(items, (list, tuple)):
        raise TypeError("Expected a list or tuple")
    return items


def _blockers(items: Sequence[str]) -> list[str]:
    return [values._text(item, name=True) for item in _sequence(items)]


def _event(state: bytes, now_millis: int) -> step.StepRequest:
    if type(state) is not bytes:
        raise TypeError("Expected serialized StepState bytes")
    if len(state) > 16 * 1024 * 1024:
        raise NativeError(-6, "StepState exceeds 16 MiB")
    try:
        saved = step.StepState.FromString(state)
    except DecodeError as exc:
        raise NativeError(-2, "Malformed StepState") from exc
    return step.StepRequest(state=saved, now_millis=values._int64(now_millis))


# Locals and early completions can be saved under a step envelope, checkpoint,
# frame/handle and map entry. Apply the same budget before deferred starts.
_STEP_VALUE_DEPTH = 94


class Module:
    """A thread-confined compiled module. Supply UTC milliseconds for each event."""

    def __init__(self, bytecode: bytes, library=None):
        if type(bytecode) is not bytes:
            raise TypeError("Expected compiled module bytes")
        self._native = Native(library)
        try:
            self._handle = self._native.load(bytecode)
        except BaseException:
            self._native.close()
            raise

    def __enter__(self) -> "Module":
        self._native.__enter__()
        return self

    def __exit__(self, *exc):
        self.close()

    @property
    def closed(self) -> bool:
        return self._native.closed

    def close(self) -> None:
        if not self.closed:
            try:
                self._native.unload(self._handle)
            finally:
                self._native.close()

    def validate(self, state: bytes) -> None:
        """Check compatibility and integrity without resuming or emitting commands."""
        self._native.validate(self._handle, state)

    def _send(self, request: step.StepRequest) -> Response:
        data = request.SerializeToString(deterministic=True)
        return _response(self._native.step(self._handle, data))

    def start(self, execution_id: str, arguments: Sequence[object] = (), *, now_millis: int = 0,
              blockers: Sequence[str] = (), defer_start: bool = False) -> Response:
        """Start the selected entry. Positional arguments are accepted only at start."""
        if type(defer_start) is not bool:
            raise TypeError("defer_start must be a bool")
        request = step.StepRequest(
            start=values._text(execution_id, name=True), now_millis=values._int64(now_millis),
            blockers=_blockers(blockers), defer_start=defer_start,
        )
        for argument in _sequence(arguments):
            request.arguments.add().ParseFromString(values._encode(argument, _STEP_VALUE_DEPTH))
        return self._send(request)

    def complete(self, state: bytes, operation_id: str, value: object, *, now_millis: int = 0) -> Response:
        """Deliver one value or values.Failure correlated by operation ID."""
        request = _event(state, now_millis)
        request.completion.operation_id = values._text(operation_id, name=True)
        # An early reply may be retained inside the step envelope and checkpoint.
        request.completion.value.ParseFromString(values._encode(value, _STEP_VALUE_DEPTH))
        return self._send(request)

    def resume(self, state: bytes, *, now_millis: int = 0) -> Response:
        request = _event(state, now_millis)
        request.resume.SetInParent()
        return self._send(request)

    def cancel(self, state: bytes, *, now_millis: int = 0) -> Response:
        request = _event(state, now_millis)
        request.cancel.SetInParent()
        return self._send(request)

    def set_blockers(self, state: bytes, blockers: Sequence[str], *, now_millis: int = 0) -> Response:
        """Replace the blocker list. Clearing it requires a separate resume to run the entry."""
        request = _event(state, now_millis)
        request.set_blockers.CopyFrom(step.SetBlockers(blockers=_blockers(blockers)))
        return self._send(request)
