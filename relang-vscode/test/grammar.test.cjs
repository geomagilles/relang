const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { execFileSync } = require('node:child_process');
const onig = require('vscode-oniguruma');
const { Registry, INITIAL } = require('vscode-textmate');
const manifest = require('../package.json');
const shared = path.resolve(__dirname, '../../relang-textmate');
const grammar = manifest.contributes.grammars[0];

test('TextMate assigns scopes for ReLang tokens in context', async () => {
    await onig.loadWASM(fs.readFileSync(require.resolve('vscode-oniguruma/release/onig.wasm')));
    const registry = new Registry({
        onigLib: Promise.resolve(onig),
        loadGrammar: async scope => scope === grammar.scopeName ? require(path.join(shared, grammar.path)) : null,
    });
    const tokenizer = await registry.loadGrammar(grammar.scopeName);
    function expect(source, token, scope) {
        const { tokens } = tokenizer.tokenizeLine(source, INITIAL);
        assert.ok(tokens.some(t => source.slice(t.startIndex, t.endIndex) === token &&
            t.scopes.includes(scope + '.relang')), token + ' in ' + source + ': ' + JSON.stringify(tokens));
    }
    expect('signal Approval { ok: Bool }', 'signal', 'keyword.declaration.type');
    expect('type Record {}', 'Record', 'entity.name.type');
    expect('fn add(a: Int)', 'add', 'entity.name.function');
    expect('let result = add(1)', 'add', 'entity.name.function.call');
    expect('let name: String?', '?', 'keyword.operator.optional');
    expect('await receive<Approval>()!', 'receive', 'keyword.control');
    expect('await receive<Approval>()!', '!', 'keyword.operator.propagate');
    expect('if (x!=1e-2)', '!=', 'keyword.operator.comparison');
    expect('if (x!=1e-2)', '1e-2', 'constant.numeric.float');
    expect('1..=4', '..=', 'keyword.operator.range');
    expect('timer(1min)', '1min', 'constant.numeric.duration');
    expect('let awaitable = 5', 'awaitable', 'variable.other');
    expect('let s = "await"', 'await', 'string.quoted.double');
    expect('let n = 1 // await', '// await', 'comment.line.double-slash');
    registry.dispose();
});

test('copy-grammar refreshes the manifest paths after a second copy', t => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'relang-copy-'));
    t.after(() => fs.rmSync(dir, {recursive: true, force: true}));
    const target = path.join(dir, 'relang-vscode');
    const source = path.join(dir, 'relang-textmate');
    fs.mkdirSync(target);
    fs.copyFileSync(path.resolve(__dirname, '../package.json'), path.join(target, 'package.json'));
    for (const file of [grammar.path, manifest.contributes.languages[0].configuration]) {
        fs.cpSync(path.join(shared, file), path.join(source, file));
    }
    for (const iteration of [1, 2]) {
        fs.appendFileSync(path.join(source, grammar.path), '\n'.repeat(iteration));
        execFileSync('npm', ['run', 'copy-grammar'], {cwd: target});
        for (const file of [grammar.path, manifest.contributes.languages[0].configuration]) {
            assert.deepEqual(fs.readFileSync(path.join(target, file)), fs.readFileSync(path.join(source, file)));
        }
        assert.equal(fs.existsSync(path.join(target, 'syntaxes/syntaxes')), false);
    }
});
