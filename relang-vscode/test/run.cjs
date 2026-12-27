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
    async function expectDiagnostics(pattern) {
        const deadline = Date.now() + 20000;
        while (Date.now() < deadline) {
            const diagnostics = vscode.languages.getDiagnostics(doc.uri);
            if (pattern ? diagnostics.some(d => pattern.test(d.code?.value ?? d.code)) : !diagnostics.length) return;
            await delay(100);
        }
        assert.fail('Expected ' + pattern + ', got ' + JSON.stringify(vscode.languages.getDiagnostics(doc.uri)));
    }
    async function replace(text) {
        const range = new vscode.Range(doc.positionAt(0), doc.positionAt(doc.getText().length));
        assert.ok(await editor.edit(edit => edit.replace(range, text)));
    }
    const extension = vscode.extensions.getExtension('relang.relang-vscode');
    await extension.activate();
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
