const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const ts = require('typescript');

function loadResolver() {
  const file = path.resolve(__dirname, '../src/musicLocator.ts');
  const source = fs.readFileSync(file, 'utf8') + '\nmodule.exports = {resolveMusicLocatorState};';
  const js = ts.transpileModule(source, {
    compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020},
  }).outputText;
  const loaded = {exports: {}};
  new Function('module', 'exports', js)(loaded, loaded.exports);
  return loaded.exports.resolveMusicLocatorState;
}

test('locator preserves an already visible track row and exact URI identity', () => {
  const resolve = loadResolver();
  const state = {group: 'track', groupKey: null, query: 'edited'};
  const matches = [{uri: 'content://track?id=cue-1'}];
  const list = {matches, rows: matches};
  assert.equal(resolve(state, list, 'content://track?id=cue-1'), state);
  assert.deepEqual(
    resolve(state, list, 'content://track?id=cue-2'),
    {group: 'track', groupKey: null, query: ''},
    'CUE segments sharing one source file remain distinct by media URI',
  );
});

test('locator opens a track row from group summaries but preserves a matching search', () => {
  const resolve = loadResolver();
  const matches = [{uri: 'content://song/1'}];
  assert.deepEqual(
    resolve({group: 'artist', groupKey: null, query: 'OpenLeaf'}, {matches, rows: matches}, 'content://song/1'),
    {group: 'track', groupKey: null, query: 'OpenLeaf'},
  );
});

test('locator leaves a different album without losing a matching search and keeps the current album for its own tracks', () => {
  const resolve = loadResolver();
  const state = {group: 'album', groupKey: 'First', query: 'OpenLeaf'};
  const matches = [
    {uri: 'content://song/1', album: 'First', artist: 'OpenLeaf'},
    {uri: 'content://song/2', album: 'Second', artist: 'OpenLeaf'},
  ];
  const list = {matches, rows: matches.filter(t => t.album === state.groupKey)};
  assert.equal(resolve(state, list, 'content://song/1'), state);
  assert.deepEqual(resolve(state, list, 'content://song/2'), {group: 'track', groupKey: null, query: 'OpenLeaf'});
});

test('locator clears filters only when they hide the target row', () => {
  const resolve = loadResolver();
  const matches = [{uri: 'content://other'}];
  assert.deepEqual(
    resolve({group: 'album', groupKey: 'QA Album', query: 'missing'}, {matches, rows: matches}, 'content://cue/current'),
    {group: 'track', groupKey: null, query: ''},
  );
});
