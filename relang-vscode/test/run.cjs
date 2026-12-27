const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vscode = require('vscode');
const { setTimeout: delay } = require('node:timers/promises');

exports.run = async () => {
    const root = vscode.workspace.workspaceFolders[0].uri;
    const doc = await vscode.workspace.openTextDocument(vscode.Uri.joinPath(root, 'program.re'));
    const editor = await vscode.window.showTextDocument(doc);
    assert.equal(doc.languageId, 'relang');
    async function expectDiagnostics(pattern, range) {
        const deadline = Date.now() + 20000;
        while (Date.now() < deadline) {
            const diagnostics = vscode.languages.getDiagnostics(doc.uri);
            if (pattern ? diagnostics.some(d => pattern.test(d.code?.value ?? d.code) &&
                (!range || range.isEqual(d.range))) : !diagnostics.length) return;
            await delay(100);
        }
        assert.fail('Expected ' + pattern + ', got ' + JSON.stringify(vscode.languages.getDiagnostics(doc.uri)));
    }
    async function replace(text) {
        const range = new vscode.Range(doc.positionAt(0), doc.positionAt(doc.getText().length));
        assert.ok(await editor.edit(edit => edit.replace(range, text)));
    }
    const extension = vscode.extensions.getExtension('relang.relang-vscode');
    if (process.env.RELANG_TEST_INSTALL) {
        assert.equal(fs.realpathSync(path.dirname(extension.extensionPath)), fs.realpathSync(process.env.RELANG_TEST_INSTALL));
        const deadline = Date.now() + 20000;
        while (!extension.isActive && Date.now() < deadline) await delay(100);
    } else {
        await extension.activate();
    }
    assert.ok(extension.isActive);
    await vscode.commands.executeCommand('relang.restartLsp');
    await vscode.workspace.getConfiguration('relang').update(
        'lsp.port', Number(process.env.RELANG_TEST_PORT), vscode.ConfigurationTarget.Workspace);
    await expectDiagnostics(/^RL2001$/);
    await replace('let n = ');
    await expectDiagnostics(/^RL1/);
    await replace('let n: Int = 42;');
    await expectDiagnostics(null);
    const fixture = name => fs.readFileSync(path.join(__dirname, '../../conformance', name, 'program.re'), 'utf8');
    await replace(fixture('diagnostics/overflow'));
    await expectDiagnostics(/^RL2021$/);
    await replace(fixture('primitives/minimum'));
    await expectDiagnostics(null);
    await replace(fixture('diagnostics/minute-overflow'));
    await expectDiagnostics(/^RL2021$/, new vscode.Range(0, 0, 0, 16));
    async function checkScopes(name, expected) {
        const source = fs.readFileSync(path.join(__dirname, '../../relang-textmate/test', name), 'utf8').trim();
        await replace(source);
        await expectDiagnostics(null);
        assert.ok(await doc.save());
        // The workbench captures TextMate tokens from disk as {c: text, t: scope stack}.
        const tokens = await vscode.commands.executeCommand('_workbench.captureSyntaxTokens', doc.uri);
        assert.equal(tokens.map(token => token.c).join(''), source);
        for (const [scope, values] of Object.entries(expected)) {
            const matches = tokens.filter(token => token.t === 'source.relang ' + scope + '.relang');
            assert.deepEqual(matches.map(token => token.c), values, scope);
        }
    }
    await checkScopes('durations.re', {
        'constant.numeric.duration': ['1m', '1_0m', '1ms', '1min', '1_0s', '1_0h', '1_0min'],
    });
    await replace('42 as');
    await expectDiagnostics(/^RL1/);
    await replace(fixture('diagnostics/required-int'));
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, 13, 0, 17));
    await replace(fixture('diagnostics/byte-escape'));
    await expectDiagnostics(/^RL1001$/, new vscode.Range(0, 0, 0, 7));
    await replace(fixture('diagnostics/cast-target'));
    await expectDiagnostics(/^RL2022$/, new vscode.Range(0, 6, 0, 9));
    await checkScopes('scalars.re', {
        'constant.numeric.float': ['1_2.5e+0_1', '42e0'],
        'string.quoted.other.bytes.relang constant.character.escape': ['\\x41'],
        'constant.numeric.integer': ['9_007_199_254_740_993'],
        'keyword.operator.cast': ['as'],
        'support.type': ['Float'],
    });
    await replace(fixture('diagnostics/interpolation-expression'));
    await expectDiagnostics(/^RL2014$/, new vscode.Range(0, 5, 0, 6));
    await replace(fixture('diagnostics/interpolation-lexer'));
    await expectDiagnostics(/^RL2014$/, new vscode.Range(0, 6, 0, 7));
    const embedded = 'string.quoted.double.relang meta.interpolation.relang ';
    await checkScopes('interpolation.re', {
        [embedded + 'punctuation.section.interpolation.begin']: ['$', '${'],
        [embedded + 'variable.other']: ['n', 'n'],
        [embedded + 'punctuation.section.block.end']: ['}', '}'],
        [embedded + 'punctuation.section.interpolation.end']: ['}'],
        'string.quoted.double.relang constant.character.escape': ['\\$'],
    });
    await vscode.commands.executeCommand('relang.restartLsp');
    await replace('missing');
    await expectDiagnostics(/^RL2002$/);
    const actions = await vscode.commands.executeCommand('vscode.executeCodeActionProvider',
        doc.uri, new vscode.Range(0, 0, 0, 7), 'quickfix');
    const fix = actions.find(action => action.edit && action.title.includes('missing'));
    assert.ok(fix, 'Expected a quick fix for the undefined variable');
    assert.ok(await vscode.workspace.applyEdit(fix.edit));
    await expectDiagnostics(null);
    assert.ok(await doc.save());
    fs.writeFileSync(vscode.Uri.joinPath(root, 'passed').fsPath, 'ok');
};
