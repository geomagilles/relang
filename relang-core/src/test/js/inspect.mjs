// Optional end-to-end check of the Chrome DevTools protocol with the installed launchers.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

async function inspect(target, backend, source) {
    const native = target === "native";
    const option = "-Dpolyglot.relang.Backend=" + backend;
    const launcher = native ? "relang-native/build/native/nativeCompile/relang"
        : "relang-core/build/install/relang-core/bin/relang-core";
    const args = ["--inspect", "--inspect.port", "0", source];
    if (native) args.unshift(option);
    const child = spawn(launcher, args, { env: { ...process.env, JAVA_OPTS: option }, timeout: 15000 });
    let log = "", socket, id = 0, properties, locals;
    const stops = [];
    const send = (method, params = {}) => {
        socket.send(JSON.stringify({ id: ++id, method, params }));
        return id;
    };
    function read(chunk) {
        log += chunk;
        const url = log.match(/ws:\/\/127\.0\.0\.1:\d+\/\S+(?=\s)/);
        if (!url || socket) return;
        socket = new WebSocket(url[0]);
        socket.onopen = () => {
            send("Runtime.enable");
            send("Debugger.enable");
            send("Runtime.runIfWaitingForDebugger");
        };
        socket.onmessage = event => {
            const message = JSON.parse(event.data);
            if (message.error) {
                log += JSON.stringify(message.error);
                child.kill();
            } else if (message.method === "Debugger.paused") {
                const frame = message.params.callFrames[0];
                stops.push([frame.functionName, frame.location.lineNumber + 1]);
                if (stops.length === 1) send("Debugger.stepOver");
                else properties = send("Runtime.getProperties", {
                    objectId: frame.scopeChain[0].object.objectId, ownProperties: true
                });
            } else if (properties && message.id === properties) {
                locals = message.result.result.map(p => [p.name, p.value.value]);
                send("Debugger.resume");
                socket.close();
            }
        };
    }
    child.stdout.on("data", read);
    child.stderr.on("data", read);
    try {
        const [status] = await once(child, "close");
        assert.equal(status, 0, log);
        assert.deepEqual(stops, [["<entry>", 9], ["<entry>", 10]]);
        assert.deepEqual(locals, [["answer", 42]]);
        assert.match(log, /Result: 42/);
        console.log(target, backend, "passed");
    } finally {
        socket?.close();
    }
}

const directory = mkdtempSync(join(tmpdir(), "relang-inspect-"));
try {
    const file = join(directory, "debug.re");
    writeFileSync(file, `fn twice(n: Int): Int {
    return n * 2;
}
fn work(x: Int): Int {
    if (x < 0) { checkpoint; }
    let result = twice(x);
    return result + 2;
}
let answer = work(20);
answer;
`);
    for (const target of ["jvm", "native"]) {
        for (const backend of ["ast", "bytecode"]) await inspect(target, backend, file);
    }
} finally {
    rmSync(directory, { recursive: true });
}
