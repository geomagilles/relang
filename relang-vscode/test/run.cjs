const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vscode = require('vscode');
const { setTimeout: delay } = require('node:timers/promises');

async function inHostStep(description, run) {
    try {
        return await run();
    } catch (error) {
        console.error(`ReLang VS Code test failed while ${description}`);
        throw error;
    }
}

exports.run = async () => {
    const root = vscode.workspace.workspaceFolders[0].uri;
    let doc = await inHostStep('opening the test document', () =>
        vscode.workspace.openTextDocument(vscode.Uri.joinPath(root, 'program.re')));
    let editor = await inHostStep('showing the test document', () => vscode.window.showTextDocument(doc));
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
        assert.ok(await inHostStep('replacing the test document', () => editor.edit(edit => edit.replace(range, text))));
    }
    async function actionsAt(diagnostic) {
        const code = diagnostic.code?.value ?? diagnostic.code;
        return inHostStep(`requesting a quick fix for ${code}`, async () => {
            const version = doc.version;
            const deadline = Date.now() + 20000;
            while (true) {
                try {
                    const actions = await vscode.commands.executeCommand(
                        'vscode.executeCodeActionProvider', doc.uri, diagnostic.range, 'quickfix');
                    assert.equal(doc.version, version, 'Test document changed during the quick-fix request');
                    return actions;
                } catch (error) {
                    // VS Code can cancel several requests as providers register during startup.
                    if (error?.name !== 'Canceled' || doc.version !== version || Date.now() >= deadline) {
                        throw error;
                    }
                    await delay(100);
                    if (doc.version !== version || Date.now() >= deadline) throw error;
                    console.log(`Retrying quick fixes for ${code} after VS Code canceled the request`);
                }
            }
        });
    }
    async function restartClient() {
        await inHostStep('restarting the language client', () => vscode.commands.executeCommand('relang.restartLsp'));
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
        await inHostStep('activating the extension', () => extension.activate());
    }
    assert.ok(extension.isActive);
    await restartClient();
    await inHostStep('updating the language server port', () => vscode.workspace.getConfiguration('relang').update(
        'lsp.port', Number(process.env.RELANG_TEST_PORT), vscode.ConfigurationTarget.Workspace));
    await checkMismatch(0, 13);
    await replace('checkpoint;');
    await expectDiagnostics(/^RL2002$/, new vscode.Range(0, 0, 0, 'checkpoint'.length));
    for (const call of ['pending()', 'resolved(1)']) {
        await replace(call);
        await expectDiagnostics(/^RL2004$/, new vscode.Range(0, 0, 0, call.length));
    }
    await replace(fs.readFileSync(path.join(__dirname, '../../relang-textmate/test/identifiers.re'), 'utf8'));
    await expectDiagnostics(null);
    await replace('let n = ');
    await expectDiagnostics(/^RL1/);
    await replace('let n: Int = 42;');
    await expectDiagnostics(null);
    const fixture = name => fs.readFileSync(path.join(__dirname, '../../conformance', name, 'program.re'), 'utf8');
    await replace(fixture('diagnostics/type-unicode'));
    assert.ok(await inHostStep('setting CRLF line endings', () =>
        editor.edit(edit => edit.setEndOfLine(vscode.EndOfLine.CRLF))));
    assert.equal(doc.getText(), fixture('diagnostics/type-unicode'));
    await checkMismatch(1, 27);
    await replace(fixture('diagnostics/type-float'));
    const numeric = await expectDiagnostics(/^RL2001$/, new vscode.Range(0, 13, 0, 16));
    assert.match(numeric.message, /finite, integral value/);
    assert.ok(!(await actionsAt(numeric)).some(action => action.edit || action.isPreferred));
    const positional = fixture('diagnostics/positional-types');
    await replace(positional);
    const warning = await expectDiagnostics(/^RL2023$/, new vscode.Range(1, 0, 1, 21));
    assert.equal(warning.severity, vscode.DiagnosticSeverity.Warning);
    assert.deepEqual(warning.relatedInformation.map(note => doc.getText(note.location.range)), ['1', '2']);
    assert.match(warning.message, /b: 2, more: true/);
    assert.ok(!(await actionsAt(warning)).some(action => action.edit || action.isPreferred));
    await replace(positional.replace('2, true', 'b: 2, more: true'));
    await expectDiagnostics(null);
    const groups = fs.readFileSync(path.join(__dirname, '../../relang-lsp/src/test/resources/positional-names.re'), 'utf8');
    await replace(groups);
    const grouped = await expectDiagnostics(/^RL2023$/, new vscode.Range(2, 0, 2, 'f(x, a, y, other)'.length));
    assert.deepEqual(grouped.relatedInformation.map(note => [note.location.range.start.character,
        doc.getText(note.location.range), note.message]), [
        [5, 'a', "Argument 2 binds to 'a' (String)"],
        [11, 'other', "Argument 4 binds to 'b' (String)"]
    ]);
    assert.ok(grouped.message.includes('Use labels in source order: a: a, y: y, b: other.'));
    assert.ok(!(await actionsAt(grouped)).some(action => action.edit || action.isPreferred));
    await replace(groups.replaceAll('other', 'b'));
    await expectDiagnostics(null);
    await replace('7 / 2.0');
    await expectDiagnostics(/^RL2006$/);
    await replace('(7 as Float) / 2.0');
    await expectDiagnostics(null);
    await replace('-9223372036854775809ms');
    await expectDiagnostics(/^RL2021$/);
    await replace('let d = -9223372036854775808ms; 18446744073709551616');
    await expectDiagnostics(null);
    await replace(fixture('diagnostics/overflow'));
    await expectDiagnostics(/^RL2021$/);
    await replace(fixture('primitives/minimum'));
    await expectDiagnostics(null);
    await replace(fixture('diagnostics/minute-overflow'));
    await expectDiagnostics(/^RL2021$/, new vscode.Range(0, 0, 0, 16));
    function syntaxFixture(name) {
        return fs.readFileSync(path.join(__dirname, '../../relang-textmate/test', name), 'utf8').trim();
    }
    async function checkScopes(name, expected, source = syntaxFixture(name)) {
        await replace(source);
        await expectDiagnostics(null);
        assert.ok(await inHostStep(`saving ${name}`, () => doc.save()));
        // The workbench captures TextMate tokens from disk as {c: text, t: scope stack}.
        const tokens = await inHostStep(`capturing syntax tokens for ${name}`, () =>
            vscode.commands.executeCommand('_workbench.captureSyntaxTokens', doc.uri));
        assert.equal(tokens.map(token => token.c).join(''), source);
        for (const [scope, values] of Object.entries(expected)) {
            const matches = tokens.filter(token => token.t === 'source.relang ' + scope + '.relang');
            assert.deepEqual(matches.map(token => token.c), values, scope);
        }
    }
    await replace('for item in [1, 2] {');
    await expectDiagnostics(/^RL1/);
    const prefix = 'let smile = "😀"; ';
    await replace(prefix + 'break');
    await expectDiagnostics(/^RL2017$/, new vscode.Range(0, prefix.length, 0, prefix.length + 5));
    await replace(fixture('diagnostics/statement-separator'));
    await expectDiagnostics(/^RL1002$/, new vscode.Range(0, 10, 0, 13));
    await replace('let x = 1; let y = 2');
    await expectDiagnostics(null);
    await checkScopes('statements.re', {
        'keyword.control': ['for', 'in', 'if', 'continue', 'return', 'return'],
    });
    await replace('fn stop(): Int { return\n7 } stop()');
    await expectDiagnostics(/^RL2001$/);
    await replace('fn stop(): Int { return 7 } stop()');
    await expectDiagnostics(null);
    await replace(fixture('diagnostics/self-field'));
    const unknownField = await expectDiagnostics(/^RL2010$/, new vscode.Range(0, 12, 0, 26));
    assert.equal(doc.getText(unknownField.range), 'self.startedAt');
    await checkScopes('self.re', {'punctuation.accessor': ['.', '.', '.', '.']});
    async function executionHover(offset) {
        const results = await vscode.commands.executeCommand('vscode.executeHoverProvider', doc.uri, doc.positionAt(offset));
        return results.flatMap(hover => hover.contents.map(item =>
            (typeof item === 'string' ? item : item.value).replaceAll('&nbsp;', ' ').replace(/\\([().*?:<>\[\]])/g, '$1')));
    }
    const self = doc.getText();
    for (const [field, type] of Object.entries({id: 'String', parentId: 'String?', createdAt: 'Timestamp'})) {
        const text = await executionHover(self.lastIndexOf('self.' + field) + 5);
        assert.ok(text.some(value => value.includes('self.' + field + ': ' + type)), JSON.stringify(text));
    }
    const shadowed = await executionHover(self.indexOf('self.id') + 5);
    assert.ok(!shadowed.some(value => value.includes('self.id: String')), JSON.stringify(shadowed));
    await replace(prefix + '1 catch');
    await expectDiagnostics(/^RL1/);
    await replace(prefix + '1 catch 0');
    await expectDiagnostics(/^RL2006$/, new vscode.Range(0, prefix.length + 2, 0, prefix.length + 7));
    await checkScopes('fallible.re', {
        'keyword.control': ['catch', 'await', 'catch', 'catch', 'return', 'catch'],
        'keyword.operator.bang': ['!', '!', '!', '!'],
    });
    for (const [name, type] of Object.entries({total: 'Int', first: 'Timestamp'})) {
        const text = await executionHover(doc.getText().indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const handler = await executionHover(doc.getText().indexOf('problem'));
    assert.ok(handler.some(value => value.includes('catch problem: Failure')), JSON.stringify(handler));
    await replace(prefix + 'Failure(');
    await expectDiagnostics(/^RL1/);
    await replace(prefix + 'Failure("forged")');
    await expectDiagnostics(/^RL2004$/, new vscode.Range(0, prefix.length, 0, prefix.length + 'Failure'.length));
    await checkScopes('failures.re', {
        'support.type': ['Failure', 'String', 'AndFailed', 'FailureMeta'],
    });
    const origin = await executionHover(doc.getText().indexOf('sourceId'));
    assert.ok(origin.some(value => value.includes('let sourceId: String')), JSON.stringify(origin));
    await checkScopes('http-errors.re', {
        'support.type': ['HttpStatus', 'Int', 'InvalidResponse', 'String'],
    });
    await checkScopes('payment-errors.re', {
        'support.type': ['ProviderUnavailable', 'InvalidRequest', 'String'],
    });
    await replace(prefix + 'Int.parse(');
    await expectDiagnostics(/^RL1/);
    const mixed = 'Int.parse("4") +? 2.0';
    await replace(prefix + mixed);
    await expectDiagnostics(/^RL2006$/, new vscode.Range(0, prefix.length, 0, prefix.length + mixed.length));
    await replace(prefix + 'Int.parse(42)');
    const argument = prefix.length + 'Int.parse('.length;
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, argument, 0, argument + 2));
    await checkScopes('arithmetic.re', {
        'keyword.operator.arithmetic': ['-?', '+?', '-?', '*?', '/?', '%?', '*?'],
        'keyword.operator.optional': ['?'],
        'support.type': ['Int', 'Duration'],
    });
    for (const binding of ['parsed', 'total']) {
        const text = await executionHover(doc.getText().indexOf(binding));
        assert.ok(text.some(value => value.includes('let ' + binding + ': Int?')), JSON.stringify(text));
    }
    await replace('type Pair = Int &');
    await expectDiagnostics(/^RL1/);
    const absent = 'type Count = Int; ' + prefix + 'let n: Count = none;';
    await replace(absent);
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, absent.indexOf('none'), 0, absent.indexOf('none') + 4));
    await replace('type None = Int');
    await expectDiagnostics(/^RL2020$/, new vscode.Range(0, 5, 0, 9));
    await replace('let ((x & y) & z) = (1 & (2 & 3)); x');
    await expectDiagnostics(/^RL2001$/);
    await replace(prefix + '1 & 2');
    await expectDiagnostics(/^RL1002$/, new vscode.Range(0, prefix.length + 2, 0, prefix.length + 3));
    await checkScopes('products.re', {
        'entity.name.type': ['Pair'],
        'keyword.operator.product': Array(7).fill('&'),
        'keyword.operator.union': ['|'],
        'support.type': ['Int', 'Int', 'String', 'None'],
        'constant.language': ['none'],
    });
    for (const [name, expected] of [['left', 'let left: Int'], ['label', 'let label: String?'], ['price', 'for price: Int']]) {
        const text = await executionHover(doc.getText().indexOf(name));
        assert.ok(text.some(value => value.includes(expected)), JSON.stringify(text));
    }
    await replace('type User { name: String } User(name:');
    await expectDiagnostics(/^RL1/);
    const incomplete = syntaxFixture('record-fields.re').replace(', age: 42', '');
    await replace(incomplete);
    const user = incomplete.indexOf('User(');
    const required = await expectDiagnostics(/^RL2011$/, new vscode.Range(0, user, 0, user + 4));
    assert.match(required.message, /age/);
    assert.ok(!(await actionsAt(required)).some(action => action.edit || action.isPreferred));
    assert.equal(doc.getText(), incomplete);
    await checkScopes('record-fields.re', {
        'meta.function.call.relang entity.name.function.call': ['User', 'work', 'any', 'User'],
        'keyword.operator.arrow': ['->', '->', '->'],
    });
    const points = syntaxFixture('records.re').replace('1, y: 3', '1, 3');
    await replace(points);
    const call = points.indexOf('Point(');
    const fields = await expectDiagnostics(/^RL2023$/, new vscode.Range(0, call, 0, call + 'Point(1, 3)'.length));
    assert.deepEqual(fields.relatedInformation.map(note => doc.getText(note.location.range)), ['1', '3']);
    assert.match(fields.message, /x: 1, y: 3/);
    assert.ok(!(await actionsAt(fields)).some(action => action.edit || action.isPreferred));
    await checkScopes('records.re', {
        'entity.name.type': ['Point'],
        'meta.function.call.relang entity.name.function.call': ['Point', 'Point'],
        'keyword.control': ['for', 'in'],
    });
    for (const [name, expected] of [['x', 'let x: Int'], ['y', 'for y: Int']]) {
        const text = await executionHover(doc.getText().indexOf('{ ' + name + ' }') + 2);
        assert.ok(text.some(value => value.includes(expected)), JSON.stringify(text));
    }
    await replace('type Decision = Approved |');
    await expectDiagnostics(/^RL1/);
    const variants = syntaxFixture('variants.re');
    const repeatedMember = 'type Icon { value: String = "😀" } ' + 'type Approved {} ' + variants;
    await replace(repeatedMember);
    const repeatedAt = repeatedMember.indexOf('type Approved', repeatedMember.indexOf('type Decision')) + 5;
    const duplicateMember = await expectDiagnostics(/^RL2020$/, new vscode.Range(0, repeatedAt, 0, repeatedAt + 8));
    assert.ok(!(await actionsAt(duplicateMember)).some(action => action.edit || action.isPreferred));
    await checkScopes('variants.re', {
        'keyword.declaration.type': ['type', 'type', 'type'],
        'entity.name.type': ['Decision', 'Approved', 'Declined'],
        'keyword.operator.union': ['|'],
        'meta.function.call.relang entity.name.function.call': ['Approved'],
    });
    const choice = await executionHover(variants.indexOf('choice'));
    assert.ok(choice.some(value => value.includes('let choice: Approved | Declined')), JSON.stringify(choice));
    const matchSource = syntaxFixture('match.re');
    await replace(matchSource.slice(0, matchSource.indexOf(', rejection:')) + ' }');
    const matchAt = matchSource.indexOf('match');
    const uncovered = await expectDiagnostics(/^RL2028$/, new vscode.Range(0, matchAt, 0, matchAt + 5));
    assert.match(uncovered.message, /Declined/);
    assert.ok(!(await actionsAt(uncovered)).some(action => action.edit || action.isPreferred));
    await checkScopes('match.re', {
        'keyword.control': ['match'],
        'keyword.operator.type-test': ['is', 'is'],
        'keyword.operator.logical': ['not'],
        'keyword.operator.arrow': ['->', '->'],
    });
    for (const [declaration, expected] of [['rejection:', 'match rejection: Declined'], ['reason }', 'let reason: String']]) {
        const text = await executionHover(matchSource.indexOf(declaration));
        assert.ok(text.some(value => value.includes(expected)), JSON.stringify(text));
    }
    const optionalSource = syntaxFixture('optionals.re');
    const memberAt = optionalSource.indexOf('?.') + 2;
    await replace(optionalSource.slice(0, memberAt));
    await expectDiagnostics(/^RL1/);
    await replace(optionalSource.slice(0, memberAt) + 'missing');
    const missingMember = await expectDiagnostics(/^RL2010$/, new vscode.Range(0, memberAt, 0, memberAt + 7));
    assert.equal(doc.getText(missingMember.range), 'missing');
    assert.ok(!(await actionsAt(missingMember)).some(action => action.edit || action.isPreferred));
    await checkScopes('optionals.re', {
        'keyword.operator.optional': ['?', '?', '?'],
        'keyword.operator.optional-access': ['?.'],
        'keyword.operator.cast': ['as?'],
        'keyword.operator.coalesce': ['??'],
    });
    for (const [name, expected] of [['score', 'let score: Float?'], ['total', 'let total: Int']]) {
        const text = await executionHover(optionalSource.indexOf(name));
        assert.ok(text.some(value => value.includes(expected)), JSON.stringify(text));
    }
    const effects = syntaxFixture('effects.re');
    const rows = effects.lastIndexOf('rows');
    await replace(effects.slice(0, rows + 5));
    await expectDiagnostics(/^RL1/);
    await replace(effects.replace('rows()', 'rows(false)'));
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, rows + 5, 0, rows + 10));
    await checkScopes('effects.re', {'keyword.control': ['await']});
    const rowsHover = await executionHover(rows);
    assert.ok(rowsHover.some(text => text.includes('[Int]') && text.includes('may suspend, impure')),
        JSON.stringify(rowsHover));
    async function expectHints(start, expected) {
        const scope = new vscode.Range(doc.positionAt(start), doc.positionAt(doc.getText().length));
        const deadline = Date.now() + 10000;
        while (true) {
            const hints = await vscode.commands.executeCommand('vscode.executeInlayHintProvider', doc.uri, scope);
            const actual = hints.map(h => [doc.offsetAt(h.position), h.label]);
            if (JSON.stringify(actual) === JSON.stringify(expected)) return;
            if (Date.now() >= deadline) assert.deepEqual(actual, expected);
            await delay(100);
        }
    }
    const wait = [rows, 'may suspend'];
    const collection = [rows + 6, ': [Int]'];
    await expectHints(rows, [wait, collection]);
    const settings = vscode.workspace.getConfiguration('relang.inlayHints');
    await settings.update('implicitWaits', false, vscode.ConfigurationTarget.Workspace);
    await expectHints(rows, [collection]);
    await settings.update('collectionTypes', false, vscode.ConfigurationTarget.Workspace);
    await expectHints(rows, []);
    await settings.update('implicitWaits', true, vscode.ConfigurationTarget.Workspace);
    await expectHints(rows, [wait]);
    await settings.update('collectionTypes', true, vscode.ConfigurationTarget.Workspace);
    await replace(effects.replace('rows()', 'rows(7)'));
    await expectHints(rows, [[rows + 7, ': [Int]']]);
    const random = syntaxFixture('random.re');
    await replace(random.slice(0, random.indexOf('random(') + 'random('.length));
    await expectDiagnostics(/^RL1/);
    const wrongType = random.replace('Float', 'Int');
    const drawOffset = wrongType.lastIndexOf('draw');
    await replace(wrongType);
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, drawOffset, 0, drawOffset + 'draw()'.length));
    await checkScopes('random.re', {'support.type': ['Float']});
    const randomHover = await executionHover(random.indexOf('random'));
    assert.ok(randomHover.some(text => text.includes('Float') && text.includes('does not suspend, impure')),
        JSON.stringify(randomHover));
    const spawn = syntaxFixture('spawn.re');
    const childArgument = spawn.lastIndexOf('icon');
    await replace(spawn.slice(0, childArgument));
    await expectDiagnostics(/^RL1/);
    await replace(spawn.slice(0, childArgument) + '42)');
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, childArgument, 0, childArgument + 2));
    await checkScopes('spawn.re', {'keyword.control': ['await', 'spawn']});
    const childHover = await executionHover(spawn.lastIndexOf('child'));
    assert.ok(childHover.some(text => text.includes('Awaitable') && text.includes('does not suspend, impure')),
        JSON.stringify(childHover));
    await expectHints(spawn.indexOf('spawn'), []);
    const handles = syntaxFixture('handle-sources.re');
    await replace(handles.slice(0, handles.indexOf('1ms') + 3));
    await expectDiagnostics(/^RL1/);
    const invalidIdentity = '[alarm] == [alarm]';
    const identityStart = handles.indexOf('alarm == hidden');
    await replace(handles.replace('alarm == hidden', invalidIdentity));
    const identityError = await expectDiagnostics(/^RL2006$/,
        new vscode.Range(0, identityStart, 0, identityStart + invalidIdentity.length));
    assert.ok(!(await actionsAt(identityError)).some(action => action.edit || action.isPreferred));
    const typeStart = handles.indexOf('Awaitable');
    await replace(handles.slice(0, handles.indexOf('let hidden')).replace(', *Timestamp', ''));
    await expectDiagnostics(/^RL2020$/, new vscode.Range(0, typeStart, 0, typeStart + 'Awaitable<Timestamp>'.length));
    await checkScopes('handle-sources.re', {
        'support.type': ['Awaitable', 'Timestamp', 'Timestamp', 'Timestamp'],
        'keyword.operator.comparison': ['<', '>', '==', '!='],
    });
    for (const [name, type] of [['alarm', 'Awaitable<Timestamp, *Timestamp>'], ['hidden', '*Timestamp'], ['same', 'Bool']]) {
        const text = await executionHover(handles.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const selection = syntaxFixture('wait-await.re');
    const startWait = selection.indexOf('wait alarm');
    await replace(selection.slice(0, startWait) + 'wait (alarm');
    await expectDiagnostics(/^RL1/);
    await replace(selection.slice(0, startWait) + 'wait hidden');
    const hiddenWait = await expectDiagnostics(/^RL2008$/,
        new vscode.Range(0, startWait, 0, startWait + 'wait hidden'.length));
    assert.match(hiddenWait.message, /hidden source/);
    await checkScopes('wait-await.re', {
        'keyword.control': ['wait', 'catch', 'return', 'await', 'catch', 'return', 'await', 'wait', 'catch', 'return'],
    });
    for (const [name, type] of [['selected', '*Timestamp'], ['fired', 'Timestamp']]) {
        const text = await executionHover(selection.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const positions = syntaxFixture('list-await.re');
    const collectAt = positions.indexOf('await tasks');
    await replace(positions.slice(0, collectAt) + 'await [a,');
    await expectDiagnostics(/^RL1/);
    await replace(positions.replace('await tasks', 'wait tasks'));
    await expectDiagnostics(/^RL2008$/, new vscode.Range(0, collectAt, 0, collectAt + 'wait tasks'.length));
    await replace(positions.replace('await tasks', 'await tasks catch return'));
    const catchAt = collectAt + 'await tasks '.length;
    await expectDiagnostics(/^RL2006$/, new vscode.Range(0, catchAt, 0, catchAt + 'catch'.length));
    await checkScopes('list-await.re', {'keyword.control': ['await']});
    const positionTypes = [
        ['visible', '[Awaitable<Int | String, *Int | *String>]'],
        ['merged', '[*(Int | String)]'],
        ['tasks', '[*Int]'],
        ['outcomes', '[Failure | Int]'],
    ];
    for (const [name, type] of positionTypes) {
        const text = await executionHover(positions.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    await expectHints(positions.indexOf('visible'),
        positionTypes.map(([name, type]) => [positions.indexOf(name) + name.length, ': ' + type]));
    const race = syntaxFixture('race.re');
    await replace(race.slice(0, race.indexOf('or b') + 2));
    await expectDiagnostics(/^RL1/);
    const selectWinner = race.indexOf('wait race');
    await replace(race.replace('wait race', 'wait hidden'));
    await expectDiagnostics(/^RL2008$/, new vscode.Range(0, selectWinner, 0, selectWinner + 'wait hidden'.length));
    const removed = 'race.awaitables()';
    await replace(race.slice(0, selectWinner) + removed);
    const removedDiagnostic = await expectDiagnostics(/^RL2010$/,
        new vscode.Range(0, selectWinner, 0, selectWinner + removed.length));
    assert.match(removedDiagnostic.message, /Cannot inspect operands/);
    await checkScopes('race.re', {
        'keyword.operator.logical': ['or'],
        'keyword.control': ['wait', 'catch', 'return', 'await', 'catch', 'return'],
    });
    for (const [name, type] of [['winner', '*Timestamp'], ['fired', 'Timestamp']]) {
        const text = await executionHover(race.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const join = syntaxFixture('join.re');
    await replace(join.slice(0, join.indexOf('and b') + 3));
    await expectDiagnostics(/^RL1/);
    const selectPair = join.indexOf('wait pair');
    await replace(join.replace('wait pair', 'wait hidden'));
    await expectDiagnostics(/^RL2008$/, new vscode.Range(0, selectPair, 0, selectPair + 'wait hidden'.length));
    await checkScopes('join.re', {
        'keyword.operator.logical': ['and'],
        'keyword.control': ['wait', 'catch', 'return', 'await', 'catch', 'return'],
    });
    for (const [name, type] of [['selected', '*Timestamp & *Timestamp'], ['values', 'Timestamp & Timestamp']]) {
        const text = await executionHover(join.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const cancellation = syntaxFixture('cancel.re');
    const startCancel = cancellation.indexOf('tasks.cancel');
    await replace(cancellation.slice(0, startCancel) + 'tasks.cancel(');
    await expectDiagnostics(/^RL1/);
    const invalidCancel = '[1, 2].cancel()';
    await replace(cancellation.slice(0, startCancel) + invalidCancel);
    await expectDiagnostics(/^RL2010$/, new vscode.Range(0, startCancel, 0, startCancel + invalidCancel.length));
    await checkScopes('cancel.re', {
        'meta.function.call.relang entity.name.function.call': ['timer', 'cancel', 'cancel', 'hasFailed'],
    });
    const stopped = await executionHover(cancellation.indexOf('stopped'));
    assert.ok(stopped.some(value => value.includes('let stopped: Unit')), JSON.stringify(stopped));
    const unwrap = syntaxFixture('unwrap.re');
    await replace(unwrap.slice(0, unwrap.indexOf('.count') + 1));
    await expectDiagnostics(/^RL1/);
    const invalidUnwrap = unwrap.replace('!Int?', '!Int');
    await replace(invalidUnwrap);
    const bang = invalidUnwrap.lastIndexOf('!');
    const misplaced = await expectDiagnostics(/^RL2006$/, new vscode.Range(0, bang, 0, bang + 1));
    assert.match(misplaced.message, /catch return/);
    assert.ok(!(await actionsAt(misplaced)).some(action => action.edit || action.isPreferred));
    await checkScopes('unwrap.re', {
        'keyword.operator.bang': ['!', '!', '!', '!'],
        'keyword.operator.optional': ['?', '?', '?'],
    });
    for (const [name, expected] of [['total', 'let total: Int'], ['outcome', 'let outcome: Failure | Int']]) {
        const text = await executionHover(unwrap.indexOf(name));
        assert.ok(text.some(value => value.includes(expected)), JSON.stringify(text));
    }
    const equality = syntaxFixture('equality.re');
    const declarations = equality.slice(0, equality.indexOf('let rounded'));
    await replace(declarations + 'next >');
    await expectDiagnostics(/^RL1/);
    const comparison = 'next > cursor';
    await replace(declarations + comparison);
    const mixedComparison = await expectDiagnostics(/^RL2006$/,
        new vscode.Range(0, declarations.length, 0, declarations.length + comparison.length));
    assert.equal(doc.getText(mixedComparison.range), comparison);
    assert.ok(!(await actionsAt(mixedComparison)).some(action => action.edit || action.isPreferred));
    await checkScopes('equality.re', {
        'keyword.operator.comparison': ['>', '>', '==', '<', '!=', '>=', '<='],
        'keyword.operator.cast': ['as', 'as'],
    });
    for (const name of ['rounded', 'exact', 'ordered', 'distinct']) {
        const text = await executionHover(equality.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': Bool')), JSON.stringify(text));
    }
    const transfer = syntaxFixture('transfer.re');
    const payloadOffset = transfer.lastIndexOf('payload');
    await replace(transfer.slice(0, payloadOffset));
    await expectDiagnostics(/^RL1/);
    await replace(transfer.replace('label, payload', 'label, timer(1m)'));
    await expectDiagnostics(/^RL2030$/, new vscode.Range(0, payloadOffset, 0, payloadOffset + 'timer(1m)'.length));
    await checkScopes('transfer.re', {
        'keyword.declaration.type': ['signal'],
        'entity.name.type': ['Update'],
        'support.type': ['Int'],
    });
    const payloadHover = await executionHover(transfer.indexOf('payload'));
    assert.ok(payloadHover.some(value => value.includes('let payload: Update')), JSON.stringify(payloadHover));
    const decoding = syntaxFixture('record-decoding.re');
    const userTarget = decoding.indexOf('as? User') + 4;
    await replace(decoding.slice(0, userTarget));
    await expectDiagnostics(/^RL1/);
    const invalidUser = decoding.slice(0, userTarget + 4).replace('id: Int', 'id: *Int');
    await replace(invalidUser);
    await expectDiagnostics(/^RL2022$/, new vscode.Range(0, invalidUser.lastIndexOf('User'), 0, invalidUser.length));
    await checkScopes('record-decoding.re', {
        'keyword.operator.cast': ['as?', 'as'],
        'support.type': ['Int', 'String', 'Json'],
        'keyword.operator.optional': ['?'],
    });
    for (const [name, type] of [['candidate', 'User?'], ['decoded', 'User']]) {
        const text = await executionHover(decoding.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const maps = syntaxFixture('map-access.re');
    const mapKey = maps.indexOf('?[') + 2;
    await replace(maps.slice(0, mapKey) + '42]');
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, mapKey, 0, mapKey + 2));
    await checkScopes('map-access.re', {
        'keyword.operator.optional-access': ['?[', '?.'],
        'keyword.operator.coalesce': ['??'],
        'support.type': ['Map', 'String', 'Int'],
    });
    for (const [name, type] of [['score', 'Int'], ['updated', 'Map<String, Int>?'], ['payload', 'Json']]) {
        const text = await executionHover(maps.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const lists = syntaxFixture('list-access.re');
    const selectorAt = lists.indexOf('?[') + 2;
    await replace(lists.slice(0, selectorAt));
    await expectDiagnostics(/^RL1/);
    await replace(lists.slice(0, selectorAt) + '"bad"]');
    const invalidIndex = await expectDiagnostics(/^RL2001$/, new vscode.Range(0, selectorAt, 0, selectorAt + 5));
    assert.equal(doc.getText(invalidIndex.range), '"bad"');
    assert.ok(!(await actionsAt(invalidIndex)).some(action => action.edit || action.isPreferred));
    await checkScopes('list-access.re', {
        'keyword.operator.optional': ['?'],
        'keyword.operator.optional-access': ['?[', '?[', '?.'],
        'keyword.operator.coalesce': ['??'],
        'keyword.operator.range': ['..=', '..'],
        'punctuation.section.brackets.begin': ['[', '[', '['],
    });
    for (const [name, type] of [['part', '[Item]?'], ['label', 'String'], ['head', '[Int]']]) {
        const text = await executionHover(lists.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const traversal = syntaxFixture('immediate-map.re');
    await replace(traversal.slice(0, -1));
    await expectDiagnostics(/^RL1/);
    await replace('[1, 2].map { missing }');
    await expectDiagnostics(/^RL2002$/, new vscode.Range(0, 13, 0, 20));
    await replace(traversal);
    const sequential = await expectDiagnostics(/^RL2031$/, new vscode.Range(1, 7, 1, 10));
    assert.equal(sequential.severity, vscode.DiagnosticSeverity.Warning);
    assert.ok(!(await actionsAt(sequential)).some(action => action.edit || action.isPreferred));
    const fetchHover = await executionHover(doc.getText().lastIndexOf('fetch'));
    assert.ok(fetchHover.some(value => value.includes('may suspend')), JSON.stringify(fetchHover));
    await checkScopes('immediate-map.re', {
        'meta.function.call.relang entity.name.function.call': ['map', 'request', 'map'],
    }, '[1, 2].map { request("echo", it, 1, 10s) }.map { await it }');
    const predicates = syntaxFixture('immediate-predicates.re');
    await replace(predicates.slice(0, -1));
    await expectDiagnostics(/^RL1/);
    await replace('[1, 2].filter { it }');
    await expectDiagnostics(/^RL2013$/, new vscode.Range(0, 16, 0, 18));
    await replace('fn keep(n: Int): Bool { let reply: Int = await request("echo", n, 1, 10s) catch 0; reply > 0 }\n' +
        '[1, 2].find { keep(it) }');
    const serialFind = await expectDiagnostics(/^RL2031$/, new vscode.Range(1, 7, 1, 11));
    assert.equal(serialFind.severity, vscode.DiagnosticSeverity.Warning);
    assert.ok(!(await actionsAt(serialFind)).some(action => action.edit || action.isPreferred));
    const keepHover = await executionHover(doc.getText().lastIndexOf('keep'));
    assert.ok(keepHover.some(value => value.includes('may suspend')), JSON.stringify(keepHover));
    await replace('[1, 2].map { request("echo", it, 1, 10s) }.find { let n: Int = await it catch 0; n > 0 }');
    await expectDiagnostics(null);
    await checkScopes('immediate-predicates.re', {
        'meta.function.call.relang entity.name.function.call': ['filter', 'find', 'any', 'all'],
    });
    for (const [name, type] of [['kept', '[Int]'], ['first', 'Int?'], ['some', 'Bool'], ['every', 'Bool']]) {
        const text = await executionHover(predicates.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const foldSort = syntaxFixture('fold-sort.re');
    await replace(foldSort.slice(0, -1));
    await expectDiagnostics(/^RL1/);
    for (const method of ['reduce', 'sortedBy']) {
        const fold = method === 'reduce';
        const invalid = fold ? '[1].reduce(0) { a, x -> false }' : '[1].sortedBy { false }';
        await replace(invalid);
        const start = invalid.indexOf('false');
        await expectDiagnostics(/^RL2001$/, new vscode.Range(0, start, 0, start + 5));
        await replace('fn fetch(n: Int): Int { let reply: Int = await request("echo", n, 1, 10s) catch 0; reply }\n' +
            '[1, 2].' + (fold ? 'reduce(0) { a, x -> a + fetch(x) }' : 'sortedBy { fetch(it) }'));
        const warning = await expectDiagnostics(/^RL2031$/, new vscode.Range(1, 7, 1, 7 + method.length));
        assert.equal(warning.severity, vscode.DiagnosticSeverity.Warning);
        assert.ok(!(await actionsAt(warning)).some(action => action.edit || action.isPreferred));
        const text = await executionHover(doc.getText().lastIndexOf('fetch'));
        assert.ok(text.some(value => value.includes('may suspend')), JSON.stringify(text));
        await replace('[1, 2].map { request("echo", it, 1, 10s) }.' +
            (fold ? 'reduce(0) { a, x -> let n: Int = await x catch 0; a + n }'
                : 'sortedBy { let n: Int = await it catch 0; n }'));
        await expectDiagnostics(null);
    }
    await checkScopes('fold-sort.re', {
        'meta.function.call.relang entity.name.function.call': ['reduce', 'sorted', 'sortedBy'],
    });
    for (const [name, type] of [['total', 'Int'], ['names', '[String]'], ['ranked', '[Float]']]) {
        const text = await executionHover(foldSort.indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    const limits = syntaxFixture('dispatch-limit.re');
    await replace(limits.slice(0, -1));
    await expectDiagnostics(/^RL1/);
    await replace(limits.replace('concurrency(1)', 'concurrency(false)'));
    const limitColumn = limits.lastIndexOf('1');
    await expectDiagnostics(/^RL2001$/, new vscode.Range(0, limitColumn, 0, limitColumn + 5));
    await replace('let tasks = [request("echo", 1, 1, 1h)]\nawait timer(1s)\ntasks.concurrency(1)');
    const lateLimit = await expectDiagnostics(/^RL2032$/, new vscode.Range(2, 6, 2, 17));
    assert.equal(lateLimit.severity, vscode.DiagnosticSeverity.Warning);
    const mapper = 'fn start(x: Int) { let h = request("echo", x, 1, 1h); await timer(1s); h }';
    await replace(mapper + '\n[1, 2].map { start(it) }.concurrency(1)');
    const commit = mapper.indexOf('await');
    await expectDiagnostics(/^RL2033$/, new vscode.Range(0, commit, 0, commit + 5));
    await checkScopes('dispatch-limit.re', {
        'meta.function.call.relang entity.name.function.call': ['concurrency'],
    });
    const limitHover = await executionHover(limits.indexOf('limited'));
    assert.ok(limitHover.some(value => value.includes('let limited: [*Int]')), JSON.stringify(limitHover));
    const updates = syntaxFixture('compound-assignment.re');
    await replace(prefix + 'var total = 10; total +=');
    await expectDiagnostics(/^RL1/);
    const mixedUpdate = prefix + 'var total = 10; total += 0.5';
    await replace(mixedUpdate);
    const updateOp = mixedUpdate.indexOf('+=');
    const invalidUpdate = await expectDiagnostics(/^RL2006$/, new vscode.Range(0, updateOp, 0, updateOp + 2));
    assert.equal(doc.getText(invalidUpdate.range), '+=');
    assert.ok(!(await actionsAt(invalidUpdate)).some(action => action.edit || action.isPreferred));
    await replace('let total = 10; total += 2');
    const fixedTarget = await expectDiagnostics(/^RL2026$/, new vscode.Range(0, 16, 0, 21));
    assert.ok((await actionsAt(fixedTarget)).some(action => action.title === "Change 'let' to 'var'" && action.edit));
    await checkScopes('compound-assignment.re', {
        'keyword.operator.assignment': ['=', '+=', '-=', '*=', '/=', '%='],
        'keyword.operator.arithmetic': ['*'],
    });
    const totalHover = await executionHover(updates.indexOf('total'));
    assert.ok(totalHover.some(value => value.includes('var total: Int')), JSON.stringify(totalHover));
    await checkScopes('bindings.re', {'keyword.declaration': ['let', 'var']});
    const bindings = 'let smile = "😀"; ' + doc.getText();
    const keyword = bindings.indexOf('var');
    const name = bindings.indexOf('count');
    const write = bindings.indexOf('count', name + 1);
    await replace('var count = ');
    await expectDiagnostics(/^RL1/);
    const repeated = bindings + '; count = count + 1';
    await replace(repeated.replace('var', 'let'));
    const immutable = await expectDiagnostics(/^RL2026$/, new vscode.Range(0, write, 0, write + 5));
    assert.equal(immutable.severity, vscode.DiagnosticSeverity.Error);
    assert.ok(immutable.relatedInformation[0].location.range.isEqual(new vscode.Range(0, name, 0, name + 5)));
    const mutable = (await actionsAt(immutable)).find(action => action.title === "Change 'let' to 'var'");
    assert.ok(mutable?.edit, 'Expected a checked declaration edit');
    const edits = mutable.edit.get(doc.uri);
    assert.equal(edits.length, 1);
    assert.ok(edits[0].range.isEqual(new vscode.Range(0, keyword, 0, keyword + 3)));
    assert.equal(edits[0].newText, 'var');
    assert.ok(await inHostStep('changing the declaration to var', () => vscode.workspace.applyEdit(mutable.edit)));
    assert.equal(doc.getText(), repeated);
    await expectDiagnostics(null);
    const hovers = await inHostStep('checking the mutable binding type', () =>
        vscode.commands.executeCommand('vscode.executeHoverProvider', doc.uri, new vscode.Position(0, name)));
    const hoverText = hovers.flatMap(hover => hover.contents.map(item => typeof item === 'string' ? item : item.value));
    assert.ok(hoverText.some(text => text?.replaceAll('&nbsp;', ' ').includes('var count: Int')),
        JSON.stringify(hoverText));
    await replace(bindings.slice(0, write));
    const unused = await expectDiagnostics(/^RL2027$/, new vscode.Range(0, name, 0, name + 5));
    assert.equal(unused.severity, vscode.DiagnosticSeverity.Warning);
    const makeFixed = (await actionsAt(unused)).find(action => action.title === "Change 'var' to 'let'");
    assert.ok(makeFixed?.edit, 'Expected a checked immutable declaration edit');
    const fixedEdits = makeFixed.edit.get(doc.uri);
    assert.equal(fixedEdits.length, 1);
    assert.ok(fixedEdits[0].range.isEqual(new vscode.Range(0, keyword, 0, keyword + 3)));
    assert.equal(fixedEdits[0].newText, 'let');
    assert.ok(await inHostStep('changing the declaration to let', () => vscode.workspace.applyEdit(makeFixed.edit)));
    assert.equal(doc.getText(), bindings.slice(0, write).replace('var', 'let'));
    await expectDiagnostics(null);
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
    await expectDiagnostics(/^RL2022$/, new vscode.Range(0, 6, 0, 10));
    await replace('42 as?');
    await expectDiagnostics(/^RL1/);
    await replace(prefix + '42 as! Int');
    await expectDiagnostics(/^RL1001$/, new vscode.Range(0, prefix.length + 3, 0, prefix.length + 6));
    await replace(prefix + '1.5 as? Bool');
    await expectDiagnostics(/^RL2022$/, new vscode.Range(0, prefix.length + 8, 0, prefix.length + 12));
    await checkScopes('casts.re', {
        'keyword.operator.cast': ['as?', 'as', 'as?', 'as'],
        'keyword.operator.optional': ['?'],
        'constant.numeric.float': ['42.0', '1e30', '1.5'],
    });
    for (const [name, type] of Object.entries({measured: 'Int?', precise: 'Int', optional: 'Int?', fixed: 'Int'})) {
        const text = await executionHover(doc.getText().indexOf(name));
        assert.ok(text.some(value => value.includes('let ' + name + ': ' + type)), JSON.stringify(text));
    }
    await checkScopes('scalars.re', {
        'constant.numeric.float': ['1_2.5e+0_1', '42e0'],
        'string.quoted.other.bytes.relang constant.character.escape': ['\\x41'],
        'constant.numeric.integer': ['9_007_199_254_740_993', '18446744073709551616'],
        'constant.numeric.duration': ['9223372036854775808ms'],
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
    await restartClient();
    await replace('missing');
    const missing = await expectDiagnostics(/^RL2002$/);
    assert.ok(missing.message.includes('Declare it first with `let missing = ...`'));
    assert.ok(!(await actionsAt(missing)).some(action => action.edit || action.isPreferred));
    await replace('let missing = 42; missing;;');
    const extra = await expectDiagnostics(/^RL1001$/, new vscode.Range(0, 26, 0, 27));
    const fix = (await actionsAt(extra)).find(action => action.title === 'Remove duplicate final semicolon');
    assert.ok(fix?.edit, 'Expected a checked duplicate semicolon removal');
    assert.ok(await inHostStep('applying the duplicate semicolon fix', () => vscode.workspace.applyEdit(fix.edit)));
    assert.equal(doc.getText(), 'let missing = 42; missing;');
    await expectDiagnostics(null);
    assert.ok(await inHostStep('saving the fixed document', () => doc.save()));
    async function switchFile(file) {
        await vscode.commands.executeCommand('workbench.action.closeActiveEditor');
        doc = await vscode.workspace.openTextDocument(vscode.Uri.joinPath(root, file));
        editor = await vscode.window.showTextDocument(doc);
        assert.equal(doc.languageId, 'relang');
    }
    await switchFile('choices.relang');
    const choices = doc.getText();
    async function constructorsAt(offset) {
        const list = await vscode.commands.executeCommand('vscode.executeCompletionItemProvider',
            doc.uri, doc.positionAt(offset));
        return list.items.filter(item => item.kind === vscode.CompletionItemKind.Constructor)
            .map(item => typeof item.label === 'string' ? item.label : item.label.label).sort();
    }
    const allow = choices.indexOf('Allow(');
    const decisions = await vscode.commands.executeCommand('vscode.executeDefinitionProvider', doc.uri, doc.positionAt(allow));
    assert.equal(decisions.length, 1);
    assert.equal((decisions[0].uri ?? decisions[0].targetUri).toString(),
        vscode.Uri.joinPath(root, 'decisions.relang').toString());
    assert.deepEqual(await constructorsAt(allow), ['Allow']);
    const declined = choices.indexOf('Declined(');
    assert.deepEqual(await constructorsAt(declined), ['Approved', 'Declined', 'Ordinary']);
    await replace(choices.replace('D.Declined(reason: "no")', 'D.De'));
    await expectDiagnostics(/^RL2/);
    assert.deepEqual(await constructorsAt(declined + 2), ['Declined']);
    await replace(choices);
    await expectDiagnostics(null);
    await doc.save();
    await switchFile('orders.relang');
    const moduleSource = doc.getText();
    const tokens = await vscode.commands.executeCommand('_workbench.captureSyntaxTokens', doc.uri);
    assert.ok(tokens.some(token => token.c === 'const' && token.t.includes('keyword.declaration.relang')));
    await replace(moduleSource + '\ntotal()');
    await expectDiagnostics(/^RL1001$/);
    await replace(moduleSource);
    await expectDiagnostics(null);
    const constants = await vscode.commands.executeCommand('vscode.executeHoverProvider', doc.uri, new vscode.Position(0, 6));
    assert.ok(constants.some(hover => hover.contents.some(item =>
        (typeof item === 'string' ? item : item.value)?.replaceAll('&nbsp;', ' ').includes('const N: Int'))));
    assert.ok(await doc.save());
    await switchFile('main.relang');
    const caller = doc.getText();
    const imports = await vscode.commands.executeCommand('_workbench.captureSyntaxTokens', doc.uri);
    assert.ok(imports.some(token => token.c === 'import' && token.t.includes('keyword.control.module.relang')));
    await replace(caller.replace('from catalog', 'from'));
    await expectDiagnostics(/^RL1/);
    await replace(caller.replace('cost(3)', 'cost("oops")'));
    await expectDiagnostics(/^RL2001$/);
    await replace(caller);
    await expectDiagnostics(null);
    const targets = await vscode.commands.executeCommand('vscode.executeDefinitionProvider', doc.uri,
        doc.positionAt(caller.indexOf('cost(')));
    const items = vscode.Uri.joinPath(root, 'shop', 'items.relang');
    assert.equal(targets.length, 1);
    const definition = targets[0];
    assert.equal((definition.uri ?? definition.targetUri).toString(), items.toString());
    const location = definition.range ?? definition.targetSelectionRange;
    assert.equal(fs.readFileSync(items.fsPath, 'utf8').indexOf('price'), location.start.character);
    const imported = await vscode.workspace.openTextDocument(items);
    const original = imported.getText();
    const cost = caller.indexOf('cost(');
    async function editPrice(text) {
        const edit = new vscode.WorkspaceEdit();
        edit.replace(items, new vscode.Range(imported.positionAt(0), imported.positionAt(imported.getText().length)), text);
        assert.ok(await vscode.workspace.applyEdit(edit));
    }
    await editPrice('fn price(n: Int): Int { await timer(1ms); n }');
    await expectHints(cost, [[cost, 'may suspend']]);
    await editPrice(original);
    await expectHints(cost, []);
    assert.ok(await imported.save());
    assert.ok(await doc.save());
    await switchFile('fetch.relang');
    const fetchSource = doc.getText();
    await replace(fetchSource.replace('http.get(url)', 'http.get(42)'));
    const urlError = await expectDiagnostics(/^RL2001$/);
    assert.equal(doc.getText(urlError.range), '42');
    assert.match(urlError.message, /expected String but got Int/);
    await replace(fetchSource);
    await expectDiagnostics(null);
    assert.ok(await doc.save());
    await switchFile('transfer.relang');
    const transferSource = doc.getText();
    const transferWarning = await expectDiagnostics(/^RL2023$/);
    assert.match(transferWarning.message, /recipient: payee/);
    const paymentModule = await vscode.workspace.openTextDocument(vscode.Uri.joinPath(root, 'payments.relang'));
    const paymentSource = paymentModule.getText();
    const paymentEdit = new vscode.WorkspaceEdit();
    paymentEdit.replace(paymentModule.uri,
        new vscode.Range(paymentModule.positionAt(0), paymentModule.positionAt(paymentSource.length)),
        paymentSource.replaceAll('recipient: AccountId', 'recipient: PaymentId'));
    assert.ok(await vscode.workspace.applyEdit(paymentEdit));
    const mismatch = await expectDiagnostics(/^RL2001$/);
    assert.equal(doc.getText(), transferSource);
    assert.equal(doc.getText(mismatch.range), 'payee');
    assert.match(mismatch.message, /payments\.PaymentId/);
    assert.doesNotMatch(mismatch.message, /recipient: payee/);
    assert.ok(!vscode.languages.getDiagnostics(doc.uri).some(d => (d.code?.value ?? d.code) === 'RL2023'));
    await replace(transferSource.replace('payee: payments.AccountId', 'payee: payments.PaymentId'));
    await expectDiagnostics(null);
    assert.ok(await paymentModule.save());
    assert.ok(await doc.save());
    await switchFile('program.re');
    await replace('missing');
    await expectDiagnostics(/^RL2002$/);
    await replace('fn private(): Int = 1; let const = private(); "$const"');
    await expectDiagnostics(null);
    assert.ok(await doc.save());
    const scriptTokens = await vscode.commands.executeCommand('_workbench.captureSyntaxTokens', doc.uri);
    assert.ok(scriptTokens.some(token => token.c === 'private' && token.t.includes('entity.name.function.relang')));
    assert.equal(scriptTokens.filter(token => token.c === 'const' && token.t.includes('variable.other.relang')).length, 2);
    fs.writeFileSync(vscode.Uri.joinPath(root, 'passed').fsPath, 'ok');
};
