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
            if (!pattern && !diagnostics.length) return;
            const found = pattern && diagnostics.find(d => pattern.test(d.code?.value ?? d.code) &&
                (!range || range.isEqual(d.range)));
            if (found) return found;
            await delay(100);
        }
        assert.fail('Expected ' + pattern + ', got ' + JSON.stringify(vscode.languages.getDiagnostics(doc.uri)));
    }
    async function replace(text) {
        const range = new vscode.Range(doc.positionAt(0), doc.positionAt(doc.getText().length));
        assert.ok(await editor.edit(edit => edit.replace(range, text)));
    }
    async function actionsAt(diagnostic) {
        const version = doc.version;
        const deadline = Date.now() + 20000;
        while (true) {
            try {
                return await vscode.commands.executeCommand('vscode.executeCodeActionProvider',
                    doc.uri, diagnostic.range, 'quickfix');
            } catch (error) {
                // VS Code registers its own code action providers for a few seconds after startup and cancels
                // every request in flight when it does. Retry only that case, on an unchanged document.
                if (error?.name !== 'Canceled' || doc.version !== version || Date.now() >= deadline) throw error;
                console.log('VS Code canceled the quick-fix request, retrying');
                await delay(100);
            }
        }
    }
    async function checkMismatch(line, offset) {
        const error = await expectDiagnostics(/^RL2001$/, new vscode.Range(line, offset, line, offset + 6));
        assert.equal(error.severity, vscode.DiagnosticSeverity.Error);
        assert.equal(doc.getText(error.range), '"oops"');
        assert.match(error.message, /Cannot assign String to variable of declared type Int/);
        assert.match(error.message, /Use a value compatible with Int/);
        const [note] = error.relatedInformation;
        assert.equal(note.message, 'Declared type Int');
        assert.equal(note.location.uri.toString(), doc.uri.toString());
        assert.ok(note.location.range.isEqual(new vscode.Range(line, offset - 6, line, offset - 3)));
        assert.equal(doc.getText(note.location.range), 'Int');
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
    await checkMismatch(0, 13);
    await replace('let n = ');
    await expectDiagnostics(/^RL1/);
    await replace('let n: Int = 42;');
    await expectDiagnostics(null);
    const fixture = name => fs.readFileSync(path.join(__dirname, '../../conformance', name, 'program.re'), 'utf8');
    await replace(fixture('diagnostics/type-unicode'));
    assert.ok(await editor.edit(edit => edit.setEndOfLine(vscode.EndOfLine.CRLF)));
    assert.equal(doc.getText(), fixture('diagnostics/type-unicode'));
    await checkMismatch(1, 27);
    await replace(fixture('diagnostics/type-float'));
    const numeric = await expectDiagnostics(/^RL2001$/, new vscode.Range(0, 13, 0, 16));
    assert.match(numeric.message, /finite, integral value in the signed 64-bit range/);
    assert.ok(!(await actionsAt(numeric)).some(action => action.edit || action.isPreferred));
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
    await replace(fixture('diagnostics/interpolation-effect'));
    const nested = await expectDiagnostics(/^RL2014$/, new vscode.Range(1, 12, 1, 13));
    assert.equal(doc.getText(nested.range), '@');
    assert.ok(!(await actionsAt(nested)).some(action => action.edit || action.isPreferred));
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
    const missing = await expectDiagnostics(/^RL2002$/);
    assert.ok(missing.message.includes('Declare it first with `let missing = ...`'));
    assert.ok(!(await actionsAt(missing)).some(action => action.edit || action.isPreferred));
    await replace('let missing = 42; missing;;');
    const extra = await expectDiagnostics(/^RL1001$/, new vscode.Range(0, 26, 0, 27));
    const fix = (await actionsAt(extra)).find(action => action.title === 'Remove duplicate final semicolon');
    assert.ok(fix?.edit, 'Expected a checked duplicate semicolon removal');
    assert.ok(await vscode.workspace.applyEdit(fix.edit));
    assert.equal(doc.getText(), 'let missing = 42; missing;');
    await expectDiagnostics(null);
    assert.ok(await doc.save());
    fs.writeFileSync(vscode.Uri.joinPath(root, 'passed').fsPath, 'ok');
};
