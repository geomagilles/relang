"""Drive one compiled ReLang step at a time. The caller owns persistence and dispatch."""

from dataclasses import dataclass, replace
from typing import Mapping, Optional, Sequence

from google.protobuf.empty_pb2 import Empty
from google.protobuf.message import DecodeError
from google.protobuf.unknown_fields import UnknownFieldSet

from . import values
from ._native import ClosedError, LibraryError, Native, NativeError
from ._proto import step_pb2 as step
from .outcomes import IntegerProfile, Panic, PolicyError, ResourceDiagnostic

__all__ = ["Module", "Response", "Command", "Spawn", "Settlement", "Timer", "TimerFired", "SignalMatched",
           "Control", "IntegerProfile", "Panic",
           "PolicyError", "ResourceDiagnostic", "ClosedError", "LibraryError", "NativeError"]


@dataclass(frozen=True)
class Control:
    """Supply the current locked manifest projection when hosting durable steps."""

    generation: int = 1
    revision: int = 1
    lifecycle: str = "Running"
    blocker_ids: tuple[str, ...] = ()
    canceled_operation_ids: tuple[str, ...] = ()
    fault_code: Optional[str] = None
    withdrawable_operation_ids: tuple[str, ...] = ()
    uncertain_operation_ids: tuple[str, ...] = ()

    def _proto(self):
        for number in (self.generation, self.revision):
            if type(number) is not int or not 0 < number < 1 << 64:
                raise ValueError("Expected positive control generation and revision")
        for ids in (self.blocker_ids, self.canceled_operation_ids, self.withdrawable_operation_ids,
                    self.uncertain_operation_ids):
            checked = {values._text(item, name=True) for item in ids}
            if tuple(sorted(checked, key=lambda s: s.encode("utf-16-be"))) != ids:
                raise ValueError("Expected sorted unique control IDs")
        if set(self.uncertain_operation_ids).intersection(self.withdrawable_operation_ids):
            raise ValueError("An uncertain operation cannot be withdrawn as unsent")
        return step.Control(uncertain_operation_ids=self.uncertain_operation_ids, generation=self.generation, revision=self.revision, lifecycle=self.lifecycle,
                            blocker_ids=self.blocker_ids, canceled_operation_ids=self.canceled_operation_ids,
                            withdrawable_operation_ids=self.withdrawable_operation_ids, fault_code=self.fault_code)


@dataclass(frozen=True)
class Command:
    operation_id: str
    action: str
    argument: object
    binding_version: Optional[str] = None
    max_attempts: Optional[int] = None
    delay_millis: Optional[int] = None
    timeout_millis: Optional[int] = None
    deadline_millis: Optional[int] = None

    @classmethod
    def _from_dispatch(cls, dispatch, argument):
        if dispatch.is_spawn or dispatch.HasField("spawn_profile"):
            raise ValueError("A spawn cannot be dispatched as an action")
        timeout = dispatch.timeout_millis if dispatch.HasField("timeout_millis") else None
        deadline = dispatch.deadline_millis if dispatch.HasField("deadline_millis") else None
        if (timeout is None) != (deadline is None) or (timeout is not None and timeout <= 0):
            raise ValueError("Invalid dispatch deadline")
        attempts = dispatch.max_attempts if dispatch.HasField("max_attempts") else None
        delay = dispatch.delay_millis if dispatch.HasField("delay_millis") else None
        if dispatch.action == "http.get" and (type(argument) is not str or not argument.strip()):
            raise ValueError("Invalid GET argument")
        if dispatch.action in values._PAYMENT_ACTIONS or dispatch.action == "http.get":
            binding = "http-v1" if dispatch.action == "http.get" else "payments-v1"
            if (dispatch.binding_version != binding or timeout is None or attempts is None or attempts < 1
                    or delay is None or delay < 0 or (delay > 0 and not 2 <= attempts <= 1024)):
                raise ValueError("Invalid action binding or policy")
        elif dispatch.binding_version or attempts is not None or delay is not None:
            raise ValueError("Unknown action binding")
        return cls(values._text(dispatch.operation_id, name=True), values._text(dispatch.action, name=True),
                   argument, dispatch.binding_version or None, attempts, delay, timeout, deadline)


@dataclass(frozen=True)
class Spawn:
    """A committed child intent. The operation ID is also the child execution ID."""

    operation_id: str
    function: str
    arguments: tuple[object, ...]
    profile: IntegerProfile
    ordinal: int
    cancellation_requested: bool
    timeout_millis: Optional[int] = None
    deadline_millis: Optional[int] = None

    @classmethod
    def _from_operation(cls, operation, profile):
        command = operation.command
        timeout = command.timeout_millis if command.HasField("timeout_millis") else None
        deadline = command.deadline_millis if command.HasField("deadline_millis") else None
        if (timeout is None) != (deadline is None) or (
                timeout is not None and (timeout <= 0 or operation.created_at + timeout != deadline)):
            raise ValueError("Invalid child deadline")
        if (not command.is_spawn or command.spawn_profile != profile._proto()
                or not command.argument.HasField("list_value") or operation.ordinal < 0
                or operation.reply_digest or command.binding_version
                or command.HasField("max_attempts") or command.HasField("delay_millis")):
            raise ValueError("Invalid spawn intent or profile")
        arguments = values.decode(command.argument.SerializeToString(), magnitude_bits=profile.magnitude_bits)
        return cls(values._text(command.operation_id, name=True), values._text(command.action, name=True),
                   tuple(arguments), profile, operation.ordinal, operation.cancellation_requested, timeout, deadline)


@dataclass(frozen=True)
class Timer:
    operation_id: str
    deadline_millis: int


@dataclass(frozen=True)
class TimerFired:
    operation_id: str
    fired_at: int


@dataclass(frozen=True)
class SignalMatched:
    signal_id: str
    operation_id: str
    matched_at: Optional[int] = None  # retained only for terminal panic replay


@dataclass(frozen=True)
class Settlement:
    operation_id: str
    value: object


@dataclass(frozen=True)
class Response:
    """Persist settlements and fence terminal outcomes even when no snapshot fits."""

    wire: bytes
    execution_id: str
    position: str
    state: Optional[bytes] = None
    commands: tuple[Command, ...] = ()
    module_id: Optional[str] = None
    created_at: Optional[int] = None
    blockers: tuple[str, ...] = ()
    awaited_handle_id: Optional[str] = None
    result: object = None
    settled_actions: tuple[Settlement, ...] = ()
    panic: Optional[Panic] = None
    resource_limit: Optional[ResourceDiagnostic] = None
    invalid_policy: Optional[PolicyError] = None
    event_refused: Optional[str] = None
    invalid_reply: Optional[str] = None
    join_resolution_time: Optional[int] = None
    timers: tuple[Timer, ...] = ()
    withdrawn_timer_ids: tuple[str, ...] = ()
    settled_timer: Optional[TimerFired] = None
    reconciliation_ready: bool = False
    accepted_signal_id: Optional[str] = None
    next_signal_match: Optional[SignalMatched] = None
    settled_signal: Optional[SignalMatched] = None
    spawns: tuple[Spawn, ...] = ()
    child_cancellation_ids: tuple[str, ...] = ()

    @property
    def done(self) -> bool:
        """A completed program can itself return None."""
        return self.position in ("result", "canceled", "panic")


def _frame(message) -> bytes:
    if message.ByteSize() > (1 << 31) - 9:
        raise NativeError(-8, "Step exceeds the ABI transport limit")
    data = message.SerializeToString(deterministic=True)
    return b"RLS3" + len(data).to_bytes(4, "big") + data


def _wire_order(data, descriptor):
    # Protobuf does not define a cross-language order for map keys. Compare
    # raw entries as a multiset so duplicate keys cannot disappear on parse.
    fields, entries = [], []
    for field in UnknownFieldSet(Empty.FromString(data)):
        number, kind, value = field.field_number, field.wire_type, field.data
        spec = descriptor.fields_by_number.get(number)
        if kind == 2 and spec and spec.message_type:
            if spec.message_type.GetOptions().map_entry:
                entries.append((number, value))
                value = None
            elif spec.name in ("state", "checkpoint", "frames"):
                value = _wire_order(value, spec.message_type)
        fields.append((number, kind, value))
    return fields, sorted(entries)


def _check_wire(data, message):
    message.DiscardUnknownFields()
    canonical = message.SerializeToString(deterministic=True)
    if data != canonical and (len(data) != len(canonical) or
                              _wire_order(data, message.DESCRIPTOR) != _wire_order(canonical, message.DESCRIPTOR)):
        raise ValueError("Noncanonical step message")


def _panic(record, execution_id) -> Panic:
    if not record.HasField("start_utf16") or not record.HasField("end_utf16"):
        raise ValueError("Missing panic location")
    return Panic(record.panic_id, record.code, record.module,
                 record.start_utf16, record.end_utf16,
                 record.record_error if record.HasField("record_error") else None)._check(execution_id)


def _next_signal_match(state: step.StepState) -> Optional[SignalMatched]:
    """Project one candidate from the committed queues. The runtime rechecks eligibility."""
    if not state.HasField("checkpoint") or state.blockers or state.reconciliation_ready:
        return None
    oldest = {}
    for receive in state.receives:
        if not receive.withdrawn and not receive.resolution_order and not receive.HasField("canceled_at"):
            oldest.setdefault(values._text(receive.type, name=True), values._text(receive.operation_id, name=True))
    for signal in state.signals:
        if not signal.consumed_by and signal.type in oldest:
            return SignalMatched(values._text(signal.id, name=True), oldest[signal.type])
    return None


def _signal_key(value):
    """Match Java record and map equality while keeping primitive protobuf tags distinct."""
    kind = value.WhichOneof("value")
    if kind in ("record_value", "failure"):
        record = getattr(value, kind)
        return kind, record.type_name, tuple(sorted((f.name, _signal_key(f.value)) for f in record.fields))
    if kind == "map_value":
        entries = value.map_value.entries
        return kind, value.map_value.key_kind, tuple(sorted((e.key.SerializeToString(), _signal_key(e.value))
                                                            for e in entries))
    if kind == "product_value":
        return kind, tuple(map(_signal_key, value.product_value.components))
    if kind == "list_value":
        return kind, tuple(map(_signal_key, value.list_value.elements))
    return kind, value.SerializeToString()


def _child_cancellation_ids(state: step.StepState) -> tuple[str, ...]:
    # A timeout resolves the parent handle but its cancellation still needs delivery.
    return tuple(values._text(op.command.operation_id, name=True) for op in state.operations
                 if op.command.is_spawn and op.cancellation_requested)


def _response(wire: bytes, profile: IntegerProfile, execution_id: str, validating=False,
              *, admission: Optional[step.SignalAccepted] = None) -> Response:
    try:
        if wire[:4] != b"RLS3" or int.from_bytes(wire[4:8], "big") != len(wire) - 8:
            raise ValueError("Invalid ABI 3 frame")
        message = step.StepResponse.FromString(wire[8:])
        _check_wire(wire[8:], message)
        fields = {field.name for field, _ in message.ListFields()}
        if fields == {"resource_limit"}:
            limit = message.resource_limit
            bound = {"bits": profile.magnitude_bits, "input": profile.numeric_input_bytes,
                     "snapshot": profile.snapshot_bytes}.get(limit.kind)
            if bound != limit.bound:
                raise ValueError("Resource diagnostic disagrees with profile")
            diagnostic = ResourceDiagnostic(limit.kind, bound, limit.location if limit.HasField("location") else None,
                                            limit.disposition)
            return Response(wire, execution_id, "resource_limit", resource_limit=diagnostic)
        if validating:
            if fields != {"validated"}:
                raise ValueError("Unexpected validation response")
            return Response(wire, execution_id, "validated")
        if fields == {"invalid_policy"}:
            policy = message.invalid_policy
            error = PolicyError(policy.family, policy.operation, policy.setting,
                                policy.location if policy.HasField("location") else None)
            return Response(wire, execution_id, "invalid_policy", invalid_policy=error)
        if fields == {"event_refused"} and message.event_refused in ("INVALID_EVENT", "REJECTED_COMPLETION"):
            return Response(wire, execution_id, "event_refused", event_refused=message.event_refused)
        if fields == {"invalid_reply"}:
            return Response(wire, execution_id, "invalid_reply", invalid_reply=message.invalid_reply)

        def decoded(value):
            return values.decode(value.SerializeToString(), magnitude_bits=profile.magnitude_bits)

        settlements = tuple(Settlement(values._text(c.operation_id, name=True), decoded(c.value))
                            for c in message.settled_actions)
        if len({s.operation_id for s in settlements}) != len(settlements):
            raise ValueError("Duplicate settlement")
        fields.discard("settled_actions")
        if admission is not None:
            receipts = [s for s in message.state.signals if s.id == admission.signal_id]
            if (fields != {"state", "accepted_signal_id"} or settlements
                    or message.accepted_signal_id != admission.signal_id
                    or message.state.execution_id != admission.execution_id
                    or len(receipts) != 1 or receipts[0].type != admission.type
                    or receipts[0].value.record_value.type_name != admission.type
                    or _signal_key(receipts[0].value) != _signal_key(admission.value)):
                raise ValueError("Missing or mismatched signal acknowledgement")
            fields.remove("accepted_signal_id")
        if fields == {"terminal_panic", "settled_signal"} and not settlements:
            event = message.settled_signal
            if not event.HasField("matched_at"):
                raise ValueError("Missing signal matching time")
            match = SignalMatched(values._text(event.signal_id, name=True),
                                  values._text(event.operation_id, name=True), event.matched_at)
            return Response(wire, execution_id, "panic", panic=_panic(message.terminal_panic, execution_id),
                            settled_signal=match)
        if fields == {"terminal_panic", "settled_timer"} and not settlements:
            event = message.settled_timer
            if not event.HasField("fired_at"):
                raise ValueError("Missing timer firing time")
            return Response(wire, execution_id, "panic", panic=_panic(message.terminal_panic, execution_id),
                            settled_timer=TimerFired(values._text(event.operation_id, name=True), event.fired_at))
        if fields == {"terminal_panic"} or (settlements and fields == {"terminal_panic", "join_resolution_time"}):
            time = message.join_resolution_time if message.HasField("join_resolution_time") else None
            return Response(wire, execution_id, "panic", panic=_panic(message.terminal_panic, execution_id),
                            settled_actions=settlements, join_resolution_time=time)
        if "state" not in fields or fields - {"state", "commands", "timers", "withdrawn_timer_ids"}:
            raise ValueError("Missing or conflicting response alternatives")
        state = message.state
        position = state.WhichOneof("position")
        if (not position or state.execution_id != execution_id or not state.module_id
                or not state.HasField("created_at") or state.integer_profile != profile._proto()):
            raise ValueError("Missing or mismatched state, identity or profile")
        timers = tuple(Timer(values._text(t.operation_id, name=True), t.deadline_millis) for t in message.timers)
        withdrawn = tuple(values._text(op, name=True) for op in message.withdrawn_timer_ids)
        if len({t.operation_id for t in timers}.union(withdrawn)) != len(timers) + len(withdrawn):
            raise ValueError("Duplicate timer command")
        if timers and position != "checkpoint":
            raise ValueError("Unexpected timer registration")
        if position == "panic" and (message.commands or state.blockers):
            raise ValueError("Panic cannot dispatch work or remain blocked")
        if len({c.operation_id for c in message.commands}) != len(message.commands):
            raise ValueError("Duplicate command")
        children = {op.command.operation_id: op for op in state.operations if op.command.is_spawn}
        spawns, commands = [], []
        for command in message.commands:
            if command.is_spawn or command.operation_id in children:
                child = children.get(command.operation_id)
                if child is None or child.command != command:
                    raise ValueError("Spawn disagrees with saved intent")
                spawns.append(Spawn._from_operation(child, profile))
            else:
                commands.append(Command._from_dispatch(command, decoded(command.argument)))
        result = decoded(state.result) if position == "result" else None
        return Response(
            state=state.SerializeToString(deterministic=True),
            commands=tuple(commands),
            spawns=tuple(spawns),
            child_cancellation_ids=_child_cancellation_ids(state),
            timers=timers,
            withdrawn_timer_ids=withdrawn,
            reconciliation_ready=state.reconciliation_ready,
            accepted_signal_id=message.accepted_signal_id or None,
            next_signal_match=_next_signal_match(state),
            execution_id=state.execution_id,
            module_id=state.module_id,
            created_at=state.created_at,
            position=position,
            blockers=tuple(state.blockers),
            awaited_handle_id=state.checkpoint.awaited_handle_id if position == "checkpoint" else None,
            result=result,
            wire=wire,
            settled_actions=settlements,
            panic=_panic(state.panic, execution_id) if position == "panic" else None,
        )
    except (DecodeError, ValueError) as exc:
        raise LibraryError("Malformed native step response") from exc


def _sequence(items: Sequence) -> Sequence:
    if not isinstance(items, (list, tuple)):
        raise TypeError("Expected a list or tuple")
    return items


def _saved_state(state: bytes, profile: Optional[IntegerProfile]) -> step.StepState:
    if type(state) is not bytes:
        raise TypeError("Expected serialized StepState bytes")
    if len(state) > (1 << 31) - 1:
        raise NativeError(-8, "StepState exceeds the ABI transport limit")
    try:
        saved = step.StepState.FromString(state)
        _check_wire(state, saved)
    except (DecodeError, ValueError) as exc:
        raise NativeError(-2, "Malformed StepState") from exc
    if profile is not None and saved.integer_profile != profile._proto():
        raise NativeError(-3, "Missing or mismatched integer profile")
    return saved


def _event(state: bytes, now_millis: int, profile: IntegerProfile, control: Optional[Control]) -> step.StepRequest:
    saved = _saved_state(state, profile)
    if control is None:
        if saved.reconciliation_ready:
            raise ValueError("Reconciliation requires the current control projection")
        # The request authorizes event processing. The saved position fences guest re-entry.
        canceled = (op.command.operation_id for op in saved.operations if op.cancellation_requested)
        control = Control(canceled_operation_ids=tuple(sorted(canceled, key=lambda s: s.encode("utf-16-be"))))
    return step.StepRequest(state=saved, now_millis=values._int64(now_millis), control=control._proto())


# Locals and early completions can be saved under a step envelope, checkpoint,
# frame/handle and map entry. Apply the same budget before deferred starts.
_STEP_VALUE_DEPTH = 94
_MISSING = object()


class Module:
    """A thread-confined compiled module. Supply UTC milliseconds for each event."""

    def __init__(self, bytecode: bytes, library=None, *, profile: IntegerProfile = IntegerProfile(),
                 child_timeouts: Optional[Mapping[str, int]] = None):
        if type(bytecode) is not bytes:
            raise TypeError("Expected compiled module bytes")
        if not isinstance(profile, IntegerProfile):
            raise TypeError("Expected IntegerProfile")
        if profile.snapshot_bytes > 1 << 24:
            raise ValueError("The step transport supports snapshots up to 16 MiB")
        self._profile = profile
        self._child_timeouts = tuple((values._text(name, name=True), values._int64(timeout))
                                     for name, timeout in child_timeouts.items()) if child_timeouts is not None else ()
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
        _saved_state(state, self._profile)
        self._native.validate(self._handle, state)

    def _send(self, request: step.StepRequest) -> Response:
        request.integer_profile.CopyFrom(self._profile._proto())
        if not request.validate_only:
            for name, timeout in self._child_timeouts:
                request.child_timeouts.add(function=name, timeout_millis=timeout)
        wire = self._native.step(self._handle, _frame(request))
        response = _response(wire, self._profile, request.start or request.state.execution_id, request.validate_only,
                             admission=request.signal_accepted if request.HasField("signal_accepted") else None)
        # A terminal panic can omit the snapshot. A closed owner can keep its
        # previous snapshot when the compacted ledger exceeds the byte budget.
        # Settlements remain authoritative in both cases.
        panic_without_state = response.panic is not None and response.state is None
        if not panic_without_state and not response.settled_actions:
            return response
        settled = {item.operation_id: item.value for item in response.settled_actions}
        cancellations = set(response.child_cancellation_ids)
        ordered = []
        for operation in request.state.operations:
            if not operation.command.is_spawn:
                continue
            child = operation.command.operation_id
            value = settled.get(child)
            timed_out = isinstance(value, values.Failure) and value.message.type_name == "FunctionTimedOut"
            pending = not operation.reply_digest and child not in settled
            if child in cancellations or timed_out or panic_without_state and (pending or operation.cancellation_requested):
                ordered.append(child)
                cancellations.discard(child)
        ordered.extend(child for child in response.child_cancellation_ids if child in cancellations)
        return replace(response, child_cancellation_ids=tuple(ordered))

    def start(self, execution_id: str, arguments: Sequence[object] = (), *, now_millis: int = 0,
              control: Control = Control(), defer_start: bool = False, validate_only: bool = False) -> Response:
        """Use validate_only for pre-admission checks. Execution requires an admitted start."""
        if type(defer_start) is not bool or type(validate_only) is not bool:
            raise TypeError("Expected boolean start options")
        if validate_only and (defer_start or control != Control()):
            raise ValueError("Validation cannot defer or use an admitted control projection")
        request = step.StepRequest(
            start=values._text(execution_id, name=True), now_millis=values._int64(now_millis),
            control=step.Control(lifecycle="Running") if validate_only else control._proto(),
            defer_start=defer_start, validate_only=validate_only,
        )
        for argument in _sequence(arguments):
            request.arguments.add().ParseFromString(values._encode(argument, _STEP_VALUE_DEPTH))
        return self._send(request)

    def pending_spawns(self, state: bytes) -> tuple[Spawn, ...]:
        """Inspect pending child intents, including cancellation requests, without advancing the parent."""
        parent = _saved_state(state, self._profile)
        self._native.validate(self._handle, state)
        pending = []
        for operation in parent.operations:
            if operation.command.is_spawn and not operation.reply_digest:
                # Parent migration leaves the original child profile on the intent.
                saved = operation.command.spawn_profile
                profile = IntegerProfile(saved.magnitude_bits, saved.numeric_input_bytes, saved.snapshot_bytes)
                pending.append(Spawn._from_operation(operation, profile))
        return tuple(pending)

    def child_cancellation_ids(self, state: bytes) -> tuple[str, ...]:
        """Recover committed child cancellation requests, including resolved deadlines."""
        parent = _saved_state(state, self._profile)
        self._native.validate(self._handle, state)
        return _child_cancellation_ids(parent)

    def tick(self, state: bytes, fired_at: int, *, now_millis: int, control: Optional[Control] = None,
             excluded_operation_ids: Sequence[str] = ()) -> Response:
        """Deliver an explicit deadline tick for all eligible children and actions."""
        request = _event(state, now_millis, self._profile, control)
        request.tick.fired_at = values._int64(fired_at)
        request.tick.excluded_operation_ids.extend(values._text(item, name=True)
                                                   for item in _sequence(excluded_operation_ids))
        return self._send(request)

    def start_child(self, parent_state: bytes, operation_id: str, *, now_millis: int = 0,
                    control: Control = Control(), defer_start: bool = False) -> Response:
        """Under the host's creation fence, start only an absent, eligible child of the locked parent."""
        if type(defer_start) is not bool:
            raise TypeError("Expected a boolean defer_start")
        operation_id = values._text(operation_id, name=True)
        # A parent migration must not change the child's selected profile.
        parent = _saved_state(parent_state, None)
        self._native.validate(self._handle, parent_state)
        operation = next((op for op in parent.operations if op.command.operation_id == operation_id), None)
        if operation is None or operation.cancellation_requested:
            raise ValueError("No eligible child intent")
        intent = Spawn._from_operation(operation, self._profile)
        origin = step.ChildOrigin(parent_id=parent.execution_id, ordinal=intent.ordinal, function=intent.function)
        return self._send(step.StepRequest(start=operation_id, child=origin, now_millis=values._int64(now_millis),
                                           control=control._proto(), defer_start=defer_start,
                                           arguments=operation.command.argument.list_value.elements))

    def cancel_child(self, child_state: bytes, *, now_millis: int = 0,
                     control: Optional[Control] = None) -> Response:
        """Cancel an existing child only after committing its parent's cancellation request."""
        request = _event(child_state, now_millis, self._profile, control)
        if not request.state.HasField("child"):
            raise ValueError("Expected a child state")
        request.cancel.SetInParent()
        request.canceled_by_parent = True
        return self._send(request)

    def report_child(self, state: bytes, operation_id: str, value: object = _MISSING, *,
                     panic_id: Optional[str] = None, canceled_at: Optional[int] = None,
                     now_millis: int = 0, control: Optional[Control] = None) -> Response:
        """Report a committed child result, panic or effective cancellation to its parent."""
        if sum((value is not _MISSING, panic_id is not None, canceled_at is not None)) != 1:
            raise ValueError("Expected exactly one child outcome")
        request = _event(state, now_millis, self._profile, control)
        event = request.child_reported
        event.operation_id = values._text(operation_id, name=True)
        if panic_id is not None:
            event.panic_id = values._text(panic_id, name=True)
        elif canceled_at is not None:
            event.canceled_at = values._int64(canceled_at)
        else:
            event.value.ParseFromString(values._encode(value, _STEP_VALUE_DEPTH))
        return self._send(request)

    def complete(self, state: bytes, operation_id: str, value: object, *, now_millis: int = 0,
                 control: Optional[Control] = None) -> Response:
        """Deliver one value or values.Failure correlated by operation ID."""
        request = _event(state, now_millis, self._profile, control)
        request.completion.operation_id = values._text(operation_id, name=True)
        request.completion.value.ParseFromString(values._encode(value, _STEP_VALUE_DEPTH))
        return self._send(request)

    def accept_signal(self, state: bytes, execution_id: str, signal_id: str, value: values.Record, *,
                      now_millis: int = 0, control: Optional[Control] = None) -> Response:
        """Queue a typed signal. Commit the returned state before acknowledging accepted_signal_id."""
        if not isinstance(value, values.Record):
            raise TypeError("Expected a signal record")
        request = _event(state, now_millis, self._profile, control)
        event = request.signal_accepted
        event.execution_id = values._text(execution_id, name=True)
        event.signal_id = values._text(signal_id, name=True)
        event.type = values._text(value.type_name, name=True)
        event.value.ParseFromString(values._encode(value, _STEP_VALUE_DEPTH))
        return self._send(request)

    def match_signal(self, state: bytes, signal_id: str, operation_id: str, *,
                     now_millis: int = 0, control: Optional[Control] = None) -> Response:
        """Consume one eligible pair and commit its resulting continuation together."""
        request = _event(state, now_millis, self._profile, control)
        request.signal_matched.signal_id = values._text(signal_id, name=True)
        request.signal_matched.operation_id = values._text(operation_id, name=True)
        return self._send(request)

    def fire_timer(self, state: bytes, operation_id: str, fired_at: int, *, now_millis: int,
                   control: Optional[Control] = None) -> Response:
        """Deliver a single observed firing at the supplied event emission time."""
        request = _event(state, now_millis, self._profile, control)
        request.timer_fired.operation_id = values._text(operation_id, name=True)
        request.timer_fired.fired_at = values._int64(fired_at)
        return self._send(request)

    def resume(self, state: bytes, *, now_millis: int = 0, control: Optional[Control] = None) -> Response:
        request = _event(state, now_millis, self._profile, control)
        request.resume.SetInParent()
        return self._send(request)
