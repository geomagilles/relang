import math
import os
from pathlib import Path
import struct
import unittest
from unittest.mock import patch

from relang import core, values
from relang._proto import step_pb2 as step
from relang._proto.resumable_state_pb2 import LocalValue, PanicRecord


class ValuesTest(unittest.TestCase):
    def test_child_action_failure_keeps_parent_identity(self):
        for failure in (
            values.Failure.dispatch("job", "op", 200, "read", "offline", parent_execution_id="caller"),
            values.Failure.payment("job", "op", 200, "payments.charge", "offline", parent_execution_id="caller"),
            values.Failure.http("job", "op", 200, values.Record("InvalidRequest", {"reason": "Invalid URL"}),
                                parent_execution_id="caller"),
        ):
            restored = values.decode(values.encode(failure))
            execution = restored.message.fields["meta"].fields["execution"].fields
            self.assertEqual(execution["parentExecutionId"], "caller")


    def test_http_failure_requires_the_get_error_shape(self):
        status = {"status": 404, "statusText": "Not Found", "body": b"missing",
                  "headers": values.Json('{"type":"text/plain","vary":["a","b"]}')}
        for error in (values.Record("HttpStatus", status), values.Record("HttpStatus", dict(status, body=None)),
                      values.Record("InvalidResponse", {"message": "short", "partialData": b"part"}),
                      values.Record("InvalidResponse", {"message": "empty", "partialData": None}),
                      values.Record("InvalidRequest", {"reason": "Invalid URL"})):
            failure = values.Failure.http("job", "op", 200, error)
            fields = failure.message.fields
            self.assertEqual((fields["actionType"], fields["actionName"], fields["actionError"]),
                             ("http", "http.get", error))
            for read in (values.decode, values._decode_managed):
                self.assertEqual(read(values.encode(failure)), failure)
        invalid = [values.Record("HttpStatus", dict(status, **change)) for change in (
            {"status": 200}, {"status": 600}, {"status": 404.0}, {"body": "missing"}, {"extra": True},
            {"headers": values.Json('{"x":1,"x":"ok"}')}, {"headers": values.Json('{"x":{}}')},
            {"headers": "{}"}, {"headers": values.Json("[]")}, {"headers": values.Json('{"x":["a",1]}')})]
        invalid += [values.Record("InvalidResponse", {"message": "oops", "partialData": 1}),
                    values.Record("ProviderUnavailable", {"reason": "offline"})]
        for error in invalid:
            with self.subTest(error=error), self.assertRaises(ValueError):
                values.Failure.http("job", "op", 200, error)
        for name, error in [("http.post", values.Record("HttpStatus", status))] + [
                ("http.get", error) for error in invalid]:
            fields.update(actionName=name, actionError=error)
            with self.assertRaises(ValueError):
                values.encode(failure)
            wire = LocalValue(failure=values._record(failure.message, 90)).SerializeToString()
            for read in (values.decode, values._decode_managed):
                with self.assertRaises(ValueError):
                    read(wire)

    def test_payment_failures_are_closed_by_family_name_and_reason(self):
        for action in ("payments.charge", "payments.transfer"):
            failure = values.Failure.payment("job", "op", 200, action, "offline")
            fields = failure.message.fields
            self.assertEqual(fields["actionType"], "payments")
            self.assertEqual(fields["actionError"], values.Record("ProviderUnavailable", {"reason": "offline"}))
            for tag in ("ProviderUnavailable", "InvalidRequest"):
                fields["actionError"] = values.Record(tag, {"reason": "offline"})
                for read in (values.decode, values._decode_managed):
                    self.assertEqual(read(values.encode(failure)), failure)
        with self.assertRaises(ValueError):
            values.Failure.payment("job", "op", 200, "payments.unknown", "offline")
        for name, error in (
                ("payments.unknown", values.Record("ProviderUnavailable", {"reason": "bad"})),
                ("payments.charge", values.Record("DispatchError", {"reason": "bad"})),
                ("payments.charge", values.Record("InvalidRequest", {})),
                ("payments.charge", values.Record("ProviderUnavailable", {"reason": 42})),
                ("payments.charge", values.Record("ProviderUnavailable", {"reason": "bad", "amount": 1}))):
            fields.update(actionName=name, actionError=error)
            with self.assertRaises(ValueError):
                values.encode(failure)
            wire = LocalValue(failure=values._record(failure.message, 90)).SerializeToString()
            for read in (values.decode, values._decode_managed):
                with self.assertRaises(ValueError):
                    read(wire)

    def test_map_keys_order_and_absence_survive_nested_round_trip(self):
        big = -(1 << 80)
        source = {big: None, 1: values.Map(str, {"1": [42], "$x": None})}
        item = values.Map(int, source)
        source.clear()
        wire = values.encode(item)
        for read in (values.decode, values._decode_managed):
            restored = read(wire)
            self.assertEqual(restored, item)
            self.assertEqual(list(restored.entries), [big, 1])
            self.assertIsNone(restored.entries[big])
            self.assertEqual(restored.entries[1].entries["1"], [42])
            self.assertEqual(values.encode(restored), wire)
            with self.assertRaises(TypeError):
                restored.entries[1] = None
        self.assertNotEqual(values.encode(values.Map(int, {})), values.encode(values.Map(str, {})))
        with self.assertRaises(ValueError):
            values.decode(wire, magnitude_bits=80)
        with self.assertRaises(ValueError):
            values.encode(values.Map(int, {1: values.HandleRef("job")}))
        for invalid in (True, "1", 1.0):
            with self.assertRaises(TypeError):
                values.Map(int, {invalid: None})

    def test_map_requires_explicit_absence_and_unit_markers(self):
        for marker in (LocalValue(none_value=False), LocalValue(unit_value=False)):
            raw = LocalValue()
            raw.map_value.key_kind = 1
            raw.map_value.entries.add(key=LocalValue(string_value="k"), value=marker)
            for read in (values.decode, values._decode_managed):
                with self.subTest(marker=marker, read=read), self.assertRaises(ValueError):
                    read(raw.SerializeToString())

    def test_rejects_malformed_map_values(self):
        for kind, keys in [(0, []), (3, []), (1, [1]), (2, ["a"]), (2, [1, 1]),
                           (2, [False]), (1, ["dup", "dup"]), (2, [None])]:
            raw = LocalValue()
            raw.map_value.key_kind = kind
            for key in keys:
                raw.map_value.entries.add(key=LocalValue.FromString(values.encode(key)),
                                          value=LocalValue(none_value=True))
            for read in (values.decode, values._decode_managed):
                with self.subTest(kind=kind, keys=keys), self.assertRaises(ValueError):
                    read(raw.SerializeToString())
        raw = LocalValue()
        raw.map_value.key_kind = 2
        raw.map_value.entries.add(key=LocalValue(long_value=1))
        with self.assertRaises(ValueError):
            values._decode_managed(raw.SerializeToString())

    def test_products_preserve_order_and_binary_grouping(self):
        left = ((1, 2), 3)
        right = (1, (2, 3))
        self.assertNotEqual(values.encode(left), values.encode(right))
        for pair in (left, right, ((1, 1), (None, None))):
            for read in (values.decode, values._decode_managed):
                self.assertEqual(pair, read(values.encode(pair)))

    def test_rejects_nonbinary_products_in_both_directions(self):
        for size in (0, 1, 3):
            raw = LocalValue()
            raw.product_value.SetInParent()
            for index in range(size):
                raw.product_value.components.add(long_value=index)
            for read in (values.decode, values._decode_managed):
                with self.subTest(size=size, read=read), self.assertRaises(ValueError):
                    read(raw.SerializeToString())
            with self.assertRaises(ValueError):
                values.encode(tuple(range(size)))

    def test_round_trip_preserves_types_and_record_order(self):
        record = values.Record("Item", {"z": [1, False], "a": (None, values.UNIT)})
        for item in (None, values.UNIT, False, True, 0, -(1 << 63), (1 << 63) - 1, 0.0, -0.0,
                     math.inf, -math.inf, "é🌱", "", b"", b"\0\xff", [], [record], (1, 2),
                     values.Duration(0), values.Timestamp(-1), values.Json('{ "a": 2.0 }'),
                     record, values.Failure.dispatch("job", "op", 7, "pay", "offline")):
            with self.subTest(item=item):
                data = values.encode(item)
                restored = values.decode(data)
                self.assertIs(type(restored), type(item))
                self.assertEqual(restored, item)
                self.assertEqual(values.encode(restored), data)
        self.assertEqual(list(values.decode(values.encode(record)).fields), ["z", "a"])
        self.assertNotEqual(values.encode(0.0), values.encode(-0.0))
        self.assertEqual(values.encode(42), b"\x08\x2a")

    def test_failure_wire_rejects_unknown_tags_and_malformed_action_errors(self):
        for tag, reason in (("HostError", "offline"), ("DispatchError", 17)):
            failure = values.Failure.dispatch("job", "op", 1, "read", "offline")
            failure.message.fields["actionError"] = values.Record(tag, {"reason": reason})
            with self.assertRaises(ValueError):
                values.encode(failure)
            wire = LocalValue(failure=values._record(failure.message, 90)).SerializeToString()
            for read in (values.decode, values._decode_managed):
                with self.assertRaises(ValueError):
                    read(wire)
        obsolete = values.Record("ValueFailed", {"meta": failure.message.fields["meta"]})
        with self.assertRaises(ValueError):
            values.decode(LocalValue(failure=values._record(obsolete, 90)).SerializeToString())

    def test_rejects_conflicting_identities_across_a_container(self):
        first = values.Failure.dispatch("job", "a", 1, "load", "offline")
        second = values.Failure.dispatch("job", "a", 2, "load", "offline")
        self.assertEqual(values.decode(values.encode([first, first])), [first, first])
        with self.assertRaises(ValueError):
            values.encode([first, second])
        wire = values._message([first, second], 90).SerializeToString()
        for read in (values.decode, values._decode_managed):
            with self.assertRaises(ValueError):
                read(wire)
        wrong = values.Record("FunctionPanicked", {"meta": first.message.fields["meta"], "functionName": "f",
                                                   "childExecutionId": "child", "panicId": "p1.b3RoZXI"})
        with self.assertRaises(ValueError):
            values.encode(values.Failure(wrong))

    def test_only_current_cancellation_reasons_round_trip(self):
        meta = values.Failure.dispatch("job", "op", 1, "read", "offline").message.fields["meta"]
        for reason in ("requested", "parent", "owner", "compensation", "sibling"):
            canceled = values.Failure(values.Record("ActionCanceled", {
                "meta": meta, "actionType": "dispatch", "actionName": "read", "canceledAt": values.Timestamp(1),
                "reason": values.Record("CancellationReason", {"code": reason}),
            }))
            if reason == "sibling":
                with self.assertRaises(ValueError):
                    values.encode(canceled)
                wire = LocalValue(failure=values._record(canceled.message, 90)).SerializeToString()
                for read in (values.decode, values._decode_managed):
                    with self.assertRaises(ValueError):
                        read(wire)
            else:
                self.assertEqual(values.decode(values.encode(canceled)), canceled)

    def test_shared_race_causes_are_preserved_by_identity(self):
        value = values.Failure.dispatch("job", "leaf", 0, "load", "offline")
        for i in range(35):
            meta = values.Failure.dispatch("job", str(i), i, "race", "offline").message.fields["meta"]
            value = values.Failure(values.Record("OrFailed", {"causes": [value, value], "meta": meta}))
        wire = values.encode(value)
        self.assertLess(len(wire), 32768)
        restored = values.decode(wire)
        self.assertEqual(value, restored)
        self.assertLess(len(repr(restored)), 512)
        for _ in range(35):
            left, right = restored.message.fields["causes"]
            self.assertIs(left, right)
            restored = left
        self.assertEqual(restored.message.type_name, "ActionFailed")

    def test_wrappers_compare_shared_causes_by_identity(self):
        value = values.Failure.dispatch("job", "leaf", 0, "load", "offline")
        for i in range(35):
            meta = values.Failure.dispatch("job", str(i), i, "race", "offline").message.fields["meta"]
            value = values.Failure(values.Record("OrFailed", {"causes": [value, value], "meta": meta}))
        meta = values.Failure.dispatch("job", "wrapper", 40, "run", "offline").message.fields["meta"]
        for wrapper in (
            values.Record("FunctionFailed", {"meta": meta, "functionName": "run",
                                             "childExecutionId": "forwarder", "cause": value}),
            values.Record("CompensationFailed", {"meta": meta, "original": value, "failures": [
                values.Record("CompensationError", {"operationId": "undo", "cause": value})]}),
        ):
            item = values.Failure(wrapper)
            race = values.Failure(values.Record("OrFailed", {"meta": values.Failure.dispatch(
                "job", "outer", 41, "race", "offline").message.fields["meta"],
                "causes": [item, values.decode(values.encode(item))]}))
            wire = values.encode([item, item, race])
            for read in (values.decode, values._decode_managed):
                copies = read(wire)
                self.assertEqual(values.encode(copies), wire)
                cause = copies[1].message.fields.get("cause") or copies[1].message.fields["original"]
                cause.message.fields["meta"].fields["failedAt"] = values.Timestamp(99)
                self.assertNotEqual(copies[0], copies[1])
                with self.assertRaisesRegex(ValueError, "Conflicting failure identity"):
                    values.encode(copies)

    def test_exact_integer_wire_boundaries_and_sign_octets(self):
        for number, payload in (
            (1 << 63, "008000000000000000"),
            (-(1 << 63) - 1, "ff7fffffffffffffff"),
            ((1 << 64) - 1, "00ffffffffffffffff"),
            (1 << 64, "010000000000000000"),
            (-(1 << 71), "800000000000000000"),
            (-(1 << 71) - 1, "ff7fffffffffffffffff"),
        ):
            with self.subTest(number=number):
                data = LocalValue(big_integer_value=bytes.fromhex(payload)).SerializeToString()
                self.assertEqual(values.encode(number), data)
                self.assertEqual(values.decode(data), number)
                self.assertEqual(values._decode_managed(data), number)
        for compact in (-(1 << 63), (1 << 63) - 1):
            self.assertEqual(values.encode(compact), LocalValue(long_value=compact).SerializeToString())
        huge = 1 << 16384
        item = values.Record("Big", {"numbers": [(huge, -huge), True, 1]})
        restored = values.decode(values.encode(item))
        self.assertEqual(restored, item)
        self.assertIs(restored.fields["numbers"][1], True)
        self.assertIs(type(restored.fields["numbers"][2]), int)

    def test_nested_magnitude_includes_negative_power_of_two(self):
        for number in (-128, -(1 << 63), 1 << 64, -(1 << 80)):
            data = values.encode([number])
            self.assertEqual(values.decode(data, magnitude_bits=number.bit_length()), [number])
            with self.assertRaises(ValueError):
                values.decode(data, magnitude_bits=number.bit_length() - 1)

    def test_rejects_noncanonical_large_values_on_both_routes(self):
        for payload in ("", "00", "ff", "8000000000000000", "7fffffffffffffff",
                        "00008000000000000000", "ffff7fffffffffffffff"):
            message = LocalValue(big_integer_value=bytes.fromhex(payload))
            nested = LocalValue()
            nested.list_value.elements.append(message)
            for read in (values.decode, values._decode_managed):
                with self.subTest(payload=payload, read=read), self.assertRaises(ValueError):
                    read(nested.SerializeToString())
        big = values.encode(1 << 64)
        for data in (big + big, big + values.encode(1), values.encode(1) + big,
                     big + bytes.fromhex("900101"), bytes.fromhex("088000"), big[:-1]):
            for read in (values.decode, values._decode_managed):
                with self.subTest(data=data, read=read), self.assertRaises(ValueError):
                    read(data)

    def test_nested_input_limits_include_record_fields_and_product_wrappers(self):
        for wrap, limit in ((lambda v: [v], 48), (lambda v: (v, 0), 48),
                            (lambda v: values.Record("R", {"value": v}), 32)):
            value = 1
            for _ in range(limit):
                value = wrap(value)
            self.assertEqual(value, values.decode(values.encode(value)))
            for depth in range(limit + 1, 61):
                value = wrap(value)
                with self.subTest(depth=depth), self.assertRaises(ValueError):
                    values.encode(value)

    def test_nan_uses_the_same_canonical_payload_as_the_native_codec(self):
        alternate = struct.unpack(">d", bytes.fromhex("7ff8000000000034"))[0]
        self.assertEqual(values.encode([alternate]), values.encode([math.nan]))
        self.assertTrue(math.isnan(values.decode(values.encode(alternate))))

    def test_rejects_unsupported_and_lossy_values(self):
        for item in (object(), {}, [1, {}], bytearray(), values.Duration(True), values.Json(None),
                     values.Record("User", {1: "not a field"}), values.Failure(42), values.Failure("old")):
            with self.subTest(item=item), self.assertRaises(TypeError):
                values.encode(item)
        for item in ((), (1,), values.Timestamp(1 << 63), values.Duration(-(1 << 63) - 1),
                     values.Record("", {}), values.Record("Item", {"": 0})):
            with self.subTest(item=item), self.assertRaises(ValueError):
                values.encode(item)
        cycle = []
        cycle.append(cycle)
        with self.assertRaises(ValueError):
            values.encode(cycle)

    def test_rejects_invalid_wire_values_at_any_depth(self):
        duplicate = LocalValue()
        duplicate.record_value.type_name = "Item"
        for i in range(2):
            duplicate.record_value.fields.add(name="field", value=LocalValue(long_value=i))
        nested = LocalValue()
        nested.list_value.elements.add(awaitable_ref="handle")
        for data in (b"", b"\x80", b"\x08\x01\x08\x02", b"\x08\x01\x88\x01\x01",
                     LocalValue(none_value=False).SerializeToString(),
                     LocalValue(unit_value=False).SerializeToString(),
                     duplicate.SerializeToString(), nested.SerializeToString()):
            with self.subTest(data=data), self.assertRaises(ValueError):
                values.decode(data)


class ModuleTest(unittest.TestCase):
    def test_child_cancellations_survive_missing_or_previous_snapshot(self):
        profile = core.IntegerProfile()
        state = step.StepState(module_id="build", execution_id="job", created_at=1,
                               integer_profile=profile._proto())
        state.checkpoint.awaited_handle_id = "waiting"
        for i, child in enumerate(("pending", "expired", "completed", "prior")):
            state.operations.add(command=step.Dispatch(operation_id=child, is_spawn=True),
                                 ordinal=i, reply_digest=b"done" if child == "prior" else b"")
        state.operations.add(command=step.Dispatch(operation_id="action"), ordinal=4)
        meta = values.Failure.dispatch("job", "expired", 7, "echo", "offline").message.fields["meta"]
        timeout = values.Failure(values.Record("FunctionTimedOut", {
            "meta": meta, "functionName": "child", "timeout": values.Duration(5)}))
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="INTEGER_ZERO_DIVISOR",
                            start_utf16=5, end_utf16=6)
        response = step.StepResponse(terminal_panic=panic, join_resolution_time=7)
        response.settled_actions.add(operation_id="expired", value=LocalValue.FromString(values.encode(timeout)))
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            send = native.return_value.step
            send.return_value = core._frame(response)
            result = module.tick(state.SerializeToString(), 7, now_millis=8)
            self.assertIsNone(result.state)
            self.assertEqual(result.child_cancellation_ids, ("pending", "expired", "completed"))

            response.ClearField("terminal_panic")
            response.ClearField("join_resolution_time")
            state.result.long_value = 42
            response.state.CopyFrom(state)
            send.return_value = core._frame(response)
            closed = module.tick(state.SerializeToString(), 7, now_millis=8)
            self.assertEqual(closed.child_cancellation_ids, ("expired",))

            state.checkpoint.awaited_handle_id = "completed"
            response = step.StepResponse(terminal_panic=panic, join_resolution_time=8)
            response.settled_actions.add(operation_id="completed", value=LocalValue(none_value=True))
            send.return_value = core._frame(response)
            result = module.report_child(state.SerializeToString(), "completed", None, now_millis=8)
            self.assertEqual(result.child_cancellation_ids, ("pending", "expired"))

    def test_deadlines_are_captured_and_ticks_preserve_child_cancellation_after_settlement(self):
        profile = core.IntegerProfile()
        parent = step.StepState(module_id="build", execution_id="job", created_at=1,
                                integer_profile=profile._proto())
        parent.checkpoint.awaited_handle_id = "child"
        command = step.Dispatch(operation_id="child", action="lib.echo", is_spawn=True,
                                spawn_profile=profile._proto(), timeout_millis=5, deadline_millis=6,
                                argument=LocalValue.FromString(values.encode([1])))
        parent.operations.add(command=command, ordinal=0, created_at=1)
        with patch.object(core, "Native") as native, core.Module(b"code", child_timeouts={"lib.echo": 5}) as module:
            send = native.return_value.step
            send.return_value = core._frame(step.StepResponse(state=parent, commands=[command]))
            started = module.start("job", now_millis=1)
            self.assertEqual(started.spawns, (core.Spawn("child", "lib.echo", (1,), profile, 0, False, 5, 6),))
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(list(request.child_timeouts), [step.ChildTimeout(function="lib.echo", timeout_millis=5)])
            for timeout, deadline in ((None, 6), (5, None), (0, 1), (5, 7)):
                invalid = step.StepResponse(state=parent)
                bad = invalid.state.operations[0].command
                bad.ClearField("timeout_millis")
                bad.ClearField("deadline_millis")
                bad.MergeFrom(step.Dispatch(timeout_millis=timeout, deadline_millis=deadline))
                invalid.commands.append(bad)
                with self.assertRaises(core.LibraryError):
                    core._response(core._frame(invalid), profile, "job")
            parent.operations[0].reply_digest = b"settled"
            parent.operations[0].cancellation_requested = True
            send.return_value = core._frame(step.StepResponse(state=parent))
            settled = module.tick(started.state, 6, now_millis=7)
            tick = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(tick.WhichOneof("event"), "tick")
            self.assertEqual(tick.tick.fired_at, 6)
            self.assertEqual(tick.now_millis, 7)
            self.assertEqual(settled.child_cancellation_ids, ("child",))
            self.assertEqual(module.child_cancellation_ids(settled.state), ("child",))
            self.assertEqual(module.pending_spawns(settled.state), ())

    def test_pending_spawns_include_late_cancellation_after_parent_migration(self):
        profile = core.IntegerProfile(magnitude_bits=64)
        original = core.IntegerProfile(magnitude_bits=128)
        parent = step.StepState(module_id="build", execution_id="job", created_at=1,
                                integer_profile=original._proto())
        parent.checkpoint.awaited_handle_id = "child"
        command = step.Dispatch(operation_id="child", action="http.get", is_spawn=True,
                                spawn_profile=original._proto(), argument=LocalValue.FromString(values.encode([7])))
        parent.operations.add(command=command, ordinal=2)
        response = step.StepResponse(state=parent, commands=[command])
        parsed = core._response(core._frame(response), original, "job")
        self.assertEqual(parsed.commands, ())
        self.assertEqual(parsed.spawns, (core.Spawn("child", "http.get", (7,), original, 2, False),))

        parent.integer_profile.CopyFrom(profile._proto())
        parent.operations[0].cancellation_requested = True
        parent.operations[0].cancellation_reason = "requested"
        parent.operations.add(command=step.Dispatch(operation_id="done", is_spawn=True), reply_digest=b"settled")
        parent.operations.add(command=step.Dispatch(operation_id="other", action="echo"))
        restored = core._response(core._frame(step.StepResponse(state=parent)), profile, "job")
        self.assertEqual(restored.spawns, ())
        with patch.object(core, "Native") as native, core.Module(b"code", profile=profile) as module:
            self.assertEqual(module.pending_spawns(restored.state),
                             (core.Spawn("child", "http.get", (7,), original, 2, True),))
            native.return_value.validate.assert_called_once_with(module._handle, restored.state)
            with self.assertRaises(ValueError):
                module.cancel_child(restored.state)
            native.return_value.step.assert_not_called()

        with patch.object(core, "Native") as native, core.Module(b"code", profile=original) as module:
            child = step.StepState(module_id="build", execution_id="child", created_at=2,
                                   integer_profile=original._proto(),
                                   child=step.ChildOrigin(parent_id="job", ordinal=2, function="http.get"))
            child.checkpoint.awaited_handle_id = "waiting"
            previous = child.SerializeToString()
            child.canceled.SetInParent()
            send = native.return_value.step
            send.return_value = core._frame(step.StepResponse(state=child))
            self.assertEqual(module.cancel_child(previous, now_millis=3).position, "canceled")
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(request.WhichOneof("event"), "cancel")
            self.assertTrue(request.canceled_by_parent)
            self.assertEqual(request.now_millis, 3)
            self.assertEqual(request.state.execution_id, "child")

    def test_child_start_uses_committed_arguments_and_profile_after_parent_migration(self):
        profile = core.IntegerProfile(magnitude_bits=128)
        parent = step.StepState(module_id="build", execution_id="job", created_at=1,
                                integer_profile=profile._proto())
        parent.checkpoint.awaited_handle_id = "child"
        command = step.Dispatch(operation_id="child", action="lib.echo", is_spawn=True,
                                spawn_profile=profile._proto(),
                                argument=LocalValue.FromString(values.encode([1 << 99, None])))
        parent.operations.add(command=command, ordinal=2)
        response = step.StepResponse(state=parent, commands=[command])
        parsed = core._response(core._frame(response), profile, "job")
        self.assertEqual(parsed.commands, ())
        self.assertEqual(parsed.spawns, (core.Spawn("child", "lib.echo", (1 << 99, None), profile, 2, False),))
        with patch.object(core, "Native") as native, core.Module(b"code", profile=profile) as module:
            send = native.return_value.step
            parent.integer_profile.CopyFrom(core.IntegerProfile(magnitude_bits=64)._proto())
            reply = step.StepResponse()
            reply.state.CopyFrom(step.StepState(module_id="build", execution_id="child", created_at=2,
                                                integer_profile=profile._proto(), result=LocalValue(long_value=42),
                                                child=step.ChildOrigin(parent_id="job", ordinal=2, function="lib.echo")))
            send.return_value = core._frame(reply)
            self.assertEqual(module.start_child(parent.SerializeToString(), "child", now_millis=2).result, 42)
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(request.start, "child")
            self.assertEqual(request.integer_profile, profile._proto())
            self.assertEqual(request.child, reply.state.child)
            self.assertEqual(list(request.arguments), list(command.argument.list_value.elements))
            parent.operations[0].cancellation_requested = True
            with self.assertRaises(ValueError):
                module.start_child(parent.SerializeToString(), "child")
            send.assert_called_once()

    def test_spawn_is_never_delivered_as_an_action_and_reports_take_one_outcome(self):
        profile = core.IntegerProfile()
        parent = step.StepState(module_id="build", execution_id="job", created_at=1,
                                integer_profile=profile._proto())
        parent.checkpoint.awaited_handle_id = "child"
        command = step.Dispatch(operation_id="child", action="echo", is_spawn=True,
                                spawn_profile=profile._proto(), argument=LocalValue.FromString(values.encode([])))
        parent.operations.add(command=command)
        for field in ("is_spawn", "spawn_profile", "argument"):
            bad = step.StepResponse(state=parent, commands=[command])
            bad.commands[0].ClearField(field)
            with self.assertRaises(core.LibraryError):
                core._response(core._frame(bad), profile, "job")
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            send = native.return_value.step
            send.return_value = core._frame(step.StepResponse(state=parent))
            state = parent.SerializeToString()
            for arguments in ({}, {"value": None, "panic_id": "panic"}, {"value": 0, "canceled_at": 0}):
                with self.assertRaises(ValueError):
                    module.report_child(state, "child", **arguments)
            send.assert_not_called()
            for field, value in (("value", None), ("panic_id", "p1.Y2hpbGQ"), ("canceled_at", 0)):
                module.report_child(state, "child", **{field: value})
                request = step.StepRequest.FromString(send.call_args.args[1][8:])
                self.assertEqual(request.WhichOneof("event"), "child_reported")
                self.assertEqual(request.child_reported.operation_id, "child")
                self.assertEqual(request.child_reported.WhichOneof("outcome"), field)
                self.assertEqual(getattr(request.child_reported, field),
                                 LocalValue(none_value=True) if field == "value" else value)

    def test_signal_admission_and_delivery_are_separate_events(self):
        state = step.StepState(module_id="build", execution_id="job", created_at=1,
                               integer_profile=core.IntegerProfile()._proto())
        state.checkpoint.awaited_handle_id = "race"
        state.receives.add(operation_id="withdrawn", type="orders.Approval", withdrawn=True)
        state.receives.add(operation_id="first", type="orders.Approval")
        state.receives.add(operation_id="second", type="orders.Approval")
        state.signals.add(id="other", type="orders.Note")
        payload = values.Record("orders.Approval", {"approved": True, "reviewer": "Sam"})
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            send = native.return_value.step
            response = step.StepResponse(state=state, accepted_signal_id="A")
            value = LocalValue.FromString(values.encode(payload))
            response.state.signals.add(id="A", type=payload.type_name, value=value)
            send.return_value = core._frame(response)
            accepted = module.accept_signal(state.SerializeToString(), "job", "A", payload, now_millis=2)
            send.assert_called_once()
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(request.WhichOneof("event"), "signal_accepted")
            self.assertEqual(request.signal_accepted, step.SignalAccepted(
                execution_id="job", signal_id="A", type="orders.Approval", value=value))
            self.assertEqual(accepted.accepted_signal_id, "A")
            self.assertEqual(accepted.next_signal_match, core.SignalMatched("A", "first"))

            response.ClearField("accepted_signal_id")
            response.state.signals[1].consumed_by = "first"
            response.state.receives[1].resolution_order = 1
            send.return_value = core._frame(response)
            matched = module.match_signal(accepted.state, "A", "first", now_millis=3)
            self.assertEqual(send.call_count, 2)
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertEqual(request.WhichOneof("event"), "signal_matched")
            self.assertEqual(request.signal_matched, step.SignalMatched(signal_id="A", operation_id="first"))
            self.assertIsNone(matched.next_signal_match)
            self.assertIsNone(matched.accepted_signal_id)

    def test_signal_match_rechecks_eligibility(self):
        state = step.StepState()
        state.checkpoint.awaited_handle_id = "race"
        state.receives.add(operation_id="old", type="Approval", canceled_at=0)
        state.receives.add(operation_id="new", type="Approval")
        state.signals.add(id="A", type="Approval")
        state.signals.add(id="B", type="Approval")
        self.assertEqual(core._next_signal_match(state), core.SignalMatched("A", "new"))
        state.reconciliation_ready = True
        self.assertIsNone(core._next_signal_match(state))
        state.reconciliation_ready = False
        state.blockers.append("ResourceLimit")
        self.assertIsNone(core._next_signal_match(state))
        state.ClearField("blockers")
        state.result.long_value = 1
        self.assertIsNone(core._next_signal_match(state))

    def test_signal_receipt_requires_correlated_durable_state(self):
        state = step.StepState(module_id="build", execution_id="job", created_at=1,
                               integer_profile=core.IntegerProfile()._proto())
        state.start.SetInParent()
        saved = state.SerializeToString()
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            send = native.return_value.step
            with self.assertRaises(TypeError):
                module.accept_signal(saved, "job", "A", 42)
            with self.assertRaises(ValueError):
                module.match_signal(saved, "A", " ")
            send.assert_not_called()
            for ack in ("", "A", "B"):
                send.return_value = core._frame(step.StepResponse(state=state, accepted_signal_id=ack))
                with self.subTest(ack=ack), self.assertRaises(core.LibraryError):
                    module.accept_signal(saved, "job", "A", values.Record("Approval", {}))
            value = values.Record("Approval", {"approved": True, "reviewer": "Sam"})
            state.signals.add(id="A", type="Approval", value=LocalValue.FromString(values.encode(value)))
            saved = state.SerializeToString()
            send.return_value = core._frame(step.StepResponse(state=state, accepted_signal_id="A"))
            reordered = values.Record("Approval", {"reviewer": "Sam", "approved": True})
            self.assertEqual(module.accept_signal(saved, "job", "A", reordered).state, saved)
            for different in (False, 1):
                with self.assertRaises(core.LibraryError):
                    module.accept_signal(saved, "job", "A",
                                         values.Record("Approval", {"approved": different, "reviewer": "Sam"}))
            send.return_value = core._frame(step.StepResponse(event_refused="REJECTED_COMPLETION"))
            refused = module.accept_signal(saved, "job", "A", values.Record("Approval", {}))
            self.assertIsNone(refused.accepted_signal_id)
            self.assertIsNone(refused.state)

    def test_panic_replay_preserves_the_matched_signal_and_time(self):
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="INTEGER_ZERO_DIVISOR",
                            start_utf16=0, end_utf16=1)
        message = step.StepResponse(terminal_panic=panic,
                                    settled_signal=step.SignalMatched(signal_id="A", operation_id="recv"))
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), core.IntegerProfile(), "job")
        message.settled_signal.matched_at = 0
        result = core._response(core._frame(message), core.IntegerProfile(), "job")
        self.assertEqual(result.settled_signal, core.SignalMatched("A", "recv", 0))
        self.assertTrue(result.done)
        self.assertIsNone(result.state)

    def test_timer_commands_are_disjoint(self):
        profile = core.IntegerProfile()
        response = step.StepResponse()
        response.state.module_id = "build"
        response.state.execution_id = "job"
        response.state.created_at = -10
        response.state.integer_profile.CopyFrom(profile._proto())
        response.state.checkpoint.awaited_handle_id = "op"
        response.timers.add(operation_id="op", deadline_millis=0)
        response.withdrawn_timer_ids.append("old")
        parsed = core._response(core._frame(response), profile, "job")
        self.assertEqual((core.Timer("op", 0),), parsed.timers)
        self.assertEqual(("old",), parsed.withdrawn_timer_ids)
        response.withdrawn_timer_ids.append("op")
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(response), profile, "job")

    def test_http_command_requires_get_url_and_captured_policy(self):
        url = "https://example.test/ok"
        request = step.Dispatch(operation_id="op", action="http.get", binding_version="http-v1",
                                max_attempts=1, delay_millis=0, timeout_millis=20, deadline_millis=120)
        self.assertEqual(core.Command._from_dispatch(request, url),
                         core.Command("op", "http.get", url, "http-v1", 1, 0, 20, 120))
        with self.assertRaises(ValueError):
            core.Command._from_dispatch(request, 42)
        for key, value in (("binding_version", "payments-v1"), ("action", "http.post"),
                           ("max_attempts", 0), ("delay_millis", 3), ("timeout_millis", 0)):
            invalid = step.Dispatch()
            invalid.CopyFrom(request)
            setattr(invalid, key, value)
            with self.subTest(key=key), self.assertRaises(ValueError):
                core.Command._from_dispatch(invalid, url)

    def test_payment_command_requires_complete_captured_policy(self):
        profile = core.IntegerProfile()
        order = values.Record("payments.Order", {"id": "o1", "total": 5})
        response = step.StepResponse()
        response.state.module_id = "build"
        response.state.execution_id = "job"
        response.state.created_at = 100
        response.state.integer_profile.CopyFrom(profile._proto())
        response.state.checkpoint.awaited_handle_id = "op"
        response.commands.add(operation_id="op", action="payments.charge", binding_version="payments-v1",
                              argument=LocalValue.FromString(values.encode(order)), max_attempts=3,
                              delay_millis=5, timeout_millis=20, deadline_millis=120)
        command, = core._response(core._frame(response), profile, "job").commands
        self.assertEqual(command, core.Command("op", "payments.charge", order, "payments-v1", 3, 5, 20, 120))
        for name, value in (("binding_version", "payments-v2"), ("action", "echo"), ("max_attempts", 0),
                            ("max_attempts", 1), ("max_attempts", 1025), ("delay_millis", -1),
                            ("delay_millis", None), ("deadline_millis", None), ("timeout_millis", 0)):
            invalid = step.StepResponse()
            invalid.CopyFrom(response)
            if value is None:
                invalid.commands[0].ClearField(name)
            else:
                setattr(invalid.commands[0], name, value)
            with self.subTest(field=name, value=value), self.assertRaises(core.LibraryError):
                core._response(core._frame(invalid), profile, "job")

    def test_refuses_unsupported_profiles_before_loading_native_code(self):
        for key in ("magnitude_bits", "numeric_input_bytes", "snapshot_bytes"):
            with self.assertRaises(ValueError):
                core.IntegerProfile(**{key: 1 << 31})
        with self.assertRaisesRegex(ValueError, "16 MiB"):
            core.Module(b"", profile=core.IntegerProfile(snapshot_bytes=(1 << 24) + 1))

    def test_deep_native_result_can_be_read_even_if_too_deep_for_a_reply(self):
        message = step.StepResponse()
        message.state.module_id = "build"
        message.state.execution_id = "job"
        message.state.created_at = 0
        message.state.integer_profile.CopyFrom(core.IntegerProfile()._proto())
        value = message.state.result
        for _ in range(49):
            value = value.list_value.elements.add()
        value.long_value = 7
        result = core._response(core._frame(message), core.IntegerProfile(), "job").result
        for _ in range(49):
            result, = result
        self.assertEqual(7, result)

    def test_start_builds_one_event_and_returns_independent_snapshot_bytes(self):
        with patch.object(core, "Native") as native:
            api = native.return_value
            api.closed = False
            api.load.return_value = 7
            response = step.StepResponse()
            response.state.module_id = "build"
            response.state.execution_id = "job"
            response.state.created_at = 100
            response.state.integer_profile.CopyFrom(core.IntegerProfile()._proto())
            response.state.result.none_value = True
            api.step.return_value = core._frame(response)
            with core.Module(b"artifact", library="path") as module:
                done = module.start("job", [0, False, [1], 1 << 64], now_millis=100)
                module.validate(done.state)
            native.assert_called_once_with("path")
            api.load.assert_called_once_with(b"artifact")
            api.validate.assert_called_once_with(7, done.state)
            api.unload.assert_called_once_with(7)
            api.close.assert_called_once_with()
            self.assertTrue(done.done)
            self.assertIsNone(done.result)
            self.assertEqual(done.position, "result")
            self.assertEqual(done.state, response.state.SerializeToString())
            self.assertEqual(api.step.call_count, 1)
            handle, data = api.step.call_args.args
            self.assertEqual(handle, 7)
            self.assertEqual(data[:4], b"RLS3")
            self.assertEqual(int.from_bytes(data[4:8], "big"), len(data) - 8)
            request = step.StepRequest.FromString(data[8:])
            self.assertEqual(request.integer_profile, response.state.integer_profile)
            self.assertEqual(request.control, step.Control(generation=1, revision=1, lifecycle="Running"))
            self.assertEqual(request.WhichOneof("event"), "start")
            self.assertEqual(request.start, "job")
            self.assertEqual(request.now_millis, 100)
            self.assertFalse(request.HasField("state"))
            self.assertEqual([arg.WhichOneof("value") for arg in request.arguments],
                             ["long_value", "bool_value", "list_value", "big_integer_value"])

    def test_validation_has_no_admission_and_no_implicit_retry(self):
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            send = native.return_value.step
            send.return_value = core._frame(step.StepResponse(validated=True))
            response = module.start("job", validate_only=True)
            self.assertEqual(response.position, "validated")
            self.assertIsNone(response.state)
            send.assert_called_once()
            request = step.StepRequest.FromString(send.call_args.args[1][8:])
            self.assertTrue(request.validate_only)
            self.assertEqual(request.control, step.Control(lifecycle="Running"))
            with self.assertRaises(core.LibraryError):
                module.start("job")

    def test_structured_outcomes_do_not_create_checkpoints(self):
        profile = core.IntegerProfile(magnitude_bits=64)
        resource = step.ResourceDiagnostic(kind="bits", bound=64, disposition="retain", location="value")
        policy = step.PolicyError(family="retry", operation="echo", setting="attemptLimit")
        for field, item, expected in (
                ("resource_limit", resource, core.ResourceDiagnostic("bits", 64, "value", "retain")),
                ("invalid_policy", policy, core.PolicyError("retry", "echo", "attemptLimit", None)),
                ("event_refused", "INVALID_EVENT", "INVALID_EVENT"),
                ("invalid_reply", "NON_TRANSFERABLE", "NON_TRANSFERABLE")):
            with self.subTest(field=field), patch.object(core, "Native") as native, core.Module(
                    b"code", profile=profile) as module:
                message = step.StepResponse(**{field: item})
                native.return_value.step.return_value = core._frame(message)
                response = module.start("job")
                self.assertEqual(getattr(response, field), expected)
                self.assertIsNone(response.state)
                self.assertFalse(response.done)
                self.assertFalse(response.commands)
                native.return_value.step.assert_called_once()
                message.commands.add(operation_id="bad")
                with self.assertRaises(core.LibraryError):
                    core._response(core._frame(message), profile, "job")
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(step.StepResponse(resource_limit=resource)), core.IntegerProfile(), "job")

    def test_parked_winner_requires_current_control(self):
        profile = core.IntegerProfile()
        saved = step.StepState(integer_profile=profile._proto(), reconciliation_ready=True).SerializeToString()
        with self.assertRaises(ValueError):
            core._event(saved, 10, profile, None)
        control = core.Control(uncertain_operation_ids=("a", "b"))
        self.assertEqual(list(core._event(saved, 10, profile, control).control.uncertain_operation_ids), ["a", "b"])
        for ids in (("x", "x"), ("b", "a"), ("unsent",)):
            with self.assertRaises(ValueError):
                core.Control(uncertain_operation_ids=ids, withdrawable_operation_ids=("unsent",))._proto()

    def test_withdrawal_requires_explicit_sorted_control_ids(self):
        profile = core.IntegerProfile()
        saved = step.StepState(integer_profile=profile._proto()).SerializeToString()
        self.assertFalse(core._event(saved, 0, profile, None).control.withdrawable_operation_ids)
        control = core.Control(withdrawable_operation_ids=("a", "b"))
        self.assertEqual(list(core._event(saved, 0, profile, control).control.withdrawable_operation_ids), ["a", "b"])
        for ids in (("x", "x"), ("b", "a")):
            with self.assertRaises(ValueError):
                core.Control(withdrawable_operation_ids=ids)._proto()

    def test_panic_replay_projects_canceled_ids_in_wire_order(self):
        profile = core.IntegerProfile()
        saved = step.StepState(integer_profile=profile._proto())
        saved.panic.panic_id = "p1.am9i"
        for name in ("b", "c", "a"):
            op = saved.operations.add(cancellation_requested=name != "c")
            op.command.operation_id = name
        request = core._event(saved.SerializeToString(), 0, profile, None)
        self.assertEqual(request.control.lifecycle, "Running")
        self.assertEqual(list(request.control.canceled_operation_ids), ["a", "b"])

    def test_record_cast_panic_requires_a_bounded_description(self):
        message = step.StepResponse()
        panic = message.terminal_panic
        panic.CopyFrom(PanicRecord(panic_id="p1.am9i", module="main.re", code="INVALID_RECORD_CAST",
                                   start_utf16=4, end_utf16=6))

        def read():
            return core._response(core._frame(message), core.IntegerProfile(), "job").panic

        with self.assertRaises(core.LibraryError):
            read()
        for bad in ("", "raw payload", "$.x expected [Int observed array", "$.x expected Int observed 3",
                    "$[01] expected String observed missing", "$." + "a" * 512 + " expected Int observed string"):
            panic.record_error = bad
            with self.assertRaises(core.LibraryError):
                read()
        panic.record_error = "$.rows[0].id expected Int observed number"
        self.assertEqual(read().record_error, panic.record_error)
        panic.code = "INVALID_NUMERIC_CAST"
        with self.assertRaises(core.LibraryError):
            read()

    def test_dispatch_limit_panic_span(self):
        for code in ("INVALID_CONCURRENCY", "OVERLAPPING_LIMITS"):
            panic = PanicRecord(panic_id="p1.am9i", module="main.re", code=code, start_utf16=5, end_utf16=16)
            message = step.StepResponse(terminal_panic=panic)
            profile = core.IntegerProfile()
            self.assertEqual(core._response(core._frame(message), profile, "job").panic.code, code)
            message.terminal_panic.end_utf16 -= 1
            with self.assertRaises(core.LibraryError):
                core._response(core._frame(message), profile, "job")

    def test_absent_optional_points_at_one_operator(self):
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="ABSENT_OPTIONAL",
                            start_utf16=5, end_utf16=6)
        profile = core.IntegerProfile()
        message = step.StepResponse(terminal_panic=panic)
        self.assertEqual(core._response(core._frame(message), profile, "job").panic.code, "ABSENT_OPTIONAL")
        message.terminal_panic.end_utf16 = 7
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")

    def test_numeric_cast_panic_is_a_guest_outcome(self):
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="INVALID_NUMERIC_CAST",
                            start_utf16=4, end_utf16=6)
        profile = core.IntegerProfile()
        message = step.StepResponse(terminal_panic=panic)
        result = core._response(core._frame(message), profile, "job")
        self.assertTrue(result.done)
        self.assertEqual(result.panic, core.Panic("p1.am9i", "INVALID_NUMERIC_CAST", "main.re", 4, 6))
        message.terminal_panic.code = "UNKNOWN_CAST"
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")

    def test_list_bounds_panic_is_a_guest_outcome(self):
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="LIST_BOUNDS",
                            start_utf16=3, end_utf16=4)
        profile = core.IntegerProfile()
        message = step.StepResponse(terminal_panic=panic)
        result = core._response(core._frame(message), profile, "job")
        self.assertTrue(result.done)
        self.assertEqual(result.panic, core.Panic("p1.am9i", "LIST_BOUNDS", "main.re", 3, 4))
        message.terminal_panic.end_utf16 = 5
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")
        message.terminal_panic.end_utf16 = 4
        message.terminal_panic.code = "UNKNOWN_BOUNDS"
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")

    def test_join_resolution_clock_requires_terminal_panic_and_settlements(self):
        profile = core.IntegerProfile()
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="INTEGER_ZERO_DIVISOR",
                            start_utf16=0, end_utf16=1)
        message = step.StepResponse(terminal_panic=panic, join_resolution_time=0)
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")
        message.settled_actions.add(operation_id="op", value=LocalValue(long_value=42))
        result = core._response(core._frame(message), profile, "job")
        self.assertEqual(result.join_resolution_time, 0)
        message.ClearField("terminal_panic")
        message.state.CopyFrom(step.StepState(module_id="build", execution_id="job", created_at=0,
                                             integer_profile=profile._proto(), panic=panic))
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(message), profile, "job")

    def test_panic_with_and_without_snapshot_retains_settlements(self):
        panic = PanicRecord(panic_id="p1.am9i", module="main.re", code="INTEGER_ZERO_DIVISOR",
                            start_utf16=0, end_utf16=1)
        profile = core.IntegerProfile()
        state = step.StepState(module_id="build", execution_id="job", created_at=0,
                               integer_profile=profile._proto(), panic=panic)
        for message in (step.StepResponse(state=state), step.StepResponse(terminal_panic=panic)):
            message.settled_actions.add(operation_id="op", value=LocalValue(long_value=42))
            result = core._response(core._frame(message), profile, "job")
            self.assertTrue(result.done)
            self.assertEqual(result.panic, core.Panic("p1.am9i", "INTEGER_ZERO_DIVISOR", "main.re", 0, 1))
            self.assertEqual(result.settled_actions, (core.Settlement("op", 42),))
            self.assertEqual(result.state is None, message.HasField("terminal_panic"))
            with self.assertRaises(core.LibraryError):
                core._response(core._frame(message), profile, "other")
            message.commands.add(operation_id="bad")
            with self.assertRaises(core.LibraryError):
                core._response(core._frame(message), profile, "job")
        panic.ClearField("start_utf16")
        with self.assertRaises(core.LibraryError):
            core._response(core._frame(step.StepResponse(terminal_panic=panic)), profile, "job")

    def test_rejects_profile_mismatch_and_invalid_framing(self):
        profile = core.IntegerProfile(magnitude_bits=65)
        for bad in (0, -1, True, 1 << 64):
            with self.assertRaises(ValueError):
                core.IntegerProfile(magnitude_bits=bad)
        state = step.StepState(module_id="build", execution_id="job", created_at=0,
                               integer_profile=profile._proto(), result=LocalValue(long_value=1))
        frame = core._frame(step.StepResponse(state=state))
        for bad in (frame[8:], frame[:-1], frame + b"x", b"RLS1" + frame[4:], b"RLS2" + frame[4:]):
            with self.assertRaises(core.LibraryError):
                core._response(bad, profile, "job")
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            with self.assertRaises(core.NativeError) as error:
                module.resume(state.SerializeToString())
            self.assertEqual(error.exception.code, -3)
            with self.assertRaises(core.NativeError):
                module.validate(state.SerializeToString())
            native.return_value.validate.assert_not_called()
            native.return_value.step.assert_not_called()
            native.return_value.step.return_value = frame
            with self.assertRaises(core.LibraryError):
                module.start("job")

    def test_accepts_map_permutations_but_rejects_duplicate_keys(self):
        profile = core.IntegerProfile()
        state = step.StepState(module_id="build", execution_id="job", created_at=0,
                               integer_profile=profile._proto())
        frame = state.checkpoint.frames.add()
        frame.locals["a"].long_value = 1
        frame.locals["b"].long_value = 2
        a, b = bytes.fromhex("0a070a016112020801"), bytes.fromhex("0a070a016212020802")
        message = step.StepResponse(state=state)
        wire = core._frame(message)
        self.assertIn(a + b, wire)
        self.assertEqual(core._response(wire.replace(a + b, b + a), profile, "job").position, "checkpoint")
        with self.assertRaises(core.LibraryError):
            core._response(wire.replace(a + b, a + a), profile, "job")
        raw = state.SerializeToString(deterministic=True)
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            with self.assertRaises(core.NativeError):
                module.resume(raw.replace(a + b, b + b))
            native.return_value.step.assert_not_called()
            native.return_value.step.return_value = wire
            module.resume(raw.replace(a + b, b + a))
            native.return_value.step.assert_called_once()

    def test_failed_load_closes_isolate(self):
        with patch.object(core, "Native") as native:
            api = native.return_value
            api.load.side_effect = core.NativeError(-1, "bad bytecode")
            with self.assertRaises(core.NativeError) as error:
                core.Module(b"bad")
            self.assertEqual(error.exception.code, -1)
            api.close.assert_called_once_with()
            api.unload.assert_not_called()

    def test_input_validation_precedes_native_step(self):
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            with self.assertRaises(ValueError):
                module.start(" ")
            with self.assertRaises(TypeError):
                module.start("job", arguments="abc")
            with self.assertRaises(TypeError):
                module.start("job", now_millis=True)
            with self.assertRaises(TypeError):
                module.start("job", blockers="InvalidPolicy")
            with self.assertRaises(core.NativeError) as error:
                module.resume(b"\x80")
            self.assertEqual(error.exception.code, -2)
            deep = 1
            for _ in range(48):
                deep = [deep]
            for deferred in (False, True):
                with self.assertRaises(ValueError):
                    module.start("job", [deep], defer_start=deferred)
            native.return_value.step.assert_not_called()

    def test_malformed_native_output_is_not_a_completed_workflow(self):
        with patch.object(core, "Native") as native, core.Module(b"code") as module:
            for data in (b"", b"\x80", step.StepResponse(state=step.StepState()).SerializeToString()):
                native.return_value.step.return_value = data
                with self.assertRaises(core.LibraryError):
                    module.start("job")


@unittest.skipUnless(os.environ.get("RELANG_FIXTURES"), "requires installed wheel and native fixtures")
class NativeModuleTest(unittest.TestCase):
    def setUp(self):
        self.directory = Path(os.environ["RELANG_FIXTURES"])
        self.artifact = (self.directory / "queued.rbc").read_bytes()

    def test_explicit_child_deadline_survives_reopen_and_late_report(self):
        artifact = (self.directory / "spawn.rbc").read_bytes()
        with core.Module(artifact, child_timeouts={"child": 10}) as module:
            parent = module.start("parent", now_millis=100)
            intent, = parent.spawns
            self.assertEqual((intent.timeout_millis, intent.deadline_millis), (10, 110))
            child = module.start_child(parent.state, intent.operation_id, now_millis=101)
            timer, = child.timers
            late = module.fire_timer(child.state, timer.operation_id, 102, now_millis=102)
        with core.Module(artifact, child_timeouts={"child": 999}) as module:
            early = module.tick(parent.state, 109, now_millis=111)
            self.assertFalse(early.done)
            self.assertEqual(module.pending_spawns(early.state), (intent,))
            timeout = module.tick(early.state, 110, now_millis=112)
            self.assertEqual(timeout.result.message.type_name, "FunctionTimedOut")
            self.assertEqual(timeout.result.message.fields["timeout"], values.Duration(10))
            self.assertEqual(timeout.child_cancellation_ids, (intent.operation_id,))
        with core.Module(artifact) as module:
            self.assertEqual(module.child_cancellation_ids(timeout.state), (intent.operation_id,))
            report = module.report_child(timeout.state, child.execution_id, late.result, now_millis=113)
            self.assertEqual(timeout.state, report.state)
            self.assertEqual(late.result, "parent")
            with self.assertRaises(ValueError):
                module.start_child(timeout.state, intent.operation_id)

    def test_deadline_rejects_external_child_before_dispatch(self):
        artifact = (self.directory / "spawn-external.rbc").read_bytes()
        with core.Module(artifact, child_timeouts={"child": 10}) as module:
            rejected = module.start("parent")
            self.assertEqual(rejected.position, "invalid_policy")
            self.assertEqual(rejected.spawns, ())
            self.assertIsNone(rejected.state)
        with core.Module(artifact) as module:
            self.assertEqual(module.start("parent").spawns[0].function, "child")

    def test_child_and_parent_restore_separately_and_report_once(self):
        artifact = (self.directory / "spawn.rbc").read_bytes()
        profile = core.IntegerProfile(magnitude_bits=128)
        with core.Module(artifact, profile=profile) as module:
            parent = module.start("parent")
            intent, = parent.spawns
            self.assertEqual(parent.commands, ())
            self.assertEqual(intent.arguments, ("parent",))
            self.assertEqual(intent.profile, profile)
        with core.Module(artifact, profile=profile) as module:
            self.assertEqual(module.pending_spawns(parent.state), (intent,))
            child = module.start_child(parent.state, intent.operation_id, now_millis=2)
            self.assertEqual(child.execution_id, parent.awaited_handle_id)
            timer, = child.timers
        with core.Module(artifact, profile=profile) as module:
            module.validate(child.state)
            finished = module.fire_timer(child.state, timer.operation_id, 3, now_millis=3)
            self.assertEqual(finished.result, "parent")
        with core.Module(artifact, profile=profile) as module:
            done = module.report_child(parent.state, child.execution_id, finished.result, now_millis=4)
            self.assertEqual(done.result, "parent")
            replay = module.report_child(done.state, child.execution_id, finished.result, now_millis=5)
            self.assertEqual(replay.state, done.state)
            self.assertEqual(replay.spawns, ())
            self.assertEqual(module.pending_spawns(replay.state), ())

    def test_early_signal_survives_reopen_and_retains_receipt_after_closure(self):
        artifact = (self.directory / "approval.rbc").read_bytes()
        for approved, expected in ((True, "approved"), (False, "declined")):
            payload = values.Record("Approval", {"approved": approved, "reviewer": "Sam"})
            with core.Module(artifact) as module:
                start = module.start("job", defer_start=True)
                accepted = module.accept_signal(start.state, "job", "A", payload, now_millis=1)
                self.assertEqual(accepted.position, "start")
                self.assertEqual(accepted.accepted_signal_id, "A")
                self.assertIsNone(accepted.next_signal_match)
            with core.Module(artifact) as module:
                module.validate(accepted.state)
                waiting = module.resume(accepted.state, now_millis=2)
                pair = waiting.next_signal_match
                self.assertEqual(pair.signal_id, "A")
                timer, = waiting.timers
                self.assertEqual(timer.deadline_millis, 86_400_002)
            with core.Module(artifact) as module:
                done = module.match_signal(waiting.state, pair.signal_id, pair.operation_id, now_millis=3)
                self.assertEqual(done.result, expected)
                self.assertIsNone(done.next_signal_match)
                self.assertEqual(done.withdrawn_timer_ids, (timer.operation_id,))
            with core.Module(artifact) as module:
                replay = module.accept_signal(done.state, "job", "A", payload, now_millis=4)
                self.assertEqual(replay.state, done.state)
                self.assertEqual(replay.accepted_signal_id, "A")
                conflict = values.Record("Approval", {"approved": not approved, "reviewer": "Sam"})
                for signal_id, value in (("A", conflict), ("B", payload)):
                    rejected = module.accept_signal(done.state, "job", signal_id, value, now_millis=5)
                    self.assertEqual(rejected.event_refused, "REJECTED_COMPLETION")
                    self.assertIsNone(rejected.accepted_signal_id)
                    self.assertIsNone(rejected.state)

    def test_receiver_budget_rejects_before_reserving_the_signal_id(self):
        artifact = (self.directory / "signal-budget.rbc").read_bytes()
        profile = core.IntegerProfile(magnitude_bits=64)

        def reply(n):
            return values.Record("Reply", {"payload": values.Record("Payload", {"n": n})})

        with core.Module(artifact, profile=profile) as module:
            waiting = module.start("job")
            rejected = module.accept_signal(waiting.state, "job", "A", reply(1 << 100))
            self.assertEqual(rejected.resource_limit, core.ResourceDiagnostic("bits", 64, "signal.payload.n", "reject"))
            self.assertIsNone(rejected.accepted_signal_id)
            self.assertIsNone(rejected.state)
        with core.Module(artifact, profile=profile) as module:
            accepted = module.accept_signal(waiting.state, "job", "A", reply(42))
            self.assertEqual(accepted.accepted_signal_id, "A")
            self.assertEqual(accepted.next_signal_match, core.SignalMatched("A", waiting.awaited_handle_id))
            done = module.match_signal(accepted.state, "A", waiting.awaited_handle_id)
            self.assertEqual(done.result, 42)

    def test_timer_after_reopen(self):
        artifact = (self.directory / "timer.rbc").read_bytes()
        with core.Module(artifact) as module:
            waiting = module.start("job", now_millis=-1)
            timer, = waiting.timers
            self.assertEqual(timer.deadline_millis, 0)
        with core.Module(artifact) as module:
            self.assertEqual(waiting.state, module.resume(waiting.state, now_millis=100).state)
            done = module.fire_timer(waiting.state, timer.operation_id, 0, now_millis=100)
            self.assertEqual(values.Timestamp(0), done.result)

    def test_linked_http_results_replay_after_reopen(self):
        artifact = (self.directory / "http.rbc").read_bytes()
        headers = values.Json('{"content-type":"text/plain"}')
        for path in ("ok", "missing"):
            url = "https://example.test/" + path
            with core.Module(artifact) as module:
                waiting = module.start("job", [url], now_millis=100)
                command, = waiting.commands
                op = command.operation_id
                self.assertEqual(command, core.Command(op, "http.get", url, "http-v1", 1, 0, 60_000, 60_100))
            if path == "ok":
                outcome = values.Record("http.HttpResponse", {
                    "status": 200, "statusText": "OK", "headers": headers, "body": b"hello"})
            else:
                outcome = values.Failure.http("job", op, 200, values.Record("HttpStatus", {
                    "status": 404, "statusText": "Not Found", "headers": headers, "body": b"missing"}))
            with core.Module(artifact) as module:
                module.validate(waiting.state)
                done = module.complete(waiting.state, op, outcome, now_millis=200)
                self.assertEqual(done.result, outcome)
                self.assertFalse(done.commands)
            with core.Module(artifact) as module:
                replay = module.complete(done.state, op, outcome, now_millis=200)
                self.assertEqual(replay.state, done.state)
                self.assertEqual(replay.result, outcome)
                self.assertFalse(replay.commands)

    def test_linked_payment_outcomes_after_reopen(self):
        artifact = (self.directory / "payments.rbc").read_bytes()
        order = values.Record("payments.Order", {"id": "o1", "total": 5})
        with core.Module(artifact) as module:
            waiting = module.start("job", [order], now_millis=100)
            command, = waiting.commands
            self.assertEqual(command, core.Command(command.operation_id, "payments.charge", order,
                                                   "payments-v1", 1, 0, 60_000, 60_100))
        for outcome in (values.Record("payments.Receipt", {"id": "r1"}),
                        values.Record("payments.Declined", {"reason": "refused"}),
                        values.Failure.payment("job", command.operation_id, 200, command.action, "offline")):
            with core.Module(artifact) as reopened:
                reopened.validate(waiting.state)
                done = reopened.complete(waiting.state, command.operation_id, outcome, now_millis=200)
                self.assertEqual(done.result, outcome)
                self.assertFalse(done.commands)

    def test_positional_failure_across_reopen(self):
        artifact = (self.directory / "positional-await.rbc").read_bytes()
        for index in (0, 1):
            with core.Module(artifact) as module:
                start = module.start("job")
                self.assertEqual([c.argument for c in start.commands], [21, 22])
                failure = values.Failure.dispatch("job", start.commands[1].operation_id, 0, "echo", "offline")
                replies = (21, failure)
                waiting = module.complete(start.state, start.commands[index].operation_id, replies[index])
                self.assertFalse(waiting.commands)
                self.assertEqual(waiting.awaited_handle_id, start.commands[1 - index].operation_id)
            with core.Module(artifact) as module:
                module.validate(waiting.state)
                done = module.complete(waiting.state, start.commands[1 - index].operation_id, replies[1 - index])
                self.assertEqual(done.result, 42)

    def test_reconciles_both_attempts_before_observing_the_race(self):
        artifact = (self.directory / "direct-race.rbc").read_bytes()
        with core.Module(artifact) as module:
            start = module.start("uncertain")
            first, second = start.commands
            unknown = tuple(sorted(c.operation_id for c in start.commands))
            ready = module.complete(start.state, first.operation_id, first.argument,
                                    control=core.Control(uncertain_operation_ids=unknown))
            self.assertTrue(ready.reconciliation_ready)
            self.assertEqual(ready.awaited_handle_id, start.awaited_handle_id)
        with core.Module(artifact) as module:
            module.validate(ready.state)
            pending = core.Control(revision=2, uncertain_operation_ids=(second.operation_id,))
            self.assertEqual(ready.state, module.resume(ready.state, control=pending).state)
            done = module.complete(ready.state, second.operation_id, second.argument, control=pending)
            self.assertEqual(42, done.result)
            self.assertFalse(done.reconciliation_ready)
            self.assertEqual(first.operation_id, step.StepState.FromString(done.state).joins[0].winner)

    def test_race_selects_the_first_success_and_keeps_the_other_command(self):
        module_bytes = (self.directory / "direct-race.rbc").read_bytes()
        for index in (0, 1):
            with core.Module(module_bytes) as module:
                start = module.start(f"race-{index}")
                first, second = start.commands[index], start.commands[1 - index]
                waiting = module.complete(start.state, first.operation_id, first.argument)
                self.assertNotEqual(waiting.awaited_handle_id, start.awaited_handle_id)
                state = step.StepState.FromString(waiting.state)
                self.assertTrue(state.joins[0].race)
                self.assertEqual(state.joins[0].winner, first.operation_id)
                self.assertFalse(any(op.cancellation_requested for op in state.operations))
            with core.Module(module_bytes) as module:
                module.validate(waiting.state)
                done = module.complete(waiting.state, second.operation_id, second.argument)
                self.assertEqual(done.result, 42)
                self.assertEqual(step.StepState.FromString(done.state).joins[0].winner, first.operation_id)

    def test_join_wakes_only_after_both_dispatches(self):
        module_bytes = (self.directory / "direct-join.rbc").read_bytes()
        for index in (0, 1):
            with core.Module(module_bytes) as module:
                start = module.start(f"join-{index}")
                first, second = start.commands[index], start.commands[1 - index]
                self.assertNotIn(start.awaited_handle_id, (first.operation_id, second.operation_id))
                waiting = module.complete(start.state, first.operation_id, first.argument)
                self.assertTrue(waiting.awaited_handle_id)
                self.assertEqual(waiting.awaited_handle_id, start.awaited_handle_id)
                self.assertFalse(waiting.commands)
            with core.Module(module_bytes) as module:
                module.validate(waiting.state)
                done = module.complete(waiting.state, second.operation_id, second.argument)
                self.assertEqual(done.result, 42)

    def test_direct_record_cast_error(self):
        with core.Module((self.directory / "record-cast.rbc").read_bytes()) as module:
            closed = module.start("record")
            self.assertTrue(closed.done)
            self.assertFalse(closed.commands)
            self.assertEqual(closed.panic.code, "INVALID_RECORD_CAST")
            self.assertEqual(closed.panic.record_error, "$.id expected Int observed boolean")

    def test_direct_invalid_numeric_cast_is_terminal(self):
        with core.Module((self.directory / "numeric-cast.rbc").read_bytes()) as module:
            closed = module.start("cast")
            self.assertTrue(closed.done)
            self.assertFalse(closed.commands)
            self.assertEqual(closed.panic.code, "INVALID_NUMERIC_CAST")
            self.assertEqual((closed.panic.start_utf16, closed.panic.end_utf16), (4, 6))
            module.validate(closed.state)

    def test_direct_typed_map_keeps_stored_absence(self):
        with core.Module((self.directory / "typed-map.rbc").read_bytes()) as module:
            closed = module.start("mapping")
            self.assertTrue(closed.done)
            self.assertEqual(closed.result, values.Map(int, {1: None, 2: 42}))
            module.validate(closed.state)

    def test_direct_list_bounds_is_terminal(self):
        with core.Module((self.directory / "list-bounds.rbc").read_bytes()) as module:
            closed = module.start("index")
            self.assertTrue(closed.done)
            self.assertFalse(closed.commands)
            self.assertEqual(closed.panic.code, "LIST_BOUNDS")
            self.assertEqual((closed.panic.start_utf16, closed.panic.end_utf16), (3, 4))
            module.validate(closed.state)

    def test_direct_panic_is_successful_and_fault_is_transport_error(self):
        with core.Module((self.directory / "panic.rbc").read_bytes()) as module:
            closed = module.start("panic")
            self.assertTrue(closed.done)
            self.assertFalse(closed.commands)
            self.assertEqual(closed.panic.code, "INTEGER_ZERO_DIVISOR")
            module.validate(closed.state)
        with core.Module((self.directory / "fault.rbc").read_bytes()) as module:
            with self.assertRaises(core.NativeError) as failed:
                module.start("fault")
            self.assertEqual(failed.exception.code, -4)

    def test_nested_numeric_tag_checked_before_dispatch(self):
        artifact = (self.directory / "transfer.rbc").read_bytes()
        valid = [values.Record("Batch", {"prices": [1.5, 42.0]})]
        invalid = [values.Record("Batch", {"prices": [1.5, 42]})]
        with core.Module(artifact) as module:
            for deferred in (False, True):
                with self.assertRaises(core.NativeError) as rejected:
                    module.start("nested", [invalid], defer_start=deferred)
                self.assertEqual(rejected.exception.code, -2)
            waiting = module.start("nested", [valid])
            command, = waiting.commands
        with core.Module(artifact) as reopened:
            result = reopened.complete(waiting.state, command.operation_id, 1)
            reopened.validate(result.state)
            self.assertEqual(result.result, valid)
            self.assertIsInstance(result.result[0].fields["prices"][1], float)

    def test_entry_argument_fits_frame_on_immediate_and_deferred_start(self):
        node = None
        for _ in range(31):
            node = values.Record("Node", {"next": node})
        with core.Module((self.directory / "linked.rbc").read_bytes()) as module:
            for deferred in (False, True):
                with self.subTest(deferred=deferred):
                    with self.assertRaises(ValueError):
                        module.start("deep", [values.Record("Node", {"next": node})], defer_start=deferred)
                    state = module.start("accepted", [node], defer_start=deferred)
                    if deferred:
                        module.validate(state.state)
                        state = module.resume(state.state)
                    module.validate(state.state)
                    command, = state.commands
                    self.assertEqual(node, module.complete(state.state, command.operation_id, 1).result)

    def test_two_orders_match_every_jvm_step_and_restart(self):
        for order, replies in enumerate(((7, 5, 700), (5, 7, 700))):
            pending = {}
            with core.Module(self.artifact) as module:
                response = module.start(f"queued-{order}")
                self.assertEqual([c.argument for c in response.commands], [7, 5])
                self.assertEqual(response.awaited_handle_id, response.commands[0].operation_id)
                self.assertFalse(response.done)
            for index in range(4):
                prefix = self.directory / f"{order}-{index}"
                expected = step.StepResponse.FromString(prefix.with_suffix(".output").read_bytes()[8:])
                self.assertEqual(step.StepResponse.FromString(response.wire[8:]), expected)
                self.assertEqual(step.StepState.FromString(response.state), expected.state)
                for command in response.commands:
                    self.assertEqual(command.action, "echo")
                    pending[command.argument] = command.operation_id
                with core.Module(self.artifact) as restarted:
                    restarted.validate(response.state)
                    if index < len(replies):
                        reply = replies[index]
                        response = restarted.complete(response.state, pending.pop(reply), reply)
            self.assertEqual(pending, {})
            self.assertTrue(response.done)
            self.assertEqual(response.result, 705)

    def test_completion_above_profile_is_retained_without_consuming_the_previous_state(self):
        with core.Module(self.artifact, profile=core.IntegerProfile(magnitude_bits=64)) as module:
            start = module.start("limit")
            first = start.commands[0]
            refused = module.complete(start.state, first.operation_id, 1 << 64)
            self.assertEqual(refused.resource_limit,
                             core.ResourceDiagnostic("bits", 64, "completion.value", "retain"))
            self.assertFalse(refused.commands)
            self.assertIsNone(refused.state)
            module.validate(start.state)

    def test_large_early_reply_survives_reload_and_exact_addition(self):
        large = (1 << 64) - 1
        with core.Module(self.artifact) as module:
            start = module.start("wide")
            first, second = start.commands
            early = module.complete(start.state, second.operation_id, large)
        with core.Module(self.artifact) as module:
            module.validate(early.state)
            waiting = module.complete(early.state, first.operation_id, 7)
            done = module.complete(waiting.state, waiting.commands[0].operation_id, 1)
            self.assertEqual(done.result, 1 << 64)
            self.assertIs(type(done.result), int)
            replay = module.complete(done.state, second.operation_id, large)
            self.assertEqual(replay.state, done.state)
            self.assertEqual(replay.commands, ())

    def test_early_reply_must_fit_the_step_envelope_on_resume(self):
        value = 7
        for _ in range(47):
            value = [value]
        with core.Module(self.artifact) as module:
            start = module.start("nested")
            second = start.commands[1]
            with self.assertRaises(ValueError):
                module.complete(start.state, second.operation_id, [value])
            accepted = module.complete(start.state, second.operation_id, value)
            module.validate(accepted.state)
            self.assertEqual(accepted.state, module.resume(accepted.state).state)

    def test_deferred_start_preserves_original_creation_time(self):
        with core.Module(self.artifact) as module:
            start = module.start("job", defer_start=True, now_millis=123)
            self.assertEqual(start.position, "start")
            self.assertFalse(start.commands)
            waiting = module.resume(start.state, now_millis=202)
            self.assertEqual(waiting.created_at, 123)
            self.assertEqual(len(waiting.commands), 2)
        self.assertTrue(module.closed)
        module.close()
        with self.assertRaises(core.ClosedError):
            module.resume(waiting.state)

    def test_guest_failure_is_a_result_and_invalid_state_is_an_error(self):
        with core.Module(self.artifact) as module:
            waiting = module.start("failed")
            command = waiting.commands[0]
            failure = values.Failure.dispatch(waiting.execution_id, command.operation_id, 0,
                                              command.action, "offline")
            failed = module.complete(waiting.state, waiting.commands[0].operation_id, failure)
            self.assertTrue(failed.done)
            self.assertEqual(failed.result, failure)
            module.validate(failed.state)
            replay = module.complete(failed.state, waiting.commands[0].operation_id, failure)
            self.assertEqual(replay.state, failed.state)
            self.assertEqual(replay.commands, ())
            wrong = step.StepState.FromString(failed.state)
            wrong.module_id = "another-build"
            with self.assertRaises(core.NativeError) as error:
                module.validate(wrong.SerializeToString())
            self.assertEqual(error.exception.code, -3)

    def test_rejection_preserves_state_and_native_error_code(self):
        with core.Module(self.artifact) as module:
            start = module.start("job")
            first = start.commands[0]
            accepted = module.complete(start.state, first.operation_id, first.argument)
            duplicate = module.complete(accepted.state, first.operation_id, first.argument)
            self.assertEqual(duplicate.commands, ())
            self.assertEqual(duplicate.state, accepted.state)
            refused = module.complete(accepted.state, first.operation_id, 8)
            self.assertEqual(refused.event_refused, "REJECTED_COMPLETION")
            self.assertIsNone(refused.state)
            module.validate(accepted.state)
            with self.assertRaises(core.NativeError) as malformed:
                module.validate(b"\x80")
            self.assertEqual(malformed.exception.code, -2)
