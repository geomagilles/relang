"""Replay the managed journal through the C ABI, with a new host for every call."""
import base64
import concurrent.futures
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import time

OUT, QUEUED = map(Path, sys.argv[1:])
SEMANTICS = (OUT / "fixtures" / "semantics").read_text()
SCRIPT = 'await request("echo", 7, 2, 1h);'
WRITES = ("prepare", "checkpoint", "finalize")
EVENT = ("admit", *WRITES)


def integer(value):
    wire = bytearray([8])
    while value >= 128:
        wire.append(value % 128 + 128)
        value >>= 7
    wire.append(value)
    return base64.b64encode(wire).decode()


def invoke(path, op, prior=None, *, source=SCRIPT, crash=None, expect=0, bindings="echo/1", **fields):
    cfg = dict(abi=3, semantics=SEMANTICS, source=source, bindings=bindings, path=str(path),
               integerProfile=dict(accountingVersion=1, magnitudeBits="1048576",
                                   numericInputBytes="1048576", snapshotBytes="16777216"))
    request = dict(op=op, **fields)
    if prior is not None:
        request.update(executionId=prior["executionId"], revision=prior["revision"])
    env = os.environ.copy()
    if crash:
        env["RELANG_TEST_CRASH"] = crash
    exe = OUT / ("interrupted" if crash else "journal")
    proc = subprocess.run([exe], input=json.dumps(cfg) + "\n" + json.dumps(request) + "\n",
                          stdout=subprocess.PIPE, text=True, env=env, timeout=30)
    stdout = proc.stdout
    assert proc.returncode == (86 if crash else 0), (proc.returncode, request, stdout, crash)
    if crash:
        return
    code, body = stdout.split("\n", 1)
    if expect is None:
        return int(code), body
    assert int(code) == expect, (path, request, code, body)
    if not expect:
        return json.loads(body)


def identity(work):
    return {k: work[k] for k in ("operationId", "attemptId", "commandKey")}


def receipt(work):
    return dict(**identity(work), evidence="external receipt", value=work["argument"])


def poll(path, state, **kwargs):
    return invoke(path, "poll", state, operationId=state["requests"][0]["operationId"], **kwargs)


def complete(state):
    assert state["lifecycle"] == "COMPLETED" and state["result"] == integer(7), state
    assert not state["requests"] and "work" not in state, state


def withdraw_unsent():
    path = OUT / "withdraw-unsent"
    source = ('let a = request("echo", 7, 1, 1h); '
              'let b = request("echo", 9, 1, 1h); '
              'let first: Int = await a catch return; [b, b].cancel(); '
              'if b.hasFailed() { first } else { 0 }')
    start = invoke(path, "start", source=source)
    assert len(start["requests"]) == 2
    first = poll(path, start, source=source)
    reply = receipt(first["work"])
    invoke(path, "success", first, source=source, crash="after-admit", **reply)
    done = invoke(path, "success", first, source=source, **reply)
    complete(done)
    assert invoke(path, "status", source=source) == done


def withdraw_before_collection():
    path = OUT / "withdraw-before-collection"
    source = ('let a = request("echo", 9, 1, 1h); let b = request("echo", 7, 1, 1h); '
              'a.cancel(); let results: [!Int] = await [a, a, b]; '
              'match (results[0] & results[1]) { '
              '(x: ActionCanceled & y: ActionCanceled) -> '
              'if x.meta.id == y.meta.id { results[2] catch 0 } else { 0 }, _ -> 0 }')
    start = invoke(path, "start", source=source)
    assert [r["argument"] for r in start["requests"]] == [integer(7)]
    assert invoke(path, "status", source=source) == start
    only = poll(path, start, source=source)
    assert only["work"]["argument"] == integer(7)
    complete(invoke(path, "success", only, source=source, **receipt(only["work"])))


def lazy_backup():
    path = OUT / "lazy-backup"
    source = ('fn read(n: Int): !Int = await request("echo", n, 1, 1h)\n'
              '2 + (read(1) catch { original -> '
              'let id = original.meta.id; '
              'let recovered = read(5) catch return; '
              'if original.meta.id == id { recovered } else { 0 } })')
    start = invoke(path, "start", source=source)
    assert len(start["requests"]) == 1
    first = poll(path, start, source=source)
    failure = dict(**identity(first["work"]), evidence="rejected", message="offline")
    invoke(path, "failure", first, source=source, crash="after-admit", **failure)
    pending = invoke(path, "failure", first, source=source, **failure)
    assert len(pending["requests"]) == 1
    backup = poll(path, pending, source=source)
    assert backup["work"]["operationId"] != first["work"]["operationId"]
    assert backup["work"]["argument"] == integer(5)
    complete(invoke(path, "success", backup, source=source, **receipt(backup["work"])))


def replay_orders(directory, command_count, result):
    source = (directory / "worker.re").read_text()
    scenario = json.loads((directory / "scenario.json").read_text())
    assert scenario["orders"]
    for i, events in enumerate(scenario["orders"]):
        path = OUT / f"{directory.name}-order-{i}"
        state = invoke(path, "start", source=source)
        keys = set()
        expected = scenario["initial"]
        for event in events:
            assert [r["argument"] for r in state["requests"]] == list(map(integer, expected)), state
            request = next(r for r in state["requests"] if r["argument"] == integer(event["deliver"]))
            intent = invoke(path, "poll", state, source=source, operationId=request["operationId"])
            work = intent["work"]
            assert work["commandKey"] == request["commandKey"] and work["name"] == "echo"
            keys.add(work["commandKey"])
            if event.get("fail"):
                state = invoke(path, "failure", intent, source=source, **identity(work),
                               message="offline", evidence="rejected")
            else:
                state = invoke(path, "success", intent, source=source, **receipt(work))
            assert state == invoke(path, "status", source=source)
            expected = event["pending"]
        assert not state["requests"] and len(keys) == command_count
        assert state["result"] == integer(events[-1]["result"]) == integer(result)
    print(f"{directory.name} returned {result} with {command_count} unique command keys per order.")


def committed(phase):
    return phase == "after-checkpoint" or phase.endswith("-finalize") or phase.endswith("-acknowledge")


def restart(path, phase):
    invoke(path, "start", crash=phase)
    after_crash = time.time_ns() // 1_000_000
    if phase == "before-admit":
        invoke(path, "status", expect=-4)
        state = invoke(path, "start")
    else:
        status = invoke(path, "status")
        if committed(phase):
            state = status
        else:
            assert status["lifecycle"] == "STARTING", status
            state = invoke(path, "start")
            assert state["executionId"] == status["executionId"]
        assert int(state["createdAt"]) <= after_crash
    assert len(state["requests"]) == 1 and "attemptId" not in state["requests"][0]
    assert int(state["requests"][0]["deadline"]) == int(state["createdAt"]) + 3_600_000
    assert state == invoke(path, "status")
    invoke(path, "start", expect=-4)


def interrupted(path, phase, action):
    start = invoke(path, "start")
    key = start["requests"][0]["commandKey"]
    if action == "poll":
        poll(path, start, crash=phase)
        saved = invoke(path, "status")
        if committed(phase):
            work = saved["requests"][0]
            poll(path, saved, expect=-4)
        else:
            assert saved == start
            saved = poll(path, saved)
            work = saved["work"]
        assert key == work["commandKey"]
        complete(invoke(path, "success", saved, **receipt(work)))
    elif action == "cancel":
        invoke(path, "cancel", start, crash=phase)
        saved = invoke(path, "status")
        if not committed(phase):
            assert saved == start
            saved = invoke(path, "cancel", saved)
        assert saved["lifecycle"] == "CANCELED"
        invoke(path, "poll", saved, operationId=start["requests"][0]["operationId"], expect=-4)
    else:
        intent = poll(path, start)
        evidence = receipt(intent["work"])
        assert key == evidence["commandKey"]
        invoke(path, "success", intent, crash=phase, **evidence)
        saved = invoke(path, "status")
        if not committed(phase):
            assert identity(saved["requests"][0]) == identity(intent["work"])
            saved = (invoke(path, "success", saved, **evidence) if phase == "before-admit"
                     else invoke(path, "resume", saved))
        complete(saved)
        assert invoke(path, "success", saved, **evidence) == saved
        assert invoke(path, "status") == saved
        invoke(path, "success", saved, **dict(evidence, value=integer(9)), expect=-4)


def race_and_reconcile():
    path = OUT / "competing"
    start = invoke(path, "start")
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        results = list(pool.map(lambda _: poll(path, start, expect=None), range(2)))
    assert sorted(code for code, _ in results) == [-4, 0], results
    work = json.loads(next(body for code, body in results if not code))["work"]
    # A provider cannot be assumed to have run. Losing this process must never republish.
    saved = invoke(path, "status")
    assert identity(saved["requests"][0]) == identity(work)
    poll(path, saved, expect=-4)
    invoke(path, "success", saved, **dict(receipt(work), value="agQKAAoA"), expect=-2)
    invoke(path, "cancel", start, expect=-4)
    invoke(path, "status", bindings="other", expect=-3)
    invoke(path, "status", source="42;", expect=-3)
    assert invoke(path, "status") == saved
    retry = invoke(path, "reconcile", saved, **identity(work), evidence="fenced, no receipt",
                   noEffect=True, fenced=True)
    resent = poll(path, retry)
    later = resent["work"]
    assert later["commandKey"] == work["commandKey"] and later["attemptId"] != work["attemptId"]
    invoke(path, "success", resent, **receipt(work), expect=-4)
    complete(invoke(path, "success", resent, **receipt(later)))


def terminal_and_late_evidence():
    path = OUT / "failure"
    intent = poll(path, invoke(path, "start"))
    work = intent["work"]
    declined = invoke(path, "failure", intent, **identity(work), message="denied", evidence="refusal")
    assert declined["lifecycle"] == "FAILED", declined
    # Decode the native result with the matching JVM codec after this host exits.
    (OUT / "failure.pb").write_bytes(base64.b64decode(declined["result"], validate=True))
    (OUT / "origin.txt").write_text(declined["executionId"] + "\n" + work["operationId"])
    assert declined == invoke(path, "status")

    path = OUT / "late"
    intent = poll(path, invoke(path, "start"))
    evidence = receipt(intent["work"])
    closed = invoke(path, "cancel", intent)
    assert closed["lifecycle"] == "CANCELED"
    invoke(path, "success", closed, **evidence, crash="after-checkpoint")
    saved = invoke(path, "status")
    assert saved["lifecycle"] == "CANCELED" and not saved["requests"], saved
    assert invoke(path, "success", saved, **evidence) == saved


def expired_before_poll():
    for awaited in (True, False):
        path = OUT / f"expired-{awaited}"
        script = 'request("echo", 7, 1, 1ms);'
        source = "await " + script if awaited else script + " 42;"
        started = invoke(path, "start", source=source)
        deadline = int(started["requests"][0]["deadline"])
        time.sleep(max(0, deadline / 1000 - time.time()) + 0.01)
        poll(path, started, source=source, expect=-4)
        assert invoke(path, "status", source=source) == started
        done = invoke(path, "resume", started, source=source)
        assert not done["requests"] and "work" not in done
        assert done["lifecycle"] == ("FAILED" if awaited else "COMPLETED")
        if not awaited:
            assert done["result"] == integer(42)


def scheduling():
    path = OUT / "future"
    script = "await timer(1h); 1;"
    state = invoke(path, "start", source=script)
    assert int(state["nextWakeAt"]) == int(state["createdAt"]) + 3_600_000
    assert invoke(path, "resume", state, source=script) == state


def guest_failure():
    path = OUT / "bad-reply"
    script = ('let b = request("b", 2, 2, 1h); let x: Int = await request("a", 1, 2, 1h); '
              'x + (await b);')
    start = invoke(path, "start", source=script)
    first = next(r for r in start["requests"] if r["name"] == "a")
    intent = invoke(path, "poll", start, operationId=first["operationId"], source=script)
    value = base64.b64encode(b'\x22\x04oops').decode()
    invoke(path, "success", intent, source=script, expect=-6, **dict(receipt(intent["work"]), value=value))
    ready = invoke(path, "status", source=script)
    assert ready["recovery"] == "RESUME" and ready["revision"] != intent["revision"], ready
    poll(path, ready, source=script, expect=-4)
    invoke(path, "resume", ready, source=script, expect=-6)
    parked = invoke(path, "status", source=script)
    assert parked["recovery"] == "CANCEL" and "nextWakeAt" not in parked, parked
    poll(path, parked, source=script, expect=-4)
    closed = invoke(path, "cancel", parked, source=script)
    assert closed["lifecycle"] == "CANCELED" and "recovery" not in closed


def interrupted_panic(phase, code, source, operator):
    path = OUT / f"panic-{code}-{phase}"
    offset = source.rindex(operator)
    started = invoke(path, "start", source=source)
    intent = poll(path, started, source=source)
    evidence = receipt(intent["work"])
    invoke(path, "success", intent, source=source, crash=phase, **evidence)
    state = invoke(path, "status", source=source)
    if state["lifecycle"] != "PANICKED":
        assert state["recovery"] == "RESUME", state
        state = invoke(path, "resume", state, source=source)
    encoded = base64.urlsafe_b64encode(started["executionId"].encode()).rstrip(b"=").decode()
    assert state["lifecycle"] == "PANICKED" and state["panic"] == dict(
        panicId="p1." + encoded, code=code, module="module.re",
        startUtf16=offset, endUtf16=offset + 1), state
    assert not state["requests"] and not state["blockers"], state
    # A verified receipt clears the transient uncertainty before the owner closes.
    pending, = intent["blockers"]
    assert pending["reason"] == "OutcomeUnknown" and pending["operationId"] == intent["work"]["operationId"], intent
    assert not state["archived"], state
    assert {"work", "result", "nextWakeAt", "recovery"}.isdisjoint(state), state
    assert invoke(path, "success", state, source=source, **evidence) == state
    assert invoke(path, "status", source=source) == state


def interrupted_draw():
    path = OUT / "draws"
    script = 'random(); await timer(0ms); random();'
    start = invoke(path, "start", source=script)
    invoke(path, "resume", start, source=script, crash="before-checkpoint")
    saved = invoke(path, "status", source=script)
    assert saved["revision"] == start["revision"] and saved["recovery"] == "RESUME", saved
    state = invoke(path, "resume", saved, source=script)
    # RFC 027 position one, encoded as a LocalValue double (field 3).
    key = start["executionId"].encode() + (1).to_bytes(8, "big")
    bits = int.from_bytes(hashlib.sha256(key).digest()[:8], "big") >> 11
    assert base64.b64decode(state["result"]) == b"\x19" + struct.pack("<d", bits / 2**53), state
    assert invoke(path, "status", source=script) == state
    print("Random draw at position one survived interrupted checkpoint and restart.")


def interrupted_timer():
    path = OUT / "clock"
    script = 'await timer(0ms); await request("echo", now(), 1, 1h);'
    start = invoke(path, "start", source=script)
    invoke(path, "resume", start, source=script, crash="after-admit")
    restart_time = time.time_ns() // 1_000_000
    time.sleep(0.02)
    resumed = invoke(path, "resume", start, source=script)
    work, = resumed["requests"]
    timestamp = int(work["deadline"]) - 3_600_000
    assert int(start["createdAt"]) <= timestamp <= restart_time
    assert base64.b64decode(work["argument"]) == b"\x50" + base64.b64decode(integer(timestamp))[1:]
    assert invoke(path, "status", source=script) == resumed


def corrupt_pair():
    path = OUT / "pair"
    state = invoke(path, "start")
    other = OUT / "other"
    invoke(other, "start")
    journal = path.with_name(path.name + ".inbox")
    original = journal.read_bytes()
    checkpoint = path.read_bytes()
    for data in (b"corrupt", other.with_name(other.name + ".inbox").read_bytes()):
        journal.write_bytes(data)
        code, _ = invoke(path, "status", expect=None)
        assert code < 0 and path.read_bytes() == checkpoint and journal.read_bytes() == data
    journal.write_bytes(original)
    assert invoke(path, "status") == state


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Managed checks require Python assertions")
    unsupported = 'signal Go { n: Int } await request("echo", 7, 1, 1h); await receive<Go>();'
    invoke(OUT / "unsupported", "start", source=unsupported, expect=-3)
    assert not (OUT / "unsupported").exists()
    replay_orders(QUEUED.with_name("immediate-map"), 4, 20)
    replay_orders(QUEUED.with_name("nested-predicates"), 5, 5)
    replay_orders(QUEUED.with_name("fold-sort"), 6, 46)
    replay_orders(QUEUED.with_name("dispatch-limit"), 4, 1934)
    replay_orders(QUEUED, 3, 705)
    replay_orders(QUEUED.with_name("handle-identity"), 2, 42)
    replay_orders(QUEUED.with_name("wait-await"), 2, 42)
    replay_orders(QUEUED.with_name("direct-join"), 2, 42)
    replay_orders(QUEUED.with_name("positional-await"), 2, 42)
    replay_orders(QUEUED.with_name("direct-race"), 2, 42)
    replay_orders(QUEUED.with_name("transitive-calls"), 2, 42)
    withdraw_unsent()
    withdraw_before_collection()
    lazy_backup()
    race_and_reconcile()
    corrupt_pair()
    scheduling()
    guest_failure()
    expired_before_poll()
    interrupted_timer()
    interrupted_draw()
    for phase in ("before-checkpoint", "after-checkpoint", "before-finalize", "after-finalize"):
        speculative = SCRIPT + ' request("discard", 3, 1, 1h); '
        interrupted_panic(phase, "INTEGER_ZERO_DIVISOR", speculative + "let n = 0; 1 / n;", "/")
        interrupted_panic(phase, "ABSENT_OPTIONAL", "let saved: !(Int?) = none; " + speculative + "saved! catch 0;", "!")
    terminal_and_late_evidence()
    for action, writes in (("start", EVENT), ("poll", WRITES), ("cancel", WRITES),
                           ("success", (*EVENT, "acknowledge"))):
        for write in writes:
            for side in ("before", "after"):
                at = f"{side}-{write}"
                file = OUT / f"{action}-{at}"
                if action == "start":
                    restart(file, at)
                else:
                    interrupted(file, at, action)
        print(f"{action} recovered on both sides of {', '.join(writes)}.")
