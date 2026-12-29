import math
import os
from pathlib import Path
import struct
import unittest
from unittest.mock import patch

from relang import core, values
from relang._proto import step_pb2 as step
from relang._proto.resumable_state_pb2 import LocalValue


class ValuesTest(unittest.TestCase):
    def test_round_trip_preserves_types_and_record_order(self):
        record = values.Record("Item", {"z": [1, False], "a": (None, values.UNIT)})
        for item in (None, values.UNIT, False, True, 0, -(1 << 63), (1 << 63) - 1, 0.0, -0.0,
                     math.inf, -math.inf, "é🌱", "", b"", b"\0\xff", [], [record], (1, 2),
                     values.Duration(0), values.Timestamp(-1), values.Json('{ "a": 2.0 }'),
                     record, values.Failure("declined"), values.Failure(record)):
            with self.subTest(item=item):
                data = values.encode(item)
                restored = values.decode(data)
                self.assertIs(type(restored), type(item))
                self.assertEqual(restored, item)
                self.assertEqual(values.encode(restored), data)
        self.assertEqual(list(values.decode(values.encode(record)).fields), ["z", "a"])
        self.assertNotEqual(values.encode(0.0), values.encode(-0.0))
        self.assertEqual(values.encode(42), b"\x08\x2a")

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
                     values.Record("User", {1: "not a field"}), values.Failure(42)):
            with self.subTest(item=item), self.assertRaises(TypeError):
                values.encode(item)
        for item in (1 << 63, -(1 << 63) - 1, (), (1,), values.Timestamp(1 << 63),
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
    def test_deep_native_result_can_be_read_even_if_too_deep_for_a_reply(self):
        message = step.StepResponse()
        message.state.module_id = "build"
        message.state.execution_id = "job"
        message.state.created_at = 0
        value = message.state.result
        for _ in range(49):
            value = value.list_value.elements.add()
        value.long_value = 7
        result = core._response(message.SerializeToString()).result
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
            response.state.result.none_value = True
            api.step.return_value = response.SerializeToString()
            with core.Module(b"artifact", library="path") as module:
                done = module.start("job", [0, False, [1]], now_millis=100)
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
            request = step.StepRequest.FromString(data)
            self.assertEqual(request.WhichOneof("event"), "start")
            self.assertEqual(request.start, "job")
            self.assertEqual(request.now_millis, 100)
            self.assertFalse(request.HasField("state"))
            self.assertEqual([arg.WhichOneof("value") for arg in request.arguments],
                             ["long_value", "bool_value", "list_value"])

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
                expected = step.StepResponse.FromString(prefix.with_suffix(".output").read_bytes())
                self.assertEqual(step.StepResponse.FromString(response.wire), expected)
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

    def test_deferred_start_blockers_and_cancellation(self):
        with core.Module(self.artifact) as module:
            start = module.start("job", defer_start=True, blockers=["InvalidPolicy"], now_millis=123)
            self.assertEqual(start.position, "start")
            self.assertEqual(start.blockers, ("InvalidPolicy",))
            self.assertEqual(module.resume(start.state, now_millis=200).state, start.state)
            ready = module.set_blockers(start.state, [], now_millis=201)
            self.assertEqual(ready.commands, ())
            waiting = module.resume(ready.state, now_millis=202)
            self.assertEqual(waiting.created_at, 123)
            self.assertEqual(len(waiting.commands), 2)
            canceled = module.cancel(waiting.state, now_millis=203)
            self.assertTrue(canceled.done)
            self.assertEqual(canceled.position, "canceled")
            self.assertEqual(module.cancel(canceled.state).state, canceled.state)
        self.assertTrue(module.closed)
        module.close()
        with self.assertRaises(core.ClosedError):
            module.resume(waiting.state)

    def test_guest_failure_is_a_result_and_invalid_state_is_an_error(self):
        with core.Module(self.artifact) as module:
            waiting = module.start("failed")
            failure = values.Failure("declined")
            failed = module.complete(waiting.state, waiting.commands[0].operation_id, failure)
            self.assertTrue(failed.done)
            self.assertEqual(failed.result, failure)
            module.validate(failed.state)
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
            with self.assertRaises(core.NativeError) as error:
                module.complete(accepted.state, first.operation_id, 8)
            self.assertEqual(error.exception.code, -5)
            module.validate(accepted.state)
            with self.assertRaises(core.NativeError) as malformed:
                module.validate(b"\x80")
            self.assertEqual(malformed.exception.code, -2)
