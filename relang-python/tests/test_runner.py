import asyncio
import base64
import json
import os
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

from relang.runner import ActionFailure, ClosedError, LibraryError, NativeError, Runner
from relang.values import Failure, encode
from relang.outcomes import IntegerProfile, Panic, ResourceDiagnostic


FIXTURES = os.environ.get("RELANG_FIXTURES")
SCRIPT = 'await request("echo", 42, 2, 1h);'


def snapshot(revision, *, attempt=False):
    request = {
        "operationId": "op", "commandKey": "store:key", "name": "echo",
        "argument": "CCo=", "deadline": "4102444800000",
    }
    state = {
        "executionId": "root", "revision": str(revision), "createdAt": "1",
        "lifecycle": "WAITING", "requests": [request], "blockers": [], "archived": [],
    }
    if attempt:
        request["attemptId"] = "send-1"
        state["work"] = dict(request)
    return state


class RunnerTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        mocked = patch("relang.runner.Native")
        self.factory = mocked.start()
        self.addCleanup(mocked.stop)
        self.native = self.factory.return_value
        self.native.runner_open.return_value = 7
        self.runner = Runner(SCRIPT, "test.pb", "echo-v1")
        self.addAsyncCleanup(self.runner.close)

    async def test_profile_and_diagnostic_survive_without_an_implicit_retry(self):
        profile = IntegerProfile(magnitude_bits=64)
        blocked = dict(snapshot(1), lifecycle="SUSPENDED", requests=[])
        blocked["blockers"] = [dict(id="limit", reason="ResourceLimit", operationId=None, deliveryId="d",
                                    diagnostic=dict(kind="bits", bound="64", location="file:4", disposition="suspend"),
                                    policy=None)]
        blocked["archived"] = [dict(id="old", reason="OutcomeUnknown", operationId="op", deliveryId=None,
                                    diagnostic=None, policy=None)]
        self.native.runner_call.return_value = blocked
        async with Runner(SCRIPT, "test.pb", "echo-v1", profile=profile) as runner:
            state = await runner.start()
            self.assertEqual(self.native.runner_open.call_args.args[0]["integerProfile"], {
                "accountingVersion": 1, "magnitudeBits": "64", "numericInputBytes": "1048576",
                "snapshotBytes": "16777216"})
            self.assertEqual(state.blockers[0].diagnostic, ResourceDiagnostic("bits", 64, "file:4", "suspend"))
            self.assertEqual(state.archived[0].reason, "OutcomeUnknown")
            self.native.runner_call.assert_called_once_with(7, {"op": "start"})

    async def test_record_cast_details_in_managed_response(self):
        record = dict(panicId="p1.cm9vdA", code="INVALID_RECORD_CAST", module="main.re", startUtf16=2, endUtf16=4)
        closed = dict(snapshot(1), lifecycle="PANICKED", panic=record, requests=[])
        self.native.runner_call.return_value = closed
        async with self.runner as runner:
            with self.assertRaises(LibraryError):
                await runner.status()
            record["recordError"] = "$.items expected [model.Row?] observed null"
            self.assertEqual((await runner.status()).panic.record_error, record["recordError"])
            record["futureField"] = "x"
            with self.assertRaises(LibraryError):
                await runner.status()
            del record["futureField"]
            record["code"] = "INVALID_NUMERIC_CAST"
            with self.assertRaises(LibraryError):
                await runner.status()

    async def test_panicked_response_must_not_authorize_work(self):
        record = dict(panicId="p1.cm9vdA", code="INTEGER_ZERO_DIVISOR", module="main.re", startUtf16=0, endUtf16=1)
        closed = dict(snapshot(1), lifecycle="PANICKED", panic=record, requests=[])
        self.native.runner_call.return_value = closed
        async with self.runner as runner:
            state = await runner.status()
            self.assertEqual(state.panic, Panic("p1.cm9vdA", "INTEGER_ZERO_DIVISOR", "main.re", 0, 1))
            for invalid in (dict(work={}), dict(nextWakeAt="1"), dict(result="CCo="),
                            dict(lifecycle="WAITING"), dict(panic=dict(record, panicId="another"))):
                self.native.runner_call.return_value = {**closed, **invalid}
                with self.assertRaises(LibraryError):
                    await runner.status()

    async def test_handler_sees_exact_int_and_returns_large_negative_int(self):
        number = 1 << 64
        waiting = snapshot(1)
        poll = snapshot(2, attempt=True)
        for request in (waiting["requests"][0], poll["requests"][0], poll["work"]):
            request["argument"] = base64.b64encode(encode(number)).decode()
        value = base64.b64encode(encode(-number)).decode()
        self.native.runner_call.side_effect = [waiting, poll, dict(snapshot(3), lifecycle="COMPLETED",
                                                                  requests=[], result=value)]
        handler = AsyncMock(return_value=-number)
        self.runner.register("echo", handler)
        async with self.runner as runner:
            state = await runner.start()
            done = await runner.deliver(state, state.requests[0])
            self.assertEqual(handler.await_args.args[0].argument, number)
            self.assertEqual(self.native.runner_call.call_args.args[1]["value"], value)
            self.assertEqual(done.result, -number)

    async def test_native_calls_run_on_one_thread_while_loop_can_progress(self):
        loop = asyncio.get_running_loop()
        threads = []

        def observe(*args):
            threads.append(threading.get_ident())

        def blocked_status(handle, request):
            observe()
            progressed = threading.Event()
            loop.call_soon_threadsafe(progressed.set)
            self.assertTrue(progressed.wait(3), "native call blocked the event loop")
            return snapshot(1)

        self.native.runner_open.side_effect = lambda _: observe() or 7
        self.native.runner_call.side_effect = blocked_status
        self.native.runner_close.side_effect = observe
        self.native.close.side_effect = observe
        async with self.runner as runner:
            self.assertEqual((await runner.status()).requests[0].argument, 42)
        await self.runner.close()
        self.assertEqual(len(threads), 4)
        self.assertEqual(len(set(threads)), 1)
        self.assertNotIn(threading.get_ident(), threads)
        self.native.runner_close.assert_called_once_with(7)
        self.native.close.assert_called_once()
        with self.assertRaises(ClosedError):
            await self.runner.status()

    async def test_cancel_during_open_still_releases_handle_on_owner_thread(self):
        loop = asyncio.get_running_loop()
        started = asyncio.Event()
        release = threading.Event()
        owners = []

        def opening(config):
            owners.append(threading.get_ident())
            loop.call_soon_threadsafe(started.set)
            self.assertTrue(release.wait(3))
            return 8

        self.native.runner_open.side_effect = opening
        self.native.runner_close.side_effect = lambda handle: owners.append(threading.get_ident())
        self.native.close.side_effect = lambda: owners.append(threading.get_ident())
        task = asyncio.create_task(self.runner.open())
        try:
            await asyncio.wait_for(started.wait(), 3)
            task.cancel()
        finally:
            release.set()
        with self.assertRaises(asyncio.CancelledError):
            await task
        self.native.runner_close.assert_called_once_with(8)
        self.assertEqual(owners, [owners[0]] * 3)

    async def test_inherited_runner_rejected_before_touching_executor(self):
        async with self.runner as runner:
            with patch("relang.runner.os.getpid", return_value=os.getpid() + 1):
                for call in (runner.status, runner.close):
                    with self.assertRaisesRegex(ClosedError, "fork"):
                        await call()
                self.native.runner_call.assert_not_called()
                self.native.runner_close.assert_not_called()
            self.native.runner_call.return_value = snapshot(1)
            self.assertEqual((await runner.status()).revision, 1)
        self.native.runner_close.assert_called_once_with(7)

    async def test_unrelated_store_does_not_wait_for_busy_store(self):
        loop = asyncio.get_running_loop()
        entered = asyncio.Event()
        released = threading.Event()

        def call(handle, request):
            if handle == 7:
                loop.call_soon_threadsafe(entered.set)
                self.assertTrue(released.wait(3))
            return snapshot(1)

        self.native.runner_open.side_effect = [7, 8]
        self.native.runner_call.side_effect = call
        async with self.runner as runner:
            task = asyncio.create_task(runner.status())
            try:
                await asyncio.wait_for(entered.wait(), 3)
                async with Runner(SCRIPT, "another.pb", "v1") as other:
                    self.assertEqual((await other.status()).revision, 1)
            finally:
                released.set()
                await task

    async def test_receipt_retry_requires_exact_attempt_and_only_retries_once(self):
        handler = AsyncMock(return_value=42)
        self.runner.register("echo", handler)
        async with self.runner as runner:
            for field in ("executionId", "operationId", "commandKey", "attemptId", None):
                current = snapshot(3, attempt=True)
                del current["work"]
                if field:
                    target = current if field == "executionId" else current["requests"][0]
                    target[field] = "changed"
                self.native.runner_call.reset_mock()
                handler.reset_mock()
                self.native.runner_call.side_effect = [
                    snapshot(1), snapshot(2, attempt=True), NativeError(-4, "stale"), current,
                    NativeError(-4, "stale again"),
                ]
                state = await runner.start()
                with self.assertRaises(NativeError):
                    await runner.deliver(state, state.requests[0])
                calls = [call.args[1] for call in self.native.runner_call.call_args_list]
                self.assertEqual([item["op"] for item in calls],
                                 ["start", "poll", "success", "status"] + ([] if field else ["success"]))
                if not field:
                    self.assertEqual(calls[-1], {**calls[2], "revision": "3"})
                handler.assert_awaited_once()

    async def test_open_error_releases_only_the_isolate(self):
        self.native.runner_open.side_effect = LibraryError("wrong build")
        with self.assertRaises(LibraryError):
            await self.runner.open()
        self.native.runner_close.assert_not_called()
        self.native.close.assert_called_once()

    async def test_registration_and_missing_handler_cannot_claim_work(self):
        with self.assertRaises(TypeError):
            self.runner.register("echo", lambda work: 42)
        self.native.runner_call.return_value = snapshot(1)
        async with self.runner as runner:
            state = await runner.start()
            with self.assertRaises(KeyError):
                await runner.deliver(state, state.requests[0])
            runner.register("echo", AsyncMock())
            with self.assertRaises(ValueError):
                runner.register("echo", AsyncMock())
        self.native.runner_call.assert_called_once_with(7, {"op": "start"})

    async def test_status_never_authorizes_a_send_if_poll_lacks_matching_work(self):
        handler = AsyncMock()
        self.runner.register("echo", handler)
        missing = snapshot(2, attempt=True)
        del missing["work"]
        wrong = snapshot(2, attempt=True)
        wrong["work"]["commandKey"] = "another-store"
        self.native.runner_call.side_effect = [snapshot(1), missing, wrong]
        async with self.runner as runner:
            state = await runner.start()
            for _ in range(2):
                with self.assertRaises(LibraryError):
                    await runner.deliver(state, state.requests[0])
        handler.assert_not_called()

    async def test_cancel_during_poll_never_invokes_handler_or_invents_a_receipt(self):
        handler = AsyncMock()
        self.runner.register("echo", handler)
        loop = asyncio.get_running_loop()
        polling = asyncio.Event()
        release = threading.Event()

        def call(handle, request):
            if request["op"] == "start":
                return snapshot(1)
            state = snapshot(2, attempt=True)
            if request["op"] == "poll":
                loop.call_soon_threadsafe(polling.set)
                self.assertTrue(release.wait(3))
            else:
                del state["work"]
            return state

        self.native.runner_call.side_effect = call
        async with self.runner as runner:
            initial = await runner.start()
            task = asyncio.create_task(runner.deliver(initial, initial.requests[0]))
            try:
                await asyncio.wait_for(polling.wait(), 3)
                task.cancel()
                with self.assertRaises(asyncio.CancelledError):
                    await task
            finally:
                release.set()
            pending = await runner.status()
            self.assertEqual(pending.requests[0].attempt_id, "send-1")
            with self.assertRaises(NativeError):
                await runner.deliver(pending, pending.requests[0])
        self.assertEqual([call.args[1]["op"] for call in self.native.runner_call.call_args_list],
                         ["start", "poll", "status"])
        handler.assert_not_called()

    async def test_deadline_rechecked_after_poll_before_handler_entry(self):
        handler = AsyncMock()
        self.runner.register("echo", handler)
        self.native.runner_call.side_effect = [snapshot(1), snapshot(2, attempt=True), snapshot(3)]
        async with self.runner as runner:
            state = await runner.start()
            with patch("relang.runner.time") as clock:
                clock.time_ns.return_value = state.requests[0].deadline * 1_000_000
                await runner.deliver(state, state.requests[0])
        handler.assert_not_called()
        reply = self.native.runner_call.call_args.args[1]
        self.assertEqual(reply["op"], "reconcile")
        self.assertEqual(reply["revision"], "2")
        self.assertEqual(reply["attemptId"], "send-1")
        self.assertTrue(reply["noEffect"] and reply["fenced"])

    async def test_expired_before_send_retains_proof_across_revision_change(self):
        handler = AsyncMock()
        self.runner.register("echo", handler)
        self.native.runner_call.side_effect = [
            snapshot(1), snapshot(2, attempt=True), NativeError(-4, "Stale"),
            snapshot(3, attempt=True), snapshot(4)]
        async with self.runner as runner:
            state = await runner.start()
            with patch("relang.runner.time") as clock:
                clock.time_ns.return_value = state.requests[0].deadline * 1_000_000
                self.assertEqual(4, (await runner.deliver(state, state.requests[0])).revision)
        handler.assert_not_called()
        calls = [call.args[1] for call in self.native.runner_call.call_args_list]
        self.assertEqual([c["op"] for c in calls], ["start", "poll", "reconcile", "status", "reconcile"])
        self.assertEqual(calls[-1], dict(calls[2], revision="3"))

    async def test_unexpected_error_is_never_reported_as_a_provider_verdict(self):
        handler = AsyncMock(side_effect=asyncio.TimeoutError())
        self.runner.register("echo", handler)
        self.native.runner_call.side_effect = [snapshot(1), snapshot(2, attempt=True)]
        async with self.runner as runner:
            state = await runner.start()
            with self.assertRaises(asyncio.TimeoutError):
                await runner.deliver(state, state.requests[0])
        self.assertEqual([call.args[1]["op"] for call in self.native.runner_call.call_args_list],
                         ["start", "poll"])


@unittest.skipUnless(FIXTURES, "requires installed wheel with native runner")
class InstalledRunnerTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "execution.pb"

    async def test_recursive_callers_survive_failed_default_and_reopen(self):
        source = (Path(FIXTURES) / "transitive-calls.re").read_text(encoding="utf-8")
        observed = []

        async def echo(work):
            observed.append(work.argument)
            if work.argument == 4:
                raise ActionFailure("offline", evidence="rejected")
            return work.argument

        async with Runner(source, self.path, "v1") as runner:
            state = await runner.start()
        for expected in (4, 14, 16):
            async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
                self.assertEqual(await runner.status(), state)
                pending, = state.requests
                self.assertEqual(pending.argument, expected)
                state = await runner.deliver(state, pending)
        self.assertEqual((state.lifecycle, state.result), ("COMPLETED", 52))
        self.assertEqual(observed, [4, 14, 16])

    async def test_lazy_backup_survives_reopen(self):
        source = ('fn read(n: Int): !Int = await request("echo", n, 1, 1h)\n'
                  '2 + (read(1) catch { original -> '
                  'let id = original.meta.id; '
                  'let recovered = read(40) catch return; '
                  'if original.meta.id == id { recovered } else { 0 } })')
        calls = []

        async def echo(work):
            calls.append(work.argument)
            if work.argument == 1:
                raise ActionFailure("offline", evidence="rejected")
            return work.argument

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            start = await runner.start()
            primary, = start.requests
            pending = await runner.deliver(start, primary)
            backup, = pending.requests
            self.assertNotEqual(primary.operation_id, backup.operation_id)
            self.assertEqual(calls, [1])

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            saved = await runner.status()
            self.assertEqual(saved.requests, (backup,))
            done = await runner.deliver(saved, backup)
            self.assertEqual(done.result, 42)
            self.assertEqual(calls, [1, 40])

    async def test_live_cancellation_preserves_success_and_definitive_failure(self):
        for result in ("success", "failure"):
            attempts = []
            entered = asyncio.Event()
            release = asyncio.Event()

            async def echo(request):
                attempts.append(request)
                entered.set()
                await release.wait()
                if result == "failure":
                    raise ActionFailure("declined", evidence="rejected")
                return request.argument

            path = self.path.with_suffix("." + result)
            async with Runner(SCRIPT, path, "v1", actions={"echo": echo}) as runner:
                state = await runner.start()
                task = asyncio.create_task(runner.deliver(state, state.requests[0]))
                try:
                    await asyncio.wait_for(entered.wait(), 3)
                    canceled = await runner.cancel(await runner.status())
                    self.assertEqual(canceled.requests, tuple(attempts))
                finally:
                    release.set()
                closed = await task
                self.assertEqual(len(attempts), 1)
                self.assertEqual(closed.lifecycle, "CANCELED")
                self.assertFalse(closed.requests)
                if result == "failure":
                    replay = await runner.failure(closed, attempts[0], "declined", evidence="rejected")
                else:
                    replay = await runner.success(closed, attempts[0], 42, evidence="handler returned")
                self.assertEqual(closed, replay)

    async def test_live_timer_advance_during_action_preserves_receipt(self):
        source = 'let h = request("echo", 42, 2, 1h); await timer(0ms); await h;'
        sends = []

        async def echo(work):
            sends.append(work)
            waiting = await runner.status()
            fired = await runner.wake(waiting)
            self.assertGreater(fired.revision, waiting.revision)
            return work.argument

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            state = await runner.start()
            done = await runner.deliver(state, state.requests[0])
            self.assertEqual(len(sends), 1)
            self.assertEqual((done.lifecycle, done.result), ("COMPLETED", 42))

    async def test_competing_isolates_cannot_publish_the_same_work(self):
        calls = []

        async def echo(work):
            calls.append(work)
            return work.argument

        async with Runner(SCRIPT, self.path, "v1", actions={"echo": echo}) as one:
            state = await one.start()
            async with Runner(SCRIPT, self.path, "v1", actions={"echo": echo}) as two:
                results = await asyncio.gather(
                    one.deliver(state, state.requests[0]), two.deliver(state, state.requests[0]),
                    return_exceptions=True)
                self.assertEqual(len(calls), 1, results)
                errors = [r for r in results if isinstance(r, NativeError)]
                self.assertEqual([e.code for e in errors], [-4], results)
                self.assertEqual((await two.status()).result, 42)

    async def test_queued_orders_against_native_fixtures(self):
        await self.check_reply_orders(Path(FIXTURES), 3, 705)

    async def test_handle_identity_across_reopened_replies(self):
        await self.check_reply_orders(Path(FIXTURES) / "handle-identity", 2, 42)

    async def test_withdraw_unsent_aliases(self):
        source = ('let a = request("echo", 7, 1, 1h); '
                  'let b = request("echo", 9, 1, 1h); '
                  'let first: Int = await a catch return; [b, b].cancel(); '
                  'if b.hasFailed() { first } else { 0 }')
        sent = []

        async def echo(work):
            sent.append(work.argument)
            return work.argument

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            start = await runner.start()
            self.assertEqual([item.argument for item in start.requests], [7, 9])
            done = await runner.deliver(start, start.requests[0])
            self.assertEqual(done.result, 7)
            self.assertEqual(done.requests, ())
        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            self.assertEqual(await runner.status(), done)
        self.assertEqual(sent, [7])

    async def test_positional_replies(self):
        await self.check_reply_orders(Path(FIXTURES) / "positional-await", 2, 42)

    async def test_withdraw_before_collection(self):
        source = ('let a = request("echo", 9, 1, 1h); let b = request("echo", 7, 1, 1h); '
                  'a.cancel(); let results: [!Int] = await [a, a, b]; '
                  'match (results[0] & results[1]) { '
                  '(x: ActionCanceled & y: ActionCanceled) -> '
                  'if x.meta.id == y.meta.id { results[2] catch 0 } else { 0 }, _ -> 0 }')
        sent = []

        async def echo(work):
            sent.append(work.argument)
            return work.argument

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            start = await runner.start()
            self.assertEqual([r.argument for r in start.requests], [7])
        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            self.assertEqual(await runner.status(), start)
            done = await runner.deliver(start, start.requests[0])
            self.assertEqual(done.result, 7)
            self.assertEqual(done.requests, ())
        self.assertEqual(sent, [7])

    async def test_losing_reply_still_completes_shared_join(self):
        await self.check_reply_orders(Path(FIXTURES) / "direct-race", 2, 42)

    async def test_direct_join_after_either_reply(self):
        await self.check_reply_orders(Path(FIXTURES) / "direct-join", 2, 42)

    async def test_stored_selection_across_reopened_replies(self):
        await self.check_reply_orders(Path(FIXTURES) / "wait-await", 2, 42)

    async def check_reply_orders(self, fixtures, count, result):
        source = (fixtures / "worker.re").read_text(encoding="utf-8")
        scenario = json.loads((fixtures / "scenario.json").read_text(encoding="utf-8"))
        for index, order in enumerate(scenario["orders"]):
            observed = []

            async def echo(request):
                observed.append(request)
                if event.get("fail"):
                    raise ActionFailure("offline", evidence="rejected")
                return request.argument

            path = self.path.with_suffix(f".{index}")
            async with Runner(source, path, "echo-v1") as runner:
                state = await runner.start()
            self.assertEqual([r.argument for r in state.requests], scenario["initial"])
            for event in order:
                async with Runner(source, path, "echo-v1", actions={"echo": echo}) as runner:
                    self.assertEqual(state, await runner.status())
                    selected = next(r for r in state.requests if r.argument == event["deliver"])
                    state = await runner.deliver(state, selected)
                    self.assertEqual([r.argument for r in state.requests], event["pending"])
                    self.assertEqual(state.result, event.get("result"))
                    self.assertEqual(observed[-1].command_key, selected.command_key)
                    self.assertEqual(observed[-1].operation_id, selected.operation_id)
                    self.assertEqual(observed[-1].execution_id, selected.execution_id)
            self.assertEqual([r.argument for r in observed], [e["deliver"] for e in order])
            self.assertEqual(len({r.command_key for r in observed}), count)
            self.assertEqual(len({r.attempt_id for r in observed}), count)
            self.assertEqual(len({r.operation_id for r in observed}), count)
            self.assertEqual((state.lifecycle, state.result), ("COMPLETED", result))

    async def test_task_cancel_leaves_uncertainty_and_exact_receipt_is_idempotent(self):
        entered = asyncio.Event()
        sent = []

        async def echo(work):
            sent.append(work)
            entered.set()
            await asyncio.Event().wait()

        async with Runner(SCRIPT, self.path, "v1", actions={"echo": echo}) as runner:
            state = await runner.start()
            task = asyncio.create_task(runner.deliver(state, state.requests[0]))
            await asyncio.wait_for(entered.wait(), 3)
            task.cancel()
            with self.assertRaises(asyncio.CancelledError):
                await task
        async with Runner(SCRIPT, self.path, "v1", actions={"echo": echo}) as runner:
            pending = await runner.status()
            self.assertEqual(pending.requests, tuple(sent))
            work = pending.requests[0]
            self.assertTrue(work.attempt_id)
            for stale in (state, pending):
                with self.assertRaises(NativeError) as error:
                    await runner.deliver(stale, stale.requests[0])
                self.assertEqual(error.exception.code, -4)
            self.assertEqual(len(sent), 1)
            done = await runner.success(pending, work, 42, evidence="provider receipt")
            self.assertEqual(done.result, 42)
            self.assertEqual(done, await runner.success(done, work, 42, evidence="provider receipt"))
            with self.assertRaises(NativeError) as conflict:
                await runner.success(done, work, 41, evidence="provider receipt")
            self.assertEqual(conflict.exception.code, -4)
            self.assertEqual(done, await runner.status())

    async def test_fenced_retry_preserves_command_key_and_failure_is_definitive(self):
        attempts = []

        async def provider(work):
            attempts.append(work)
            if len(attempts) == 1:
                raise asyncio.TimeoutError()
            raise ActionFailure("declined", evidence="rejection 2")

        async with Runner(SCRIPT, self.path, "v1", actions={"echo": provider}) as runner:
            state = await runner.start()
            with self.assertRaises(asyncio.TimeoutError):
                await runner.deliver(state, state.requests[0])
            pending = await runner.status()
            request = pending.requests[0]
            with self.assertRaises(ValueError):
                await runner.reconcile(pending, request, evidence="unknown", no_effect=True, fenced=False)
            self.assertEqual(pending, await runner.status())
            retry = await runner.reconcile(pending, request, evidence="fenced at provider",
                                           no_effect=True, fenced=True)
            failed = await runner.deliver(retry, retry.requests[0])
            self.assertEqual(attempts[0].command_key, attempts[1].command_key)
            self.assertNotEqual(attempts[0].attempt_id, attempts[1].attempt_id)
            self.assertEqual(failed.lifecycle, "FAILED")
            self.assertEqual(failed.result.message.type_name, "ActionFailed")
            fields = failed.result.message.fields
            self.assertEqual(fields["meta"].fields["sourceId"], request.operation_id)
            self.assertEqual(fields["actionError"].fields["reason"], "declined")
            self.assertFalse(failed.requests)

    async def test_cancel_fences_new_sends_but_accepts_late_evidence(self):
        async with Runner(SCRIPT, self.path, "v1",
                          actions={"echo": AsyncMock(side_effect=asyncio.TimeoutError())}) as runner:
            state = await runner.start()
            with self.assertRaises(asyncio.TimeoutError):
                await runner.deliver(state, state.requests[0])
            pending = await runner.status()
            canceled = await runner.cancel(pending)
            closed = await runner.success(canceled, pending.requests[0], 42, evidence="late")
            self.assertEqual(closed.lifecycle, "CANCELED")
            self.assertFalse(closed.requests)

    async def test_exact_integer_across_managed_restart(self):
        source = 'let n: Int | Failure = await request("echo", 18446744073709551615, 1, 1h); (n catch return) + 1;'
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
            self.assertEqual(waiting.requests[0].argument, (1 << 64) - 1)
        with self.assertRaises(NativeError) as mismatch:
            async with Runner(source, self.path, "v1", profile=IntegerProfile(magnitude_bits=64)):
                self.fail("Opened a store with a different integer profile")
        self.assertEqual(mismatch.exception.code, -3)

        async def echo(request):
            return request.argument

        async with Runner(source, self.path, "v1", actions={"echo": echo}) as runner:
            state = await runner.status()
            self.assertEqual(waiting, state)
            closed = await runner.deliver(state, state.requests[0])
            self.assertEqual(closed.result, 1 << 64)
            self.assertIs(type(closed.result), int)

    async def test_immutable_map_survives_reopen_before_and_after_update(self):
        source = ('let m: Map<Int, Int?> = { 1: none, -18446744073709551616: 42 }; '
                  'await timer(0ms); m.put(1, 3)')
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(waiting, await runner.status())
            closed = await runner.wake(waiting)
            self.assertEqual(list(closed.result.entries.items()), [(1, 3), (-(1 << 64), 42)])
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(closed, await runner.status())

    async def test_record_cast_panic_survives_restart(self):
        source = 'type Row { id: Int } await timer(0ms); ({ "id": "secret" }) as Row'
        async with Runner(source, self.path, "v1") as runner:
            closed = await runner.wake(await runner.start())
            self.assertEqual(closed.lifecycle, "PANICKED")
            self.assertEqual(closed.panic.code, "INVALID_RECORD_CAST")
            self.assertEqual(closed.panic.record_error, "$.id expected Int observed string")
            self.assertFalse(closed.requests)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), closed)

    async def test_numeric_cast_panic_survives_restart_at_operator(self):
        prefix = 'let label = "😀"; await timer(0ms); 1.5 '
        source = prefix + "as Int;"
        start = len(prefix.encode("utf-16-le")) // 2
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
            closed = await runner.wake(waiting)
            self.assertEqual(closed.lifecycle, "PANICKED")
            self.assertEqual(closed.panic.code, "INVALID_NUMERIC_CAST")
            self.assertEqual((closed.panic.start_utf16, closed.panic.end_utf16), (start, start + 2))
            self.assertFalse(closed.requests)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), closed)

    async def test_saved_absence_panics_at_bang_after_restart(self):
        prefix = 'let label = "😀"; let saved: !(Int?) = none; await timer(0ms); saved'
        source = prefix + "! catch 0;"
        start = len(prefix.encode("utf-16-le")) // 2
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
        async with Runner(source, self.path, "v1") as runner:
            closed = await runner.wake(waiting)
            self.assertEqual(closed.lifecycle, "PANICKED")
            self.assertEqual(closed.panic.code, "ABSENT_OPTIONAL")
            self.assertEqual((closed.panic.start_utf16, closed.panic.end_utf16), (start, start + 1))
            self.assertFalse(closed.requests)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), closed)

    async def test_list_bounds_panic_survives_restart_at_operator(self):
        prefix = 'let label = "😀"; await timer(0ms); [7]'
        source = prefix + "[1];"
        start = len(prefix.encode("utf-16-le")) // 2
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
            closed = await runner.wake(waiting)
            self.assertEqual(closed.lifecycle, "PANICKED")
            self.assertEqual(closed.panic.code, "LIST_BOUNDS")
            self.assertEqual((closed.panic.start_utf16, closed.panic.end_utf16), (start, start + 1))
            self.assertFalse(closed.requests)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), closed)

    async def test_exact_and_optional_casts_are_successful_results(self):
        async with Runner("(1e30 as Int & 1.5 as? Int);", self.path, "v1") as runner:
            closed = await runner.start()
            self.assertEqual(closed.lifecycle, "COMPLETED")
            self.assertIsNone(closed.panic)
            self.assertEqual(closed.result, (1000000000000000019884624838656, None))
            self.assertIs(type(closed.result[0]), int)

    async def test_panic_after_timer_is_terminal_on_reopen(self):
        source = "await timer(0ms); let n = 0; 1 / n;"
        async with Runner(source, self.path, "v1") as runner:
            state = await runner.start()
            closed = await runner.wake(state)
            self.assertEqual(closed.lifecycle, "PANICKED")
            self.assertEqual(closed.panic.code, "INTEGER_ZERO_DIVISOR")
            self.assertIsNone(closed.next_wake_at)
            self.assertFalse(closed.requests)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), closed)
            self.assertEqual(await runner.status(), closed)

    async def test_optional_fallback_is_lazy_across_reopen(self):
        source = """type Person { name: String? }
                    fn fallback(): String { await timer(0ms); return "Ada" }
                    let known: Person? = Person("Lin");
                    let absent: Person? = none;
                    let first = known?.name ?? fallback();
                    let second = absent?.name ?? fallback();
                    "$first/$second"
                    """
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
            self.assertEqual(waiting.next_wake_at, waiting.created_at)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), waiting)
            done = await runner.wake(waiting)
            self.assertEqual(done.lifecycle, "COMPLETED")
            self.assertEqual(done.result, "Lin/Ada")

    async def test_typed_arm_retains_its_binding_when_reopened(self):
        source = """type Decision = Approved | Declined
                    type Approved {}
                    type Declined { reason: String }
                    let value: Decision = Declined("later");
                    match value {
                        is Approved -> "ok",
                        d: Declined -> { await timer(0ms); d.reason }
                    }"""
        async with Runner(source, self.path, "v1") as runner:
            waiting = await runner.start()
            self.assertEqual(waiting.next_wake_at, waiting.created_at)
        async with Runner(source, self.path, "v1") as runner:
            self.assertEqual(await runner.status(), waiting)
            done = await runner.wake(waiting)
            self.assertEqual(done.lifecycle, "COMPLETED")
            self.assertEqual(done.result, "later")

    async def test_invalid_dynamic_request_keeps_the_first_receipt(self):
        source = ('var d = await request("read", 1, 1, 1h); d = timer(1h); '
                  'request("send", d, 1, 1h); 5')
        read = AsyncMock(return_value=7)
        async with Runner(source, self.path, "v1", actions={"read": read}) as runner:
            state = await runner.start()
            with self.assertRaises(NativeError) as error:
                await runner.deliver(state, state.requests[0])
            self.assertEqual(error.exception.code, -6)
        async with Runner(source, self.path, "v1", actions={"read": read}) as runner:
            ready = await runner.status()
            self.assertEqual(ready.recovery, "RESUME")
            self.assertFalse(ready.requests)
            with self.assertRaises(NativeError) as error:
                await runner.resume(ready)
            self.assertEqual(error.exception.code, -6)
            parked = await runner.status()
            self.assertEqual(parked.recovery, "CANCEL")
            self.assertFalse(parked.requests)
            self.assertEqual((await runner.cancel(parked)).lifecycle, "CANCELED")
        read.assert_awaited_once()

    async def test_timer_and_parked_guest_recovery(self):
        source = 'await timer(0ms); var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;'
        async with Runner(source, self.path, "v1") as runner:
            state = await runner.start()
            self.assertEqual(state.next_wake_at, state.created_at)
            with self.assertRaises(NativeError) as error:
                await runner.wake(state)
            self.assertEqual(error.exception.code, -6)
            parked = await runner.status()
            self.assertEqual(parked.recovery, "CANCEL")
            self.assertIsNone(parked.next_wake_at)
            self.assertEqual((await runner.cancel(parked)).lifecycle, "CANCELED")

    async def test_failure_inside_success_requires_provider_evidence(self):
        async def invalid(work):
            return [Failure.dispatch("foreign", "op", 7, "read", "offline")]

        async with Runner(SCRIPT, self.path, "v1", actions={"echo": invalid}) as runner:
            state = await runner.start()
            with self.assertRaises(NativeError) as error:
                await runner.deliver(state, state.requests[0])
            self.assertEqual(-2, error.exception.code)
            pending = await runner.status()
            request, = pending.requests
            self.assertTrue(request.attempt_id)
            done = await runner.failure(pending, request, "declined", evidence="provider receipt")
            self.assertEqual(done.result.message.fields["actionError"].fields["reason"], "declined")

    async def test_wrong_build_rejected_before_action(self):
        action = AsyncMock()
        async with Runner(SCRIPT, self.path, "v1") as runner:
            state = await runner.start()
        with self.assertRaises(NativeError) as mismatch:
            async with Runner(SCRIPT, self.path, "v2", actions={"echo": action}):
                self.fail("opened with different bindings")
        self.assertEqual(mismatch.exception.code, -3)
        async with Runner(SCRIPT, self.path, "v1") as runner:
            self.assertEqual(state, await runner.status())
        action.assert_not_called()
