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
    for (const pkg of [manifest, require(path.join(shared, 'package.json'))]) {
        assert.deepEqual(pkg.contributes.languages[0].extensions, ['.re', '.relang']);
    }
    const [constant, entry] = fs.readFileSync(path.join(shared, '../conformance/modules/named/orders.relang'),
        'utf8').trim().split(/\r?\n/);
    const imported = fs.readFileSync(path.join(shared, 'test/modules/main.relang'), 'utf8').split('\n')[0];
    expect(imported, 'import', 'keyword.control.module');
    expect(imported, 'from', 'keyword.control.module');
    expect(imported, 'as', 'keyword.control.module');
    expect('export * from shop.items', 'export', 'keyword.control.module');
    expect('import * as Shop from shop.items', '*', 'keyword.operator.wildcard');
    expect('import * as Shop from shop.items', 'shop.items', 'entity.name.namespace');
    expect('// import a from b', '// import a from b', 'comment.line.double-slash');
    expect('"import a from b"', 'import a from b', 'string.quoted.double');
    expect(constant, 'const', 'keyword.declaration');
    expect(entry, 'total', 'entity.name.function');
    const fetchCall = fs.readFileSync(path.join(shared, '../examples/bindings/fetch.relang'),
        'utf8').split(/\r?\n/).find(line => line.includes('http.get(url)'));
    expect(fetchCall, 'get', 'entity.name.function.call');
    const httpErrors = fs.readFileSync(path.join(shared, 'test/http-errors.re'), 'utf8').trim();
    for (const type of ['HttpStatus', 'InvalidResponse']) {
        expect(httpErrors, type, 'support.type');
        expect(type + 'Record', type + 'Record', 'variable.other');
    }
    const paymentCall = fs.readFileSync(path.join(shared, '../relang-lsp/src/test/resources/transfer.relang'),
        'utf8').trim().split(/\r?\n/).at(-1);
    expect(paymentCall, 'transfer', 'entity.name.function.call');
    const charge = fs.readFileSync(path.join(shared, '../examples/bindings/payments.relang'),
        'utf8').split(/\r?\n/).find(line => line.startsWith('fn charge('));
    expect(charge, 'boundAction', 'entity.name.function.call');
    expect(charge, 'payments.charge', 'string.quoted.double');
    const errors = fs.readFileSync(path.join(shared, 'test/payment-errors.re'), 'utf8').trim();
    for (const type of ['ProviderUnavailable', 'InvalidRequest']) {
        expect(errors, type, 'support.type');
        expect(type + 'Record', type + 'Record', 'variable.other');
    }
    expect('private const N = 1', 'private', 'keyword.declaration');
    expect('let constant = 1', 'constant', 'variable.other');
    const positions = fs.readFileSync(path.join(shared, 'test/list-await.re'), 'utf8').trim();
    expect(positions, 'await', 'keyword.control');
    expect(positions, 'Awaitable', 'support.type');
    const race = fs.readFileSync(path.join(shared, 'test/race.re'), 'utf8').trim();
    expect(race, 'or', 'keyword.operator.logical');
    expect(race, 'wait', 'keyword.control');
    expect(race, 'await', 'keyword.control');
    const join = fs.readFileSync(path.join(shared, 'test/join.re'), 'utf8').trim();
    expect(join, 'and', 'keyword.operator.logical');
    expect(join, 'wait', 'keyword.control');
    expect(join, 'await', 'keyword.control');
    const cancellation = fs.readFileSync(path.join(shared, 'test/cancel.re'), 'utf8').trim();
    expect(cancellation, 'cancel', 'entity.name.function.call');
    expect('let cancel = 1', 'cancel', 'variable.other');
    const selection = fs.readFileSync(path.join(shared, 'test/wait-await.re'), 'utf8').trim();
    for (const token of ['wait', 'await']) {
        expect(selection, token, 'keyword.control');
        expect(token + '(alarm)', token, 'keyword.control');
        expect('fn ' + token + '()', token, 'keyword.control');
        expect('"' + token + '"', token, 'string.quoted.double');
        expect('"$' + token + '"', '$' + token, 'invalid.illegal.interpolation');
        expect('// ' + token, '// ' + token, 'comment.line.double-slash');
    }
    expect('let waiter = 1', 'waiter', 'variable.other');
    expect('try(x)', 'try', 'entity.name.function.call');
    const handles = fs.readFileSync(path.join(shared, 'test/handle-sources.re'), 'utf8').trim();
    expect(handles, 'Awaitable', 'support.type');
    expect(handles, '*', 'keyword.operator.arithmetic');
    for (const token of ['==', '!=']) expect(handles, token, 'keyword.operator.comparison');
    expect('let AwaitableItem = 1', 'AwaitableItem', 'variable.other');
    expect('"Awaitable"', 'Awaitable', 'string.quoted.double');
    expect('// Awaitable', '// Awaitable', 'comment.line.double-slash');
    const effects = fs.readFileSync(path.join(shared, 'test/effects.re'), 'utf8').trim();
    expect(effects, 'rows', 'entity.name.function');
    expect(effects, 'rows', 'entity.name.function.call');
    expect(effects, 'read', 'entity.name.function.call');
    expect(effects, 'await', 'keyword.control');
    const fallible = fs.readFileSync(path.join(shared, 'test/fallible.re'), 'utf8').trim();
    for (const token of ['await', 'catch', 'return']) expect(fallible, token, 'keyword.control');
    expect(fallible, 'problem', 'variable.other');
    expect(fallible, '!', 'keyword.operator.bang');
    expect('read()catch(0)', 'catch', 'keyword.control');
    expect('let catcher = 1', 'catcher', 'variable.other');
    expect('fn catch()', 'catch', 'keyword.control');
    expect('"catch"', 'catch', 'string.quoted.double');
    expect('"$catch"', '$catch', 'invalid.illegal.interpolation');
    expect('// catch', '// catch', 'comment.line.double-slash');
    const failures = fs.readFileSync(path.join(shared, 'test/failures.re'), 'utf8').trim();
    for (const name of ['Failure', 'AndFailed', 'FailureMeta']) expect(failures, name, 'support.type');
    expect('AndFailedRecord', 'AndFailedRecord', 'variable.other');
    expect('"OrFailed"', 'OrFailed', 'string.quoted.double');
    expect('// ExecutionRef', '// ExecutionRef', 'comment.line.double-slash');
    const products = fs.readFileSync(path.join(shared, 'test/products.re'), 'utf8').trim();
    expect(products, 'Pair', 'entity.name.type');
    expect(products, 'None', 'support.type');
    expect(products, 'none', 'constant.language');
    expect(products, '|', 'keyword.operator.union');
    expect(products, 'left', 'variable.other');
    expect(products, 'price', 'variable.other');
    assert.equal(tokenizer.tokenizeLine(products, INITIAL).tokens.filter(t =>
        t.scopes.includes('keyword.operator.product.relang')).length, 7);
    for (const access of ['ShellOutputMode.None', 'x.None', 'x. None', 'x.\tNone']) {
        expect(access, '.', 'punctuation.accessor');
        expect(access, 'None', 'variable.other');
    }
    const maps = fs.readFileSync(path.join(shared, 'test/map-access.re'), 'utf8').trim();
    expect(maps, 'Map', 'support.type');
    expect(maps, '?[', 'keyword.operator.optional-access');
    expect(maps, '??', 'keyword.operator.coalesce');
    const equality = fs.readFileSync(path.join(shared, 'test/equality.re'), 'utf8').trim();
    for (const operator of ['==', '!=', '<', '<=', '>', '>=']) {
        expect(equality, operator, 'keyword.operator.comparison');
        expect('a' + operator + 'b', operator, 'keyword.operator.comparison');
    }
    expect('"a!=b"', 'a!=b', 'string.quoted.double');
    expect('// a==b', '// a==b', 'comment.line.double-slash');
    const lists = fs.readFileSync(path.join(shared, 'test/list-access.re'), 'utf8').trim();
    expect(lists, '?[', 'keyword.operator.optional-access');
    expect(lists, '?.', 'keyword.operator.optional-access');
    expect(lists, '??', 'keyword.operator.coalesce');
    expect(lists, '?', 'keyword.operator.optional');
    expect(lists, '[', 'punctuation.section.brackets.begin');
    expect(lists, 'append', 'entity.name.function.call');
    expect(lists, '..=', 'keyword.operator.range');
    expect(lists, '..', 'keyword.operator.range');
    expect('xs? [1]', '?', 'keyword.operator.optional');
    expect('xs? [1]', '[', 'punctuation.section.brackets.begin');
    expect('"${xs?[0]??0}"', '?[', 'keyword.operator.optional-access');
    expect('xs??[0]', '??', 'keyword.operator.coalesce');
    expect('xs??[0]', '[', 'punctuation.section.brackets.begin');
    expect('"xs?[0]"', 'xs?[0]', 'string.quoted.double');
    expect('// xs?[0]', '// xs?[0]', 'comment.line.double-slash');
    const optionals = fs.readFileSync(path.join(shared, 'test/optionals.re'), 'utf8').trim();
    expect(optionals, '?.', 'keyword.operator.optional-access');
    expect(optionals, '??', 'keyword.operator.coalesce');
    expect(optionals, 'as?', 'keyword.operator.cast');
    assert.equal(tokenizer.tokenizeLine(optionals, INITIAL).tokens.filter(t =>
        t.scopes.includes('keyword.operator.optional.relang')).length, 3);
    for (const access of ['x?.None', 'x?. None', 'x?.\tNone']) {
        expect(access, '?.', 'keyword.operator.optional-access');
        expect(access, 'None', 'variable.other');
    }
    expect('x as? Int??0', '??', 'keyword.operator.coalesce');
    expect('x as? Int??0', 'as?', 'keyword.operator.cast');
    expect('1+?2??0', '+?', 'keyword.operator.arithmetic');
    expect('1+?2??0', '??', 'keyword.operator.coalesce');
    expect('"x?.name ?? y"', 'x?.name ?? y', 'string.quoted.double');
    expect('// x?.name ?? y', '// x?.name ?? y', 'comment.line.double-slash');
    expect('"${x?.name ?? y}"', '?.', 'keyword.operator.optional-access');
    expect('"${x?.name ?? y}"', '??', 'keyword.operator.coalesce');
    const self = fs.readFileSync(path.join(shared, 'test/self.re'), 'utf8').trim();
    const selfTokens = tokenizer.tokenizeLine(self, INITIAL).tokens;
    const scoped = scope => selfTokens.filter(t => t.scopes.includes(scope + '.relang'))
        .map(t => self.slice(t.startIndex, t.endIndex));
    assert.deepEqual(scoped('punctuation.accessor'), ['.', '.', '.', '.']);
    assert.deepEqual(scoped('variable.other').filter(word => word === 'self'), Array(5).fill('self'));
    for (const field of ['id', 'parentId', 'createdAt']) {
        expect(self, field, 'variable.other');
    }
    for (const identifier of ['const', 'private', 'import', 'export', 'from', 'checkpoint', 'pending', 'resolved']) {
        expect('let ' + identifier + ' = 1', identifier, 'variable.other');
        expect('"$' + identifier + '"', identifier, 'variable.other');
        expect('fn ' + identifier + '() = 1', identifier, 'entity.name.function');
    }
    expect('private fn total() = 1', 'private', 'keyword.declaration');
    const diagnosticLine = name => fs.readFileSync(path.join(shared, '../conformance/diagnostics', name,
        'program.re'), 'utf8').trim().split(/\r?\n/).at(-1);
    expect(diagnosticLine('type-unicode'), 'Int', 'support.type');
    expect(diagnosticLine('type-unicode'), 'oops', 'string.quoted.double');
    expect(diagnosticLine('interpolation-effect'), '@', 'invalid.illegal.interpolation');
    expect('signal Approval { ok: Bool }', 'signal', 'keyword.declaration.type');
    const match = fs.readFileSync(path.join(shared, 'test/match.re'), 'utf8').trim();
    expect(match, 'match', 'keyword.control');
    expect(match, 'is', 'keyword.operator.type-test');
    expect(match, 'not', 'keyword.operator.logical');
    expect(match, 'rejection', 'variable.other');
    expect(match, '->', 'keyword.operator.arrow');
    expect('match { true -> 1, _ -> 2 }', '_', 'constant.language.wildcard');
    expect('let island = 1', 'island', 'variable.other');
    expect('"is not"', 'is not', 'string.quoted.double');
    expect('"$is"', '$is', 'invalid.illegal.interpolation');
    expect('"$island"', 'island', 'variable.other');
    expect('"${value is Int}"', 'is', 'keyword.operator.type-test');
    const variants = fs.readFileSync(path.join(shared, 'test/variants.re'), 'utf8').trim();
    expect('let sealed = 1', 'sealed', 'variable.other');
    expect(variants, 'Decision', 'entity.name.type');
    expect(variants, '|', 'keyword.operator.union');
    expect(variants, 'Approved', 'entity.name.function.call');
    expect('private type S = A', 'private', 'keyword.declaration');
    expect('let sealedValue = 1', 'sealedValue', 'variable.other');
    expect('"sealed type"', 'sealed type', 'string.quoted.double');
    expect('// sealed type', '// sealed type', 'comment.line.double-slash');
    expect('type Record {}', 'Record', 'entity.name.type');
    const records = fs.readFileSync(path.join(shared, 'test/records.re'), 'utf8').trim();
    expect(records, 'Point', 'entity.name.type');
    expect(records, 'Point', 'entity.name.function.call');
    expect('let { x } = p', 'x', 'variable.other');
    expect('for { y } in points { y }', 'for', 'keyword.control');
    expect('"value: ${Point(x: 1).x}"', 'Point', 'entity.name.function.call');
    expect('fn add(a: Int)', 'add', 'entity.name.function');
    expect('let result = add(1)', 'add', 'entity.name.function.call');
    const bindings = fs.readFileSync(path.join(shared, 'test/bindings.re'), 'utf8').trim();
    const statements = fs.readFileSync(path.join(shared, 'test/statements.re'), 'utf8').trim();
    for (const token of ['for', 'in', 'if', 'continue', 'return']) {
        expect(statements, token, 'keyword.control');
    }
    const traversal = fs.readFileSync(path.join(shared, 'test/immediate-map.re'), 'utf8').trim().split(/\r?\n/)[1];
    expect(traversal, 'map', 'entity.name.function.call');
    expect(traversal, 'fetch', 'entity.name.function.call');
    expect(traversal, 'it', 'variable.other');
    expect('values?.map{ it }', 'map', 'entity.name.function.call');
    expect('values.map', 'map', 'variable.other');
    expect('if map { 1 }', 'map', 'variable.other');
    expect('values.remap { it }', 'remap', 'variable.other');
    expect('// values.map { it }', '// values.map { it }', 'comment.line.double-slash');
    expect('"values.map { it }"', 'values.map { it }', 'string.quoted.double');
    const predicates = fs.readFileSync(path.join(shared, 'test/immediate-predicates.re'), 'utf8').trim();
    for (const method of ['filter', 'find', 'any', 'all']) {
        expect(predicates, method, 'entity.name.function.call');
        expect('items?.' + method + '{ it }', method, 'entity.name.function.call');
        expect('items.' + method, method, 'variable.other');
        expect('if ' + method + ' { 1 }', method, 'variable.other');
    }
    const limits = fs.readFileSync(path.join(shared, 'test/dispatch-limit.re'), 'utf8').trim();
    expect(limits, 'concurrency', 'entity.name.function.call');
    expect('tasks?.concurrency(2)', 'concurrency', 'entity.name.function.call');
    expect('tasks.concurrency', 'concurrency', 'variable.other');
    const foldSort = fs.readFileSync(path.join(shared, 'test/fold-sort.re'), 'utf8').trim();
    for (const method of ['reduce', 'sorted', 'sortedBy']) {
        expect(foldSort, method, 'entity.name.function.call');
        expect('items.' + method, method, 'variable.other');
    }
    expect('items?.sortedBy{ it }', 'sortedBy', 'entity.name.function.call');
    expect('if sortedBy { 1 }', 'sortedBy', 'variable.other');
    expect('items?.reduce(0) { a, x -> x }', 'reduce', 'entity.name.function.call');
    const updates = fs.readFileSync(path.join(shared, 'test/compound-assignment.re'), 'utf8').trim();
    for (const op of ['+=', '-=', '*=', '/=', '%=']) {
        expect(updates, op, 'keyword.operator.assignment');
        expect('"${if true { x' + op + '2; x } else { 0 }}"', op, 'keyword.operator.assignment');
        expect('"x' + op + '2"', 'x' + op + '2', 'string.quoted.double');
        expect('// x' + op + '2', '// x' + op + '2', 'comment.line.double-slash');
    }
    expect('x + = 2', '+', 'keyword.operator.arithmetic');
    expect('x + = 2', '=', 'keyword.operator.assignment');
    const arithmetic = fs.readFileSync(path.join(shared, 'test/arithmetic.re'), 'utf8').trim();
    expect(arithmetic, 'Int', 'support.type');
    expect(arithmetic, 'parse', 'entity.name.function.call');
    expect(arithmetic, '?', 'keyword.operator.optional');
    for (const op of ['+?', '-?', '*?', '/?', '%?']) {
        expect(arithmetic, op, 'keyword.operator.arithmetic');
        expect('"${1' + op + '2}"', op, 'keyword.operator.arithmetic');
        for (const source of ['"1' + op + '2"', '// 1' + op + '2']) {
            assert.ok(!tokenizer.tokenizeLine(source, INITIAL).tokens.some(t =>
                t.scopes.includes('keyword.operator.arithmetic.relang')), source);
        }
    }
    expect('let parse = 1', 'parse', 'variable.other');
    expect('-2', '-', 'keyword.operator.arithmetic');
    expect('7 -', '-', 'keyword.operator.arithmetic');
    expect(bindings, 'var', 'keyword.declaration');
    expect(bindings, 'let', 'keyword.declaration');
    expect('var value:Int=1', 'value', 'variable.other');
    expect('let variable = 1', 'variable', 'variable.other');
    expect('fn var() = 0', 'var', 'keyword.declaration');
    expect('"var"', 'var', 'string.quoted.double');
    expect('// var', '// var', 'comment.line.double-slash');
    expect('"$var"', '$var', 'invalid.illegal.interpolation');
    expect('"$variant"', 'variant', 'variable.other');
    expect('fn add(a: Int=1, b: Int) = a + b', '1', 'constant.numeric.integer');
    expect('add(b:2)', 'add', 'entity.name.function.call');
    expect('add(b:2)', ':', 'punctuation.separator.colon');
    expect('let name: String?', '?', 'keyword.operator.optional');
    expect('await receive<Approval>() catch return', 'receive', 'keyword.control');
    const random = fs.readFileSync(path.join(shared, 'test/random.re'), 'utf8').trim();
    expect(random, 'random', 'entity.name.function.call');
    expect('random', 'random', 'variable.other');
    expect('"random()"', 'random()', 'string.quoted.double');
    expect('// random()', '// random()', 'comment.line.double-slash');
    const spawn = fs.readFileSync(path.join(shared, 'test/spawn.re'), 'utf8').trim();
    expect(spawn, 'spawn', 'keyword.control');
    expect(spawn, 'child', 'entity.name.function.call');
    expect('spawned', 'spawned', 'variable.other');
    expect('"spawn"', 'spawn', 'string.quoted.double');
    expect('// spawn', '// spawn', 'comment.line.double-slash');
    expect('"$spawn"', '$spawn', 'invalid.illegal.interpolation');
    const unwrap = fs.readFileSync(path.join(shared, 'test/unwrap.re'), 'utf8').trim();
    assert.equal(tokenizer.tokenizeLine(unwrap, INITIAL).tokens.filter(t =>
        t.scopes.includes('keyword.operator.bang.relang')).length, 4);
    expect('item!.count! != 0', '!', 'keyword.operator.bang');
    expect('item!.count! != 0', '!=', 'keyword.operator.comparison');
    expect('"item!"', 'item!', 'string.quoted.double');
    expect('// count!', '// count!', 'comment.line.double-slash');
    expect('if (x!=1e-2)', '!=', 'keyword.operator.comparison');
    expect('if (x!=1e-2)', '1e-2', 'constant.numeric.float');
    expect('1..=4', '..=', 'keyword.operator.range');
    expect('timer(1min)', '1min', 'constant.numeric.duration');
    for (const literal of fs.readFileSync(path.join(shared, 'test/durations.re'), 'utf8').trim().split(';')) {
        expect('timer(' + literal + ')', literal, 'constant.numeric.duration');
    }
    for (const source of ['1__0m', '1_m', '_1m', 'time1m', '"1m"', '// 1m']) {
        assert.ok(!tokenizer.tokenizeLine(source, INITIAL).tokens.some(
            t => t.scopes.includes('constant.numeric.duration.relang')), source);
    }
    expect('1.5m', '1.5', 'constant.numeric.float');
    expect('1e-2m', '1e-2', 'constant.numeric.float');
    expect('1more', '1m', 'constant.numeric.duration');
    expect('1more', 'ore', 'variable.other');
    expect('1m2m', '2m', 'constant.numeric.duration');
    expect('1min2m', '2m', 'constant.numeric.duration');
    expect('1m1.5m', '1.5', 'constant.numeric.float');
    expect('1__0m', '1', 'constant.numeric.integer');
    expect('1__0m', '__0m', 'variable.other');
    expect('1__0', '__0', 'variable.other');
    expect('1e', 'e', 'variable.other');
    expect('1e+1__2', '1e+1', 'constant.numeric.float');
    expect('1_2.5e+0_1', '1_2.5e+0_1', 'constant.numeric.float');
    expect('1_2.3_4e-5_6', '1_2.3_4e-5_6', 'constant.numeric.float');
    expect('42e0', '42e0', 'constant.numeric.float');
    expect('1..2', '..', 'keyword.operator.range');
    const transfer = fs.readFileSync(path.join(shared, 'test/transfer.re'), 'utf8').trim();
    expect(transfer, 'signal', 'keyword.declaration.type');
    expect(transfer, 'Update', 'entity.name.type');
    expect(transfer, 'Int', 'support.type');
    const decoding = fs.readFileSync(path.join(shared, 'test/record-decoding.re'), 'utf8').trim();
    expect(decoding, 'as?', 'keyword.operator.cast');
    expect(decoding, 'as', 'keyword.operator.cast');
    expect(decoding, 'Json', 'support.type');
    const casts = fs.readFileSync(path.join(shared, 'test/casts.re'), 'utf8').trim();
    expect(casts, 'as?', 'keyword.operator.cast');
    expect(casts, 'as', 'keyword.operator.cast');
    expect('42as Float', 'as', 'keyword.operator.cast');
    expect('42.0as?Int', 'as?', 'keyword.operator.cast');
    expect('let aside = 3', 'aside', 'variable.other');
    expect('"as?"', 'as?', 'string.quoted.double');
    expect('// as?', '// as?', 'comment.line.double-slash');
    expect('1 as! Float', 'as!', 'invalid.illegal.cast');
    expect('let alias = 0', 'alias', 'variable.other');
    expect('let assert = 0', 'assert', 'variable.other');
    expect('b"\\x41"', '\\x41', 'constant.character.escape');
    expect('b"\\xG1"', '\\x', 'invalid.illegal.escape');
    expect('fn as() = 0', 'as', 'keyword.operator.cast');
    expect('"as"', 'as', 'string.quoted.double');
    expect('// as', '// as', 'comment.line.double-slash');
    const incomplete = tokenizer.tokenizeLine('b"missing', INITIAL);
    const next = tokenizer.tokenizeLine('1 as Float', incomplete.ruleStack);
    assert.ok(next.tokens.some(t => t.scopes.includes('keyword.operator.cast.relang')));
    expect('1mtrue', 'true', 'constant.language.boolean');
    expect('1mlet x = 1', 'let', 'keyword.declaration');
    expect('1minread()', 'read', 'entity.name.function.call');
    expect('1minute', 'ute', 'variable.other');
    expect('1minValue', '1min', 'constant.numeric.duration');
    expect('let awaitable = 5', 'awaitable', 'variable.other');
    expect('let s = "await"', 'await', 'string.quoted.double');
    expect('let n = 1 // await', '// await', 'comment.line.double-slash');
    expect('"$n$n_3"', 'n_3', 'variable.other');
    expect('"$n"', '$', 'punctuation.section.interpolation.begin');
    expect('"price $"', '$', 'invalid.illegal.interpolation');
    expect('"😀${1@}"', '@', 'invalid.illegal.interpolation');
    expect('"\\$n"', '\\$', 'constant.character.escape');
    for (const source of ['"\\$name"', '"\\${name}"', 'b"$name"', '// $name']) {
        assert.ok(!tokenizer.tokenizeLine(source, INITIAL).tokens.some(
            t => t.scopes.includes('meta.interpolation.relang')), source);
    }
    const nested = fs.readFileSync(path.join(shared, 'test/interpolation.re'), 'utf8').trim();
    const closing = tokenizer.tokenizeLine(nested, INITIAL).tokens.filter(t =>
        t.scopes.includes('punctuation.section.interpolation.end.relang'));
    assert.deepEqual(closing.map(t => t.startIndex), [nested.lastIndexOf('}')]);
    expect('"${1"; let x = 1', 'let', 'keyword.declaration');
    for (const source of ['"missing', '"${1', '"${if true { 1', '"${1 // note']) {
        const open = tokenizer.tokenizeLine(source, INITIAL);
        const following = tokenizer.tokenizeLine('let x = 1', open.ruleStack);
        assert.ok(following.tokens.some(t => t.scopes.includes('keyword.declaration.relang')), source);
    }
    expect('"${1 // note }"; let x = 1', 'let', 'keyword.declaration');
    expect('"$as"', '$as', 'invalid.illegal.interpolation');
    expect('"$true"', '$true', 'invalid.illegal.interpolation');
    expect('"$true_value"', 'true_value', 'variable.other');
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
