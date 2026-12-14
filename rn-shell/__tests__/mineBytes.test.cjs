const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const ts = require('typescript');

function loadSizeFormatters() {
  const file = path.resolve(__dirname, '../src/screens/MineScreen.tsx');
  const text = fs.readFileSync(file, 'utf8');
  const start = text.indexOf('function splitBytes(');
  const end = text.indexOf('\nexport default function MineScreen', start);
  assert.ok(start >= 0 && end > start, 'size formatter functions should remain together before MineScreen');
  const source = `${text.slice(start, end)}\nmodule.exports = {formatBytes, splitBytes};`;
  const js = ts.transpileModule(source, {
    compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020},
  }).outputText;
  const loaded = {exports: {}};
  new Function('module', 'exports', js)(loaded, loaded.exports);
  return loaded.exports;
}

test('storage byte formatting preserves small nonzero sizes and unit boundaries', () => {
  const {formatBytes, splitBytes} = loadSizeFormatters();
  assert.deepEqual(splitBytes(0), ['0', 'B']);
  assert.equal(formatBytes(414), '414 B');
  assert.equal(formatBytes(1023), '1023 B');
  assert.equal(formatBytes(1024), '1.0 KB');
  assert.equal(formatBytes(1024 * 1024 - 1), '1.0 MB');
  assert.equal(formatBytes(1024 * 1024), '1.0 MB');
  assert.equal(formatBytes(1024 * 1024 * 1024 - 1), '1.0 GB');
  assert.equal(formatBytes(1024 * 1024 * 1024), '1.0 GB');
});

test('storage byte formatting labels unavailable or invalid values safely', () => {
  const {formatBytes, splitBytes} = loadSizeFormatters();
  for (const value of [undefined, -1, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert.equal(formatBytes(value), '—');
    assert.deepEqual(splitBytes(value), ['—', '']);
  }
});
