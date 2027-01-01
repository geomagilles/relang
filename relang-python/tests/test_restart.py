"""Cross-process checks run against the installed wheel and the 064 fixtures."""
import asyncio
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from relang.core import Module
from relang.values import HandleRef, encode
from relang.runner import NativeError, Runner

FIXTURES = Path(os.environ.get("RELANG_FIXTURES", "."))
SCRIPT = 'await request("echo", 7, 2, 1h);'


async def interrupt(store):
    async def external_action(work):
        # The provider has committed, but the SDK never sees a return value.
        with (store / "receipt").open("x") as receipt:
            json.dump([work.command_key, work.attempt_id, work.argument], receipt)
            receipt.flush()
            os.fsync(receipt.fileno())
        os._exit(86)

    async with Runner(SCRIPT, store / "state", "v1", actions={"echo": external_action}) as runner:
        state = await runner.start()
        await runner.deliver(state, state.requests[0])


def start(store, order):
    with Module((FIXTURES / "queued.rbc").read_bytes()) as module:
        step = module.start(f"queued-{order}")
        assert step.wire == (FIXTURES / f"{order}-0.output").read_bytes()
        (store / "state").write_bytes(step.state)
        (store / "commands").write_text(json.dumps(
            [(cmd.argument, cmd.operation_id) for cmd in step.commands]))


async def start_draws(store):
    source = (FIXTURES / "draws.re").read_text()
    async with Runner(source, store / "state", "v1") as runner:
        waiting = await runner.start()
    with Module((FIXTURES / "draws.rbc").read_bytes()) as module:
        step = module.start(waiting.execution_id, now_millis=1000)
        timer, = step.timers
        (store / "raw").write_bytes(step.state)
        (store / "timer").write_text(timer.operation_id)


async def start_order(store):
    source = (FIXTURES / "worker.re").read_text()
    async with Runner(source, store / "state", "v1") as runner:
        state = await runner.start()
        (store / "identity").write_text(json.dumps(
            [state.execution_id, [r.command_key for r in state.requests]]))


@unittest.skipUnless(os.environ.get("RELANG_FIXTURES"), "requires installed wheel")
class RestartTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.store = Path(temp.name)

    def child(self, mode, order=0, expected=0):
        proc = subprocess.run([sys.executable, "-I", __file__, mode, str(self.store), str(order)],
                              timeout=30, capture_output=True, text=True)
        self.assertEqual(expected, proc.returncode, proc.stderr)

    def test_core_resume_in_new_host_matches_each_native_response(self):
        orders = json.loads((FIXTURES / "scenario.json").read_text())["orders"]
        self.assertEqual(2, len(orders))
        for order, events in enumerate(orders):
            self.child("start", order)
            state = (self.store / "state").read_bytes()
            pending = dict(json.loads((self.store / "commands").read_text()))
            with Module((FIXTURES / "queued.rbc").read_bytes()) as module:
                module.validate(state)
                for index, event in enumerate(events, 1):
                    value = event["deliver"]
                    step = module.complete(state, pending.pop(value), value)
                    self.assertEqual((FIXTURES / f"{order}-{index}.output").read_bytes(), step.wire)
                    state = step.state
                    pending.update((c.argument, c.operation_id) for c in step.commands)
                    self.assertEqual(event["pending"], list(pending))
                self.assertEqual(705, step.result)

    async def test_random_draws_match_across_managed_and_raw_restarts(self):
        await asyncio.to_thread(self.child, "draws")
        source = (FIXTURES / "draws.re").read_text()
        async with Runner(source, self.store / "state", "v1") as runner:
            waiting = await runner.status()
            done = await runner.wake(waiting)
            self.assertEqual(done, await runner.status())
        self.assertEqual(2, len(done.result))
        for draw in done.result:
            self.assertIs(type(draw), float)
            self.assertTrue(0 <= draw < 1)
        with Module((FIXTURES / "draws.rbc").read_bytes()) as module:
            state = (self.store / "raw").read_bytes()
            timer = (self.store / "timer").read_text()
            for time in (1000, 2000):
                reply = module.fire_timer(state, timer, time, now_millis=time)
                self.assertEqual(done.result, reply.result)

    async def test_reopen_both_managed_orders(self):
        source = (FIXTURES / "worker.re").read_text()
        scenario = json.loads((FIXTURES / "scenario.json").read_text())
        parent = self.store
        for order, events in enumerate(scenario["orders"]):
            self.store = parent / str(order)
            self.store.mkdir()
            await asyncio.to_thread(self.child, "order", order)
            execution, keys = json.loads((self.store / "identity").read_text())
            sent = []

            async def echo(work):
                sent.append((work.command_key, work.operation_id, work.attempt_id))
                return work.argument

            async with Runner(source, self.store / "state", "v1", actions={"echo": echo}) as runner:
                state = await runner.status()
                self.assertEqual(execution, state.execution_id)
                self.assertEqual(keys, [r.command_key for r in state.requests])
                self.assertEqual(scenario["initial"], [r.argument for r in state.requests])
                for event in events:
                    request = next(r for r in state.requests if r.argument == event["deliver"])
                    state = await runner.deliver(state, request)
                    self.assertEqual((request.command_key, request.operation_id), sent[-1][:2])
                    self.assertEqual(event["pending"], [r.argument for r in state.requests])
                self.assertEqual(705, state.result)
                self.assertEqual(3, len(sent))
                for ids in zip(*sent):
                    self.assertTrue(all(ids))
                    self.assertEqual(3, len(set(ids)))

    async def test_managed_request_rejects_timer_before_start(self):
        script = 'let h = request("echo", timer(1h), 1, 1h); [h];'
        with self.assertRaisesRegex(NativeError, "RL2030"):
            async with Runner(script, self.store / "timer", "v1"):
                self.fail("A timer cannot be sent as an action argument")

    async def test_managed_handles_remain_inspectable_but_cannot_be_sent_back(self):
        script = 'let h = request("echo", 7, 1, 1h); [h];'
        path = self.store / "handles"
        async with Runner(script, path, "v1") as runner:
            state = await runner.start()
            request, = state.requests
            self.assertEqual(state.result, [HandleRef(request.operation_id)])
            self.assertEqual(request.argument, 7)
            with self.assertRaises(ValueError):
                encode(state.result)
        async with Runner(script, path, "v1") as runner:
            self.assertEqual(state, await runner.status())

    async def test_overdeep_handler_result_leaves_attempt_recoverable(self):
        value = 1
        for _ in range(49):
            value = [value]

        async def oversized(work):
            return value

        path = self.store / "deep"
        async with Runner(SCRIPT, path, "v1", actions={"echo": oversized}) as runner:
            state = await runner.start()
            with self.assertRaises(ValueError):
                await runner.deliver(state, state.requests[0])
        async with Runner(SCRIPT, path, "v1") as runner:
            pending = await runner.status()
            request, = pending.requests
            self.assertTrue(request.attempt_id)
            self.assertEqual(state.requests[0].command_key, request.command_key)
            self.assertEqual("CANCELED", (await runner.cancel(pending)).lifecycle)

    async def test_interrupted_handler_reconciles_without_second_send(self):
        await asyncio.to_thread(self.child, "interrupt", expected=86)
        key, attempt, result = json.loads((self.store / "receipt").read_text())
        calls = []

        async def duplicate(work):
            calls.append(work)

        async with Runner(SCRIPT, self.store / "state", "v1", actions={"echo": duplicate}) as runner:
            state = await runner.status()
            request, = state.requests
            self.assertEqual((key, attempt), (request.command_key, request.attempt_id))
            with self.assertRaises(NativeError):
                await runner.deliver(state, request)
            done = await runner.success(state, request, result, evidence="receipt")
            self.assertEqual(7, done.result)
            self.assertEqual(done, await runner.success(done, request, result, evidence="receipt"))
            self.assertEqual([], calls)


if __name__ == "__main__":
    mode, directory, index = sys.argv[1:]
    if mode == "interrupt":
        asyncio.run(interrupt(Path(directory)))
    elif mode == "start":
        start(Path(directory), int(index))
    elif mode == "draws":
        asyncio.run(start_draws(Path(directory)))
    elif mode == "order":
        asyncio.run(start_order(Path(directory)))
    else:
        raise ValueError(mode)
