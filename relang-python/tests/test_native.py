import base64
import ctypes
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

from relang import _native, core, values
from relang._proto import step_pb2 as step
from relang._proto.resumable_state_pb2 import LocalValue
from relang._native import ClosedError, LibraryError, Native, NativeError


class DiscoveryTests(unittest.TestCase):
    def test_explicit_missing_library_never_falls_back_to_packaged_binary(self):
        with TemporaryDirectory() as directory:
            with self.assertRaisesRegex(LibraryError, "missing-library"):
                Native(Path(directory) / "missing-library")

    def test_rejects_misleading_buffer_length_before_reading_native_memory(self):
        class Misleading(bytes):
            def __len__(self):
                return 4096

        with self.assertRaises(TypeError):
            _native._input(Misleading(b"x"), 4096, -2)

    def test_short_buffer_reads_the_stored_result_without_repeating_the_event(self):
        native = object.__new__(Native)
        native._thread = 3
        native._check = Mock()
        native._lib = Mock()
        size = 65537
        native._lib.relang_step.return_value = size
        native._lib.relang_step_result.return_value = size
        self.assertEqual(len(native.step(1, b"event")), size)
        native._lib.relang_step.assert_called_once()
        native._lib.relang_step_result.assert_called_once()
        native._lib.relang_step_result.return_value = size - 1
        with self.assertRaises(LibraryError):
            native.step(1, b"event")

    def test_missing_symbol_fails_before_creating_an_isolate(self):
        library = Mock()
        del library.relang_runner_result
        with patch.object(ctypes, "CDLL", return_value=library):
            with self.assertRaisesRegex(LibraryError, "relang_runner_result"):
                Native()
        library.graal_create_isolate.assert_not_called()

    def test_rejects_bad_versions_and_tears_down_on_initialization_failure(self):
        def create(_, __, ptr):
            ctypes.cast(ptr, ctypes.POINTER(ctypes.c_void_p))[0] = 123
            return 0

        with TemporaryDirectory() as directory, patch.object(_native, "_PACKAGE", Path(directory)):
            Path(directory, "semantics.txt").write_text("a" * 64, encoding="ascii")
            for step, runner in [(0, 3), (1, 3), (2, 2), (2, 3), (3, 2), (3, 4), (4, 3), (3, 3)]:
                with self.subTest(step=step, runner=runner):
                    library = Mock()
                    library.graal_create_isolate.side_effect = create
                    library.graal_tear_down_isolate.return_value = 0
                    library.relang_abi_version.return_value = step
                    library.relang_runner_abi_version.return_value = runner
                    with patch.object(ctypes, "CDLL", return_value=library), patch.object(
                        _native, "_read", side_effect=[b"0.1.0", b"b" * 64]
                    ):
                        expected = "semantics" if step == runner == 3 else "ABI"
                        with self.assertRaisesRegex(LibraryError, expected):
                            Native()
                    library.graal_tear_down_isolate.assert_called_once()
                    library.relang_runner_open.assert_not_called()


@unittest.skipUnless(os.environ.get("RELANG_FIXTURES"), "requires packaged librelang and JVM fixtures")
class NativeTests(unittest.TestCase):
    def setUp(self):
        self.fixtures = Path(os.environ["RELANG_FIXTURES"])
        self.native = Native()
        self.addCleanup(self.native.close)
        self.module = self.native.load((self.fixtures / "queued.rbc").read_bytes())

    def test_sealed_result_keeps_its_member_tag_after_reopen(self):
        source = """sealed type Status = Pending | Paid
                    type Pending: Status {}
                    type Paid: Status { id: Int }
                    let receipt: Status = Paid(42);
                    receipt"""
        with TemporaryDirectory() as directory:
            config = dict(source=source, bindings="v1", path=str(Path(directory) / "receipt"))
            for op in ("start", "status"):
                runner = self.native.runner_open(config)
                try:
                    result = self.native.runner_call(runner, {"op": op})["result"]
                    self.assertEqual(values.Record("Paid", {"id": 42}), values.decode(base64.b64decode(result)))
                finally:
                    self.native.runner_close(runner)

    def test_native_product_reply_preserves_grouping_across_reopen(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        config = dict(source='await request("echo", 1, 1, 1h);', bindings="v1", path=str(Path(temp.name) / "pairs"))
        runner = self.native.runner_open(config)
        call = self.native.runner_call
        start = call(runner, {"op": "start"})
        polled = call(runner, dict(op="poll", executionId=start["executionId"],
                                   revision=start["revision"], operationId=start["requests"][0]["operationId"]))
        before = call(runner, {"op": "status"})
        reply = {key: polled["work"][key] for key in ("operationId", "attemptId", "commandKey")}
        reply.update(op="success", executionId=start["executionId"], revision=polled["revision"], evidence="receipt")
        try:
            malformed = LocalValue()
            for item in (1, 2, 3):
                malformed.product_value.components.add(long_value=item)
            reply["value"] = base64.b64encode(malformed.SerializeToString()).decode()
            with self.assertRaises(NativeError) as error:
                call(runner, reply)
            self.assertEqual(-2, error.exception.code)
            self.assertEqual(before, call(runner, {"op": "status"}))
            pair = ((1, 1), (2, 3))
            reply["value"] = base64.b64encode(values.encode(pair)).decode()
            call(runner, reply)
        finally:
            self.native.runner_close(runner)
        runner = self.native.runner_open(config)
        try:
            result = call(runner, {"op": "status"})["result"]
            self.assertEqual(pair, values.decode(base64.b64decode(result)))
        finally:
            self.native.runner_close(runner)

    def test_native_reply_depth_is_checked_before_admission(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        config = dict(source='await request("echo", 1, 1, 1h);', bindings="v1", path=str(Path(temp.name) / "depth"))
        runner = self.native.runner_open(config)
        call = self.native.runner_call
        start = call(runner, {"op": "start"})
        polled = call(runner, dict(op="poll", executionId=start["executionId"],
                                   revision=start["revision"], operationId=start["requests"][0]["operationId"]))
        before = call(runner, {"op": "status"})
        reply = {key: polled["work"][key] for key in ("operationId", "attemptId", "commandKey")}
        reply.update(op="success", executionId=start["executionId"], revision=polled["revision"], evidence="receipt")
        value = LocalValue(long_value=1)
        for depth in range(1, 51):
            outer = LocalValue()
            outer.list_value.elements.add().CopyFrom(value)
            value = outer
            if depth >= 49:
                reply["value"] = base64.b64encode(value.SerializeToString()).decode()
                with self.assertRaises(NativeError) as error:
                    call(runner, reply)
                self.assertEqual(-2, error.exception.code)
                self.native.runner_close(runner)
                runner = self.native.runner_open(config)
                self.assertEqual(before, call(runner, {"op": "status"}))
        self.native.runner_close(runner)

    def test_jvm_parity_and_response_ownership(self):
        self.assertEqual(self.native.semantics, (self.fixtures / "semantics").read_text().strip())
        outputs = []
        for order in range(2):
            for event in range(4):
                prefix = self.fixtures / f"{order}-{event}"
                data = self.native.step(self.module, prefix.with_suffix(".input").read_bytes())
                outputs.append((data, prefix.with_suffix(".output")))
                self.native.validate(self.module, prefix.with_suffix(".state").read_bytes())
        self.native.unload(self.module)
        self.native.close()
        for data, expected in outputs:
            self.assertEqual(data, expected.read_bytes())

    def test_large_step_response_grows_buffer_and_preserves_binary_data(self):
        identifier = b"a" * 65536
        request = step.StepRequest(start=identifier.decode(), integer_profile=core.IntegerProfile()._proto(),
                                   control=step.Control(generation=1, revision=1, lifecycle="Running"))
        data = self.native.step(self.module, core._frame(request))
        self.assertGreater(len(data), 65536)
        self.assertIn(identifier, data)

    def test_wrong_thread_and_invalid_handles_leave_original_handle_usable(self):
        with ThreadPoolExecutor(max_workers=1) as pool:
            for operation, args in [(self.native.close, ()), (self.native.unload, (self.module,))]:
                with self.assertRaisesRegex(ClosedError, "thread"):
                    pool.submit(operation, *args).result()
        for bad in (0, -1, True, self.module + (1 << 64)):
            with self.assertRaises(NativeError) as error:
                self.native.unload(bad)
            self.assertEqual(error.exception.code, -1)
        self.native.unload(self.module)
        with self.assertRaises(NativeError) as error:
            self.native.unload(self.module)
        self.assertEqual(error.exception.code, -1)
        self.native.close()
        self.native.close()
        self.assertTrue(self.native.closed)
        with self.assertRaises(ClosedError):
            self.native.load(b"invalid")

    def test_managed_result_reads_do_not_repeat_start_or_replace_previous_values(self):
        with TemporaryDirectory() as directory:
            config = {"source": "42;", "bindings": "echo/1", "path": str(Path(directory) / "job.pb")}
            handle = self.native.runner_open(config)
            self.assertNotIn("abi", config)
            self.assertNotIn("semantics", config)
            with self.assertRaises(NativeError) as invalid:
                self.native.runner_call(handle, {"op": "start", "extra": True})
            self.assertEqual(invalid.exception.code, -2)
            with self.assertRaises(NativeError) as step:
                self.native.step(self.module, b"")
            self.assertEqual(step.exception.code, -2)
            self.assertNotEqual(str(step.exception), str(invalid.exception))
            self.assertFalse(Path(config["path"]).exists())
            started = self.native.runner_call(handle, {"op": "start"})
            self.assertEqual(started["result"], "CCo=")
            self.assertEqual(started, self.native.runner_call(handle, {"op": "status"}))
            self.native.runner_close(handle)
            with self.assertRaises(NativeError) as closed:
                self.native.runner_call(handle, {"op": "status"})
            self.assertEqual(closed.exception.code, -1)
            with Native() as other:
                reopened = other.runner_open(config)
                self.assertEqual(other.runner_call(reopened, {"op": "status"}), started)
                other.runner_close(reopened)
            self.assertTrue(other.closed)
