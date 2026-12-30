"""Asynchronous, file-backed workflows using the managed librelang API."""

from __future__ import annotations

import asyncio
import base64
import os
import sys
import threading
import time
import unicodedata
import weakref
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from typing import Any, Awaitable, Callable, Mapping, Optional

from . import values
from .outcomes import IntegerProfile, Panic, PolicyError, ResourceDiagnostic
from ._native import ClosedError, LibraryError, Native, NativeError


@dataclass(frozen=True)
class Request:
    """Pass command_key to the provider for deduplication across attempts."""

    execution_id: str
    operation_id: str
    command_key: str
    name: str
    argument: Any
    deadline: int
    attempt_id: Optional[str]


@dataclass(frozen=True)
class Blocker:
    id: str
    reason: str
    operation_id: Optional[str]
    delivery_id: Optional[str]
    diagnostic: Optional[ResourceDiagnostic]
    policy: Optional[PolicyError]


@dataclass(frozen=True)
class Status:
    """An execution snapshot. Times are UTC milliseconds. Mutations use its revision."""

    execution_id: str
    revision: int
    lifecycle: str
    created_at: int
    requests: tuple[Request, ...]
    result: Any
    recovery: Optional[str]
    next_wake_at: Optional[int]
    blockers: tuple[Blocker, ...]
    archived: tuple[Blocker, ...]
    panic: Optional[Panic]


class ActionFailure(Exception):
    """Raise only for a definitive provider failure, never for a missing reply."""

    def __init__(self, message: str, *, evidence: str = "handler rejected"):
        if not isinstance(message, str) or not message.strip():
            raise ValueError("A definitive failure needs a message")
        if not isinstance(evidence, str) or not evidence.strip():
            raise ValueError("A definitive failure needs evidence")
        super().__init__(message)
        self.evidence = evidence


Handler = Callable[[Request], Awaitable[Any]]


# POSIX file locks fence processes, not separate native isolates in one process.
# Hold a strong reference only for the lifetime of a connection.
_registry_lock = threading.Lock()
_stores = weakref.WeakValueDictionary()


def _reset_after_fork():
    global _registry_lock, _stores
    _registry_lock = threading.Lock()
    _stores = weakref.WeakValueDictionary()


if hasattr(os, "register_at_fork"):
    os.register_at_fork(after_in_child=_reset_after_fork)


def _store_lock(path):
    key = os.path.realpath(path)
    if sys.platform == "darwin":
        key = unicodedata.normalize("NFD", key.casefold())
    with _registry_lock:
        return _stores.setdefault(key, threading.Lock())


def _blocker(item: dict) -> Blocker:
    diagnostic, policy = item["diagnostic"], item["policy"]
    reason = item["reason"]
    if (reason not in ("ResourceLimit", "InvalidPolicy", "OutcomeUnknown")
            or (diagnostic is not None) != (reason == "ResourceLimit")
            or (policy is not None) != (reason == "InvalidPolicy")):
        raise ValueError("Invalid blocker")
    if diagnostic is not None:
        bound = diagnostic["bound"]
        if str(int(bound)) != bound:
            raise ValueError("Expected a canonical bound")
        diagnostic = ResourceDiagnostic(diagnostic["kind"], int(bound), diagnostic["location"],
                                        diagnostic["disposition"])
    if policy is not None:
        policy = PolicyError(policy["family"], policy["operation"], policy["setting"], policy["location"])
    return Blocker(values._text(item["id"], name=True), reason, item["operationId"], item["deliveryId"],
                   diagnostic, policy)


def _response(data: dict, profile: IntegerProfile) -> tuple[Status, Optional[Request]]:
    execution = values._text(data["executionId"], name=True)
    panic = None
    if data["lifecycle"] == "PANICKED":
        record = data["panic"]
        fields = {"panicId", "code", "module", "startUtf16", "endUtf16"}
        if record["code"] == "INVALID_RECORD_CAST":
            fields.add("recordError")
        if set(record) != fields:
            raise ValueError("Invalid panic fields")
        panic = Panic(record["panicId"], record["code"], record["module"],
                      record["startUtf16"], record["endUtf16"], record.get("recordError"))._check(execution)
        if (any(key in data for key in ("work", "result", "nextWakeAt", "recovery")) or data["blockers"]
                or any(not item.get("attemptId") for item in data["requests"])):
            raise ValueError("Invalid work or recovery on panic")
    elif "panic" in data:
        raise ValueError("Unexpected panic record")
    if type(data["blockers"]) is not list or type(data["archived"]) is not list:
        raise ValueError("Expected active and archived blocker arrays")

    def decode(text):
        return values._decode_managed(base64.b64decode(text, validate=True), profile.magnitude_bits)

    def request(item):
        return Request(execution, item["operationId"], item["commandKey"], item["name"],
                       decode(item["argument"]), int(item["deadline"]), item.get("attemptId"))

    state = Status(execution, int(data["revision"]), data["lifecycle"], int(data["createdAt"]),
                   tuple(request(item) for item in data["requests"]),
                   decode(data["result"]) if "result" in data else None, data.get("recovery"),
                   int(data["nextWakeAt"]) if "nextWakeAt" in data else None,
                   tuple(map(_blocker, data["blockers"])), tuple(map(_blocker, data["archived"])), panic)
    return state, request(data["work"]) if "work" in data else None


class Runner:
    """Use one async context per store connection. Closing never cancels a workflow."""

    def __init__(self, source: str, path, bindings: str, *,
                 actions: Optional[Mapping[str, Handler]] = None, library=None,
                 profile: IntegerProfile = IntegerProfile()):
        if not isinstance(profile, IntegerProfile):
            raise TypeError("Expected IntegerProfile")
        self._profile = profile
        self._config = {"source": source, "path": os.fspath(path), "bindings": bindings,
                        "integerProfile": profile._json()}
        self._pid = os.getpid()
        self._library = library
        self._actions: dict[str, Handler] = {}
        self._pool = None
        self._closing = None
        self._active = False
        self._native = None
        self._handle = None
        for name, handler in (actions or {}).items():
            self.register(name, handler)

    def register(self, name: str, handler: Handler) -> None:
        """Register an async handler taking the newly polled Request."""
        self._check_process()
        if self._closing is not None:
            raise ClosedError("Runner is closed")
        if not isinstance(name, str) or not name.strip() or name in self._actions:
            raise ValueError("Expected a unique, nonempty action name")
        if not (asyncio.iscoroutinefunction(handler)
                or asyncio.iscoroutinefunction(getattr(handler, "__call__", None))):
            raise TypeError("An action handler must be async")
        self._actions[name] = handler

    def _open(self):
        self._native = Native(self._library)
        path = self._config["path"]
        if not isinstance(path, str) or not path.strip() or "\0" in path:
            raise NativeError(-2, "Expected a checkpoint path")
        # Pass the original components to native validation, including any '..'.
        if not os.path.isabs(path):
            path = os.path.join(os.getcwd(), path)
        self._store = _store_lock(path)
        with self._store:
            self._handle = self._native.runner_open({**self._config, "path": path})

    def _close(self):
        if self._native is not None:
            try:
                if self._handle is not None:
                    self._native.runner_close(self._handle)
            finally:
                self._native.close()

    async def open(self) -> Runner:
        """Validate the library, script and existing store without starting work."""
        self._check_process()
        if self._pool is not None or self._closing is not None:
            raise ClosedError("Use a fresh Runner for each connection")
        self._pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="relang")
        try:
            await asyncio.get_running_loop().run_in_executor(self._pool, self._open)
            if self._closing is not None:
                raise ClosedError("Runner closed while opening")
            self._active = True
            return self
        except BaseException:
            await self.close()
            raise

    async def close(self) -> None:
        """Release the handle and isolate on their owner thread, even after cancellation."""
        self._check_process()
        if self._closing is None:
            self._active = False
            loop = asyncio.get_running_loop()
            if self._pool is None:
                self._closing = loop.create_future()
                self._closing.set_result(None)
            else:
                # The single worker queues teardown behind any still-running native call.
                self._closing = loop.run_in_executor(self._pool, self._close)
                self._pool.shutdown(wait=False)
        await asyncio.shield(self._closing)

    async def __aenter__(self) -> Runner:
        return await self.open()

    async def __aexit__(self, exc_type, exc, tb):
        await self.close()

    def _check_process(self):
        if os.getpid() != self._pid:
            raise ClosedError("Open a new Runner after a fork")

    def _check(self):
        self._check_process()
        if not self._active:
            raise ClosedError("Runner is not open")

    def _exchange(self, payload, delivery_evidence):
        if payload["op"] == "success":
            payload["value"] = base64.b64encode(values.encode(payload["value"])).decode("ascii")
        with self._store:
            try:
                result = self._native.runner_call(self._handle, payload)
            except NativeError as conflict:
                if not delivery_evidence or conflict.code != -4:
                    raise
                # Cancellation or a timer can advance the execution while the handler
                # runs. Rebind the encoded receipt once, never the action itself.
                current = self._native.runner_call(self._handle, {"op": "status"})
                if (current["executionId"] != payload["executionId"]
                        or int(current["revision"]) <= int(payload["revision"])
                        or not any(all(item.get(field) == payload[field]
                                       for field in ("operationId", "commandKey", "attemptId"))
                                   for item in current["requests"])):
                    raise
                result = self._native.runner_call(self._handle, {**payload, "revision": current["revision"]})
        try:
            return _response(result, self._profile)
        except (ValueError, KeyError, TypeError) as exc:
            raise LibraryError("Malformed runner response. Check status before retrying.") from exc

    async def _call(self, op: str, state: Optional[Status] = None, *, delivery_evidence=False, **fields):
        self._check()
        if state is not None:
            fields.update(executionId=state.execution_id, revision=str(state.revision))
        fields["op"] = op
        return await asyncio.get_running_loop().run_in_executor(self._pool, self._exchange, fields, delivery_evidence)

    async def start(self) -> Status:
        """Start once, or replay an admitted start when status reports START."""
        return (await self._call("start"))[0]

    async def status(self) -> Status:
        """Inspect the store without firing timers or sending actions."""
        return (await self._call("status"))[0]

    async def cancel(self, state: Status) -> Status:
        """Close the owner. Already issued attempts may still need reconciliation."""
        return (await self._call("cancel", state))[0]

    async def resume(self, state: Status) -> Status:
        """Process one admitted input, ready continuation or eligible deadline."""
        return (await self._call("resume", state))[0]

    async def wake(self, state: Status) -> Status:
        """Wait for the reported deadline and resume once using the same revision."""
        self._check()
        if state.next_wake_at is None:
            raise ValueError("No scheduled wake-up")
        await asyncio.sleep(max(0, state.next_wake_at / 1000 - time.time()))
        return await self.resume(state)

    async def deliver(self, state: Status, request: Request) -> Status:
        """Poll one chosen request and run its handler only for newly committed work.

        Cancellation, timeouts and unexpected exceptions propagate. Inspect status and
        reconcile an uncertain attempt using provider evidence before another delivery.
        """
        self._check()
        if request.attempt_id is not None:
            raise NativeError(-4, "Reconcile the uncertain attempt before delivery")
        if request.execution_id != state.execution_id or request not in state.requests:
            raise NativeError(-4, "Request does not belong to this execution snapshot")
        handler = self._actions[request.name]
        polled, work = await self._call("poll", state, operationId=request.operation_id)
        self._check()
        if (work is None or not work.attempt_id or work.operation_id != request.operation_id
                or work.command_key != request.command_key or work.name != request.name
                or work.execution_id != state.execution_id):
            raise LibraryError("Poll did not return matching work. Inspect status")
        if time.time_ns() // 1_000_000 >= work.deadline:
            # No handler saw this attempt, and no send is queued for later.
            return await self._reply("reconcile", polled, work, "expired before handler invocation",
                                     delivery_evidence=True, noEffect=True, fenced=True)
        try:
            value = await handler(work)
        except ActionFailure as failure:
            return await self._reply("failure", polled, work, failure.evidence,
                                     delivery_evidence=True, message=str(failure))
        return await self._reply("success", polled, work, "handler returned", delivery_evidence=True, value=value)

    async def _reply(self, op, state, request, evidence, **fields):
        self._check()
        if request.execution_id != state.execution_id or not request.attempt_id:
            raise NativeError(-4, "Expected an attempt from this execution")
        return (await self._call(op, state, operationId=request.operation_id,
                                 commandKey=request.command_key, attemptId=request.attempt_id,
                                 evidence=evidence, **fields))[0]

    async def success(self, state: Status, request: Request, value: Any, *, evidence: str) -> Status:
        """Confirm an observed result. Repeat only with an identical receipt."""
        return await self._reply("success", state, request, evidence, value=value)

    async def failure(self, state: Status, request: Request, message: str, *, evidence: str) -> Status:
        """Confirm a definitive provider failure."""
        return await self._reply("failure", state, request, evidence, message=message)

    async def reconcile(self, state: Status, request: Request, *,
                        evidence: str, no_effect: bool, fenced: bool) -> Status:
        """Invalidate only after proving no effect and fencing every delayed send."""
        if no_effect is not True or fenced is not True:
            raise ValueError("Both proof of no effect and fencing are required")
        return await self._reply("reconcile", state, request, evidence, noEffect=True, fenced=True)
