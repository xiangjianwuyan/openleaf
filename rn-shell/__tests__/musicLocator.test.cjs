const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const ts = require('typescript');
const source = fs.readFileSync(require.resolve('../src/musicLocator.ts'), 'utf8');
const locator = {};
new Function('exports', ts.transpileModule(source, {
  compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020},
}).outputText)(locator);
const {musicLibraryView, resolveMusicLocatorState} = locator;

const wav = 'content://music/document/primary%3ADownload%2FOpenLeafCueQA%2FAlbum.wav';
const one = {uri: `${wav}#cue=1&start=0&end=2000`, title: 'CueEditedOne', artist: 'QA Artist', album: 'Album B'};
const two = {uri: `${wav}#cue=2&start=2000&end=4000`, title: 'QA Track Two', artist: 'QA Artist', album: 'Album A'};
const tracks = [one, two];
function locate(state, target) {
  const {matches} = musicLibraryView(tracks, state);
  const next = resolveMusicLocatorState(state, matches, target.uri);
  assert.ok(musicLibraryView(tracks, next).rows.includes(target));
  return next;
}

test('locator keeps visible track and drilled group rows in place', () => {
  for (const [group, groupKey] of [['track', null], ['album', 'Album B'], ['folder', 'OpenLeafCueQA'], ['artist', 'QA Artist']]) {
    const state = {group, groupKey, query: 'edited'};
    assert.equal(locate(state, one), state);
  }
});

test('locator opens rows from summaries without changing a matching query', () => {
  for (const group of ['artist', 'album', 'folder']) {
    const query = '  OpenLeafCUEqa  ';
    assert.deepEqual(locate({group, groupKey: null, query}, two), {group: 'track', groupKey: null, query});
  }
});

test('locator preserves a matching search when another album hides the target', () => {
  const state = {group: 'album', groupKey: 'Album B', query: 'QA Artist'};
  assert.deepEqual(musicLibraryView(tracks, state).rows, [one]);
  assert.deepEqual(locate(state, two), {group: 'track', groupKey: null, query: 'QA Artist'});
});

test('locator clears a mismatching search even for CUE segments of the same WAV', () => {
  const state = {group: 'artist', groupKey: 'QA Artist', query: 'one'};
  assert.deepEqual(locate(state, two), {group: 'track', groupKey: null, query: ''});
});

test('group summaries only count matches and remove groups without matches', () => {
  for (const [group, name] of [['album', 'Album A'], ['artist', 'QA Artist'], ['folder', 'OpenLeafCueQA']]) {
    const state = {group, groupKey: null, query: 'Two'};
    const view = musicLibraryView(tracks, state);
    assert.deepEqual(view.groupOptions, [[name, 1]]);
    assert.deepEqual(musicLibraryView(tracks, {...state, groupKey: name}).rows, [two]);
    const empty = musicLibraryView(tracks, {...state, query: 'missing'});
    assert.deepEqual(empty.groupOptions, []);
    assert.deepEqual(empty.rows, []);
  }
});
