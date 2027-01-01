const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const net = require('node:net');
const { once } = require('node:events');
const { execFileSync, spawn } = require('node:child_process');
const { createInterface } = require('node:readline');
const { runTests, downloadAndUnzipVSCode, resolveCliPathFromVSCodeExecutablePath } = require('@vscode/test-electron');

function startPort(server) {
    return new Promise((resolve, reject) => {
        const timeout = setTimeout(() => reject(new Error('LSP startup timed out')), 20000);
        const lines = createInterface({input: server.stdout});
        server.once('error', reject);
        server.once('exit', code => reject(new Error('LSP exited with ' + code)));
        lines.on('line', line => {
            const match = line.match(/ReLang LSP listening on 127\.0\.0\.1:(\d+)/);
            if (match) {
                clearTimeout(timeout);
                resolve(Number(match[1]));
            }
        });
        lines.once('close', () => clearTimeout(timeout));
    });
}

async function main() {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'relang-host-'));
    const vsix = path.join(dir, 'relang.vsix');
    const extension = path.join(dir, 'extension');
    const launcher = '../relang-lsp/build/install/relang-lsp/bin/relang-lsp';
    const mac = '/Applications/Visual Studio Code.app/Contents/MacOS/Code';
    let server;
    try {
        execFileSync('npm', ['run', 'package', '--', '--out', vsix], {stdio: 'inherit'});
        execFileSync('unzip', ['-q', vsix, '-d', dir]);
        const {contributes} = require(path.join(extension, 'package.json'));
        for (const file of [contributes.grammars[0].path, contributes.languages[0].configuration]) {
            assert.deepEqual(fs.readFileSync(path.join(extension, file)), fs.readFileSync(path.join('../relang-textmate', file)));
        }
        server = spawn(launcher, ['--port', '0'], {stdio: ['ignore', 'pipe', 'inherit']});
        const port = await startPort(server);
        // Activate against a closed port, then correct the setting in the extension host.
        const probe = net.createServer().listen(0, '127.0.0.1');
        await once(probe, 'listening');
        const closedPort = probe.address().port;
        await new Promise(resolve => probe.close(resolve));
        const vscodeExecutablePath = process.env.VSCODE_EXECUTABLE_PATH ||
            (fs.existsSync(mac) ? mac : await downloadAndUnzipVSCode());
        for (const mode of ['unpacked', 'installed']) {
            console.log(`Testing the ${mode} ReLang extension in VS Code`);
            const workspace = path.join(dir, mode);
            fs.mkdirSync(path.join(workspace, '.vscode'), {recursive: true});
            fs.writeFileSync(path.join(workspace, '.vscode/settings.json'), JSON.stringify({'relang.lsp.port': closedPort}));
            fs.copyFileSync('../conformance/diagnostics/type/program.re', path.join(workspace, 'program.re'));
            fs.copyFileSync('../conformance/modules/named/orders.relang', path.join(workspace, 'orders.relang'));
            fs.cpSync('../relang-textmate/test/modules', workspace, {recursive: true});
            for (const name of ['payments.relang', 'http.relang', 'fetch.relang']) {
                fs.copyFileSync('../examples/bindings/' + name, path.join(workspace, name));
            }
            fs.copyFileSync('../relang-lsp/src/test/resources/transfer.relang', path.join(workspace, 'transfer.relang'));
            const extensions = path.join(dir, mode + '-extensions');
            const args = ['--user-data-dir=' + path.join(dir, mode + '-profile'), '--extensions-dir=' + extensions];
            let extensionDevelopmentPath = extension;
            if (mode === 'installed') {
                const env = {...process.env};
                delete env.VSCODE_IPC_HOOK_CLI;
                execFileSync(resolveCliPathFromVSCodeExecutablePath(vscodeExecutablePath),
                    [...args, '--install-extension', vsix], {stdio: 'inherit', env});
                // Only the test harness runs in development mode. ReLang must load from the VSIX.
                extensionDevelopmentPath = path.join(dir, 'harness');
                fs.mkdirSync(extensionDevelopmentPath);
                fs.writeFileSync(path.join(extensionDevelopmentPath, 'package.json'), JSON.stringify({
                    name: 'host-test', publisher: 'relang', version: '0.0.1', engines: {vscode: '*'},
                }));
            } else {
                args.push('--disable-extensions');
            }
            await runTests({
                vscodeExecutablePath,
                extensionDevelopmentPath,
                extensionTestsPath: path.join(__dirname, 'run.cjs'),
                extensionTestsEnv: { RELANG_TEST_PORT: String(port), RELANG_TEST_INSTALL: mode === 'installed' ? extensions : '' },
                launchArgs: [workspace, '--disable-gpu', ...args],
            });
            assert.ok(fs.existsSync(path.join(workspace, 'passed')), mode + ' host exited without completing the test');
        }
    } finally {
        server?.kill();
        fs.rmSync(dir, {recursive: true, force: true, maxRetries: 3});
    }
}
main().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
