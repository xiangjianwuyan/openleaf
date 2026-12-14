const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '../..');
const exploreLogicPath = path.join(root, 'rn-shell/src/exploreLogic.ts');
const exploreScreenPath = path.join(root, 'rn-shell/src/screens/ExploreScreen.tsx');

// Load pure TS helper by stripping light TS annotations via ts.transpileModule if available,
// or evaluating clean compiled output via TypeScript installed in devDependencies.
const ts = require('typescript');
function loadExploreLogic() {
  const src = fs.readFileSync(exploreLogicPath, 'utf8');
  const transpiled = ts.transpileModule(src, {
    compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020},
  }).outputText;
  const mod = {exports: {}};
  const fn = new Function('exports', 'require', 'module', transpiled);
  fn(mod.exports, require, mod);
  return mod.exports;
}

const logic = loadExploreLogic();

test('sourceMonogram extracts 2-letter ASCII initials or 1st CJK glyph', () => {
  assert.equal(logic.sourceMonogram('E-Hentai'), 'EH');
  assert.equal(logic.sourceMonogram('Pixiv Feed'), 'PF');
  assert.equal(logic.sourceMonogram('Bika'), 'BI');
  assert.equal(logic.sourceMonogram('起点中文'), '起');
  assert.equal(logic.sourceMonogram('   '), '源');
});

test('sourceBadgeTone is deterministic and returns valid hex colors', () => {
  const a = logic.sourceBadgeTone('src-1');
  const b = logic.sourceBadgeTone('src-1');
  assert.deepEqual(a, b);
  assert.match(a.bg, /^#[0-9A-F]{6}$/i);
  assert.equal(a.fg, '#FFFFFF');
});

test('parseDirectUrl detects valid http/https links and rejects normal queries', () => {
  assert.equal(logic.parseDirectUrl('https://example.org/book/123'), 'https://example.org/book/123');
  assert.equal(logic.parseDirectUrl('  http://demo.local/a?b=1  '), 'http://demo.local/a?b=1');
  assert.equal(logic.parseDirectUrl('三体 刘慈欣'), null);
  assert.equal(logic.parseDirectUrl('https://example.org with space'), null);
  assert.equal(logic.parseDirectUrl('ftp://example.org/file'), null);
  assert.equal(logic.parseDirectUrl(''), null);
});

test('channel cover aspect ratio and grid columns follow content-first layout rules', () => {
  assert.equal(logic.aspectForChannel('BOOK'), 0.7);
  assert.equal(logic.aspectForChannel('COMIC'), 0.7);
  assert.equal(logic.aspectForChannel('AUDIO'), 1);
  assert.equal(logic.aspectForChannel('VIDEO'), 16 / 9);
  assert.equal(logic.gridColumnsForChannel('VIDEO'), 2);
  assert.equal(logic.gridColumnsForChannel('BOOK'), 3);
  assert.equal(logic.gridColumnsForChannel('COMIC'), 3);
});

test('buildSearchSummary formats scope and channel cleanly', () => {
  assert.equal(logic.buildSearchSummary('全部', '图书'), '聚合搜索：全部、图书');
  assert.equal(logic.buildSearchSummary('', ''), '聚合搜索：全部来源、全部类型');
});

test('dedupeByKey removes duplicate items by id or title case-insensitively', () => {
  const out = logic.dedupeByKey([
    {id: 'A1', title: 'Alpha'},
    {id: 'a1', title: 'Alpha dup'},
    {id: '', title: 'Beta'},
    {id: '', title: 'beta'},
    {id: 'C3', title: 'Gamma'},
  ]);
  assert.equal(out.length, 3);
  assert.deepEqual(out.map(x => x.title), ['Alpha', 'Beta', 'Gamma']);
});

test('ExploreScreen implements Hentai-Park inspired UI structure and controls', () => {
  const code = fs.readFileSync(exploreScreenPath, 'utf8');
  assert.match(code, /来源范围/);
  assert.match(code, /媒体类型/);
  assert.match(code, /全部频道/);
  assert.match(code, /进入域/);
  assert.match(code, /SiteMark/);
  assert.match(code, /CoverGridCard/);
  assert.match(code, /EyeOff/);
  assert.match(code, /parseDirectUrl/);
});

// Execute the production request handler with a controllable native bridge.
function requests() {
  const code = fs.readFileSync(exploreScreenPath, 'utf8');
  const start = code.indexOf('const run = (text: string, ids: string[]');
  const end = code.indexOf('const changeQuery', start);
  assert.ok(start >= 0 && end > start);
  const js = ts.transpileModule(code.slice(start, end), {compilerOptions: {target: ts.ScriptTarget.ES2020}}).outputText;
  const calls = [];
  let sections = [];
  const bridge = {searchExploreSource: (id, text) => new Promise((resolve, reject) => calls.push({id, text, resolve, reject}))};
  const run = new Function('OpenLeafNativeModule', 'sourceOf', 'generation', 'setError', 'setSections', 'errorText', 'dedupeByKey', 'setFilterId', js + '\nreturn run;')(
    bridge, id => ({name: id}), {current: 0}, () => {}, update => { sections = update(sections); }, e => e.message, logic.dedupeByKey, () => {});
  return {run, calls, read: () => sections};
}

test('aggregate results appear independently and only the failed source retries', async () => {
  const {run, calls, read} = requests();
  run('first', ['a', 'b']);
  calls[1].resolve([{title: 'fast'}]);
  await Promise.resolve();
  assert.equal(read()[0].pending, true);
  assert.equal(read()[1].items[0].title, 'fast');
  calls[0].reject(new Error('offline'));
  await Promise.resolve();
  assert.equal(read()[0].failure, 'offline');
  run('first', ['a'], true);
  assert.deepEqual(calls.map(c => c.id), ['a', 'b', 'a']);
  calls[2].resolve([]);
  await Promise.resolve();
  assert.deepEqual(read()[0], {id: 'a', items: [], pending: false, failure: ''});
  assert.equal(read()[1].items[0].title, 'fast');
});

test('late response cannot overwrite newer results for the same source', async () => {
  const {run, calls, read} = requests();
  run('old', ['a']);
  run('new', ['a']);
  calls[1].resolve([{title: 'new'}]);
  calls[0].resolve([{title: 'old'}]);
  await Promise.resolve();
  assert.equal(read()[0].items[0].title, 'new');
});

test('local result filters preserve equal IDs across sources without new searches', async () => {
  const {run, calls, read} = requests();
  run('shared', ['a', 'b']);
  calls[0].resolve([{id:'7',title:'Z'}, {id:'7',title:'duplicate'}]);
  calls[1].resolve([{id:'7',title:'A'}]);
  await Promise.resolve();
  const code = fs.readFileSync(exploreScreenPath, 'utf8');
  const start = code.indexOf('const rows = useMemo(');
  const end = code.indexOf('const [error,', start);
  const rows = new Function('sections','filterId','sort','useMemo', code.slice(start,end) + 'return rows;');
  const visible = (filter, sort) => rows(read(),filter,sort,fn => fn()).map(r => r.title);
  assert.deepEqual(visible('','az'), ['A','Z']);
  assert.deepEqual(visible('a'), ['Z']);
  assert.deepEqual(visible('b'), ['A']);
  assert.deepEqual(visible(''), ['Z','A']);
  assert.equal(calls.length, 2);
});

test('reading duration uses seconds, minutes, hours and handles missing data', () => {
  const code = fs.readFileSync(path.join(root,'rn-shell/src/screens/MineScreen.tsx'),'utf8');
  const src = code.slice(code.indexOf('function readingTime('),code.indexOf('export default function MineScreen'));
  const format = new Function(ts.transpileModule(src, {compilerOptions:{target:ts.ScriptTarget.ES2020}}).outputText + 'return readingTime;')();
  for (const n of [undefined, -1, NaN, Infinity]) assert.deepEqual(format(n), ['—','']);
  for (const [n,value,unit] of [[0,'0','秒'],[59,'59','秒'],[60,'1','分钟'],[3599,'59','分钟'],[3600,'1.0','小时'],[5400,'1.5','小时']]) assert.deepEqual(format(n), [value,unit]);
});
