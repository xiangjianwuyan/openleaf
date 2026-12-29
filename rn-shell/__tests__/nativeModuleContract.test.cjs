const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const ts = require('typescript');

const read = file => fs.readFileSync(path.resolve(__dirname, '../..', file), 'utf8');
const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
const spec = ts.createSourceFile('OpenLeafNativeModule.ts', read('rn-shell/src/specs/OpenLeafNativeModule.ts'), ts.ScriptTarget.Latest, true);
const methods = spec.statements.find(node => ts.isInterfaceDeclaration(node) && node.name.text === 'Spec').members;

// Inspect the declared @ReactMethod signatures, including Kotlin's implicit Unit.
const declaration = /^\s*@ReactMethod(?:\(isBlockingSynchronousMethod\s*=\s*(true|false)\))?\s+fun\s+(\w+)\(([^)]*)\)\s*(?::\s*(\w+))?\s*[={]/gm;
const native = [...bridge.matchAll(declaration)].map(([, sync, name, params, result]) => ({
  name, sync: sync === 'true', result: result || 'Unit',
  params: params.split(',').filter(p => p.trim()).map(p => p.split(':')[1].trim()),
}));

test('Android interop can register all exported methods and preserve synchronous commands', () => {
  assert.equal(native.length, bridge.match(/^\s*@ReactMethod\b/gm).length, 'unparsed @ReactMethod');
  assert.equal(new Set(native.map(m => m.name)).size, native.length, 'duplicate native export');
  assert.deepEqual(native.filter(m => m.sync === (m.result === 'Unit')).map(m => m.name), [], 'invalid sync/return type');
  for (const m of native) {
    if (m.params.includes('Promise')) {
      assert.equal(m.params.indexOf('Promise'), m.params.length - 1, m.name);
      assert.equal(m.sync, false, m.name);
    }
  }
  for (const command of ['setSettings', 'openReader', 'openNative', 'ttsCommand', 'setTtsSpeed', 'setTtsSleep', 'playBookTts', 'playLocalMusic']) {
    assert.equal(native.find(m => m.name === command)?.sync, true, command);
  }
});

test('TS Spec exports exactly the Android methods, with no synthetic event methods', () => {
  assert.deepEqual(methods.map(m => m.name.text).sort(), native.map(m => m.name).sort());
});

// The interop layer accepts undefined for a nullable reference, but rejects an omitted argument.
test('JS arguments have fixed arity and match the native types, Promise and synchronous returns', () => {
  const shapes = {String: 'string', Int: 'number', Double: 'number', Boolean: 'boolean',
    ReadableMap: 'object', ReadableArray: 'array', WritableMap: 'object', Unit: 'void'};
  function jsShape(type) {
    if (ts.isArrayTypeNode(type)) return 'array';
    if (ts.isTypeLiteralNode(type)) return 'object';
    if (ts.isTypeReferenceNode(type)) {
      const name = type.typeName.getText();
      if (name === 'Promise') return 'Promise';
      if (name === 'Partial') return 'object';
      const alias = spec.statements.find(node => ts.isTypeAliasDeclaration(node) && node.name.text === name);
      if (alias) return jsShape(alias.type);
    }
    if (ts.isUnionTypeNode(type) && type.types.every(t => ts.isLiteralTypeNode(t) && ts.isStringLiteral(t.literal))) return 'string';
    return type.getText();
  }
  for (const m of native) {
    const method = methods.find(n => n.name.text === m.name);
    assert.ok(method, m.name);
    const promise = m.params.at(-1) === 'Promise';
    const params = promise ? m.params.slice(0, -1) : m.params;
    assert.equal(method.parameters.length, params.length, m.name);
    method.parameters.forEach((arg, i) => {
      const label = `${m.name}.${arg.name.getText()}`;
      assert.ok(!arg.questionToken && !arg.dotDotDotToken, `${label} must occupy a JS argument slot`);
      const nullable = params[i].endsWith('?');
      const types = ts.isUnionTypeNode(arg.type) ? arg.type.types : [arg.type];
      for (const type of types) {
        if (nullable && ['undefined', 'null'].includes(type.getText())) continue;
        assert.equal(jsShape(type), shapes[params[i].replace(/\?$/, '')], label);
      }
    });
    assert.equal(jsShape(method.type), promise ? 'Promise' : shapes[m.result], m.name);
  }
});
