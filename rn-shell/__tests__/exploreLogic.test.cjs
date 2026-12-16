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

test('dedupeByKey preserves source ID case and folds only fallback titles', () => {
  const out = logic.dedupeByKey([
    {id: 'A1', title: 'Alpha'},
    {id: 'a1', title: 'Second'},
    {id: 'A1', title: 'Alpha dup'},
    {id: 'beta', title: 'Real ID'},
    {id: '', title: 'Beta'},
    {id: '', title: 'beta'},
    {id: 'C3', title: 'Gamma'},
  ]);
  assert.deepEqual(out.map(x => x.title), ['Alpha', 'Second', 'Real ID', 'Beta', 'Gamma']);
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

// Control completion order while executing the search controller used by the overlay.
function requests() {
  const calls = [], cancelled = [];
  let sections = [];
  const search = logic.createExploreSearch(
    (id, text, page, requestId) => new Promise((resolve, reject) => calls.push({id, text, page, requestId, resolve, reject})),
    id => cancelled.push(id), next => { sections = next; });
  function run(text, ids) {
    search.start(text, ids.map(id => ({id, name: id, engine:'json'})));
  }
  return {run, calls, cancelled, ...search, read: () => sections};
}
const result = (items = [], page = 1, next = 'no') => ({items, page, next});
const tick = () => new Promise(resolve => setImmediate(resolve));

test('aggregate results appear independently and only the failed source retries', async () => {
  const {run, calls, read, page} = requests();
  run('first', ['a', 'b']);
  calls[1].resolve(result([{title: 'fast'}]));
  await Promise.resolve();
  assert.equal(read()[0].pending, true);
  assert.equal(read()[1].items[0].title, 'fast');
  calls[0].reject(new Error('offline'));
  await Promise.resolve();
  assert.equal(read()[0].failure, 'offline');
  page(read()[0], 1);
  assert.deepEqual(calls.map(c => c.id), ['a', 'b', 'a']);
  calls[2].resolve(result([]));
  await Promise.resolve();
  assert.equal(read()[0].failure, '');
  assert.equal(read()[0].page, 1);
  assert.equal(read()[0].pending, false);
  assert.equal(read()[1].items[0].title, 'fast');
});

test('late response cannot overwrite newer results for the same source', async () => {
  const {run, calls, read} = requests();
  run('old', ['a']);
  run('new', ['a']);
  calls[1].resolve(result([{title: 'new'}]));
  calls[0].resolve(result([{title: 'old'}]));
  await Promise.resolve();
  assert.equal(read()[0].items[0].title, 'new');
});

test('local result filters preserve equal IDs across sources without new searches', async () => {
  const {run, calls, read} = requests();
  run('shared', ['a', 'b']);
  calls[0].resolve(result([{id:'7',title:'Z'}, {id:'7',title:'duplicate'}]));
  calls[1].resolve(result([{id:'7',title:'A'}]));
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

test('same title retains selected media source and item', () => {
  const src = fs.readFileSync(exploreScreenPath, 'utf8');
  const begin = src.indexOf('const openItem =');
  const end = src.indexOf('const recordSearch =', begin);
  assert.ok(begin >= 0 && end > begin);
  const body = ts.transpileModule(src.slice(begin, end), {
    compilerOptions: {target: ts.ScriptTarget.ES2020}
  }).outputText;
  for (const [channel, kind] of [['AUDIO','music'], ['VIDEO','video']]) {
    const calls = [];
    const open = new Function('channel', 'openNativeScreen', 'setDetail',
      body + '\nreturn openItem;')(channel, (...args) => calls.push(args), assert.fail);
    for (const [sourceId, id] of [['A','a/1'], ['B','b/7'], ['A','7'], ['B','7']]) {
      open({engine:'json', sourceId, id, title:'归途'});
      assert.deepEqual(calls.shift(), ['mediaSources',
        {action:'openItem', kind, sourceId, itemId:id, title:'归途'}]);
    }
    assert.equal(calls.length, 0);
  }
});
test('one shared limit, stale queued searches never start', async () => {
  const {run, calls, read} = requests();
  run('旧', ['A','B','C','D','E','F','G']);
  assert.equal(calls.length, 2);
  assert.equal(read().filter(s => s.queued).length, 5);
  run('新', ['H']);
  assert.equal(calls.length, 2);
  calls[1].resolve({items:[],page:1,next:'no'});
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(calls.map(c => c.id), ['A','B','H']);
  for (const c of [calls[0], calls[2]]) c.resolve({items:[],page:1,next:'no'});
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(calls.length, 3);
  assert.deepEqual(read().map(s => s.id), ['H']);
});

test('page failure preserves both sources, retries B page 2 only, and returns to page 1', async () => {
  const {run, page, calls, read} = requests();
  run('归途', ['A', 'B']);
  const first = result([{id: '7', title: '归途'}], 1, 'yes');
  for (const c of calls) c.resolve(first);
  await tick();
  const [a, b] = read();
  page(b, 2);
  page(b, 2);
  assert.equal(calls.length, 3);
  calls[2].reject(new Error('offline'));
  await tick();
  assert.equal(read()[0], a);
  assert.equal(read()[1].failure, 'offline');
  assert.deepEqual(read().map(s => [s.page, s.items[0].id]), [[1,'7'],[1,'7']]);
  page(read()[1], read()[1].requestedPage);
  calls[3].resolve(result([{id:'b/8',title:'续'}], 2));
  await tick();
  assert.deepEqual(read().map(s => [s.page, s.items[0].sourceId, s.items[0].id]), [[1,'A','7'],[2,'B','b/8']]);
  page(read()[1], 3);
  page(read()[1], 1);
  calls[4].resolve(first);
  await tick();
  assert.equal(read()[1].page, 1);
  assert.deepEqual(calls.map(c => [c.id,c.page]), [['A',1],['B',1],['B',2],['B',2],['B',1]]);
});

test('search keeps distinct case-sensitive IDs and probes the full previous page', async () => {
  for (const [ids, expectedPage] of [[['a'], 2], [['A', 'a'], 1], [[], 1]]) {
    const {run, page, calls, read} = requests();
    run('case', ['B']);
    calls[0].resolve(result([{id:'a', title:'same'}, {id:'A', title:'same'}, {id:'a', title:'copy'}], 1, 'unknown'));
    await tick();
    assert.deepEqual(read()[0].items.map(item => item.id), ['a', 'A']);
    page(read()[0], 2);
    calls[1].resolve(result(ids.map(id => ({id, title:'second'})), 2, 'unknown'));
    await tick();
    assert.equal(read()[0].page, expectedPage);
    assert.equal(read()[0].exhausted, expectedPage === 1);
  }
});

test('unknown pages stop on empty or reordered duplicates but preserve raw ID case', async () => {
  for (const ids of [[], ['b','a','b'], ['b','A']]) {
    const {run, page, calls, read} = requests();
    run('unknown', ['B']);
    calls[0].resolve(result([{id:'a',title:'1'}, {id:'b',title:'2'}], 1, 'unknown'));
    await tick();
    page(read()[0], 2);
    calls[1].resolve(result(ids.map(id => ({id, title:'new'})), 2, 'unknown'));
    await tick();
    const changed = ids.includes('A');
    assert.equal(read()[0].page, changed ? 2 : 1);
    assert.equal(read()[0].next, changed ? 'unknown' : 'no');
    assert.equal(read()[0].exhausted, !changed);
    assert.deepEqual(read()[0].items.map(x => x.id), changed ? ids : ['a', 'b']);
  }
});

test('known empty intermediate pages continue and mismatched responses do not advance', async () => {
  const {run, page, calls, read} = requests();
  run('multi', ['B']);
  calls[0].resolve(result([], 1, 'yes'));
  await tick();
  page(read()[0], 2);
  calls[1].resolve(result([], 2, 'yes'));
  await tick();
  page(read()[0], 3);
  calls[2].resolve(result([{id:'unexpected'}], 1));
  await tick();
  assert.match(read()[0].failure, /页码/);
  assert.equal(read()[0].page, 2);
  assert.equal(read()[0].requestedPage, 3);
});

test('seven sources, pagination and retry share two slots, busy, timeout, failure and empty stay distinct', async () => {
  const {run, page, calls, read} = requests();
  run('slow', [...'ABCDEFG']);
  calls[0].resolve(result([{id:'1'}], 1, 'yes'));
  calls[1].reject(Object.assign(new Error('rejected'), {code:'EXPLORE_BUSY'}));
  await tick();
  assert.match(read()[1].failure, /本机任务较多/);
  page(read()[0], 2);
  page(read()[1], 1);
  assert.equal(calls.length, 4);
  calls[2].reject(new Error('来源操作超时，请重试或切换来源'));
  calls[3].reject(new Error('HTTP 503'));
  await tick();
  assert.match(read()[2].failure, /超时/);
  assert.match(read()[3].failure, /503/);
  for (let i = 4; i < 9; i++) {
    assert.equal(calls.length, Math.min(9, i+2));
    calls[i].resolve(result([], calls[i].page));
    await tick();
  }
  assert.equal(read()[4].failure, '');
  assert.equal(read()[4].items.length, 0);
  assert.equal(read().some(s => s.pending), false);
  assert.deepEqual(calls.map(c => c.id), [...'ABCDEFGAB']);
});

test('scope change and dismissal cancel only running searches, queued items never start', async () => {
  const {run, cancel, calls, cancelled, read} = requests();
  run('same', ['A','B','C']);
  run('same', ['D']);
  assert.deepEqual(cancelled, calls.map(c => c.requestId));
  calls[1].reject(new Error('cancelled'));
  await tick();
  assert.deepEqual(calls.map(c => c.id), ['A','B','D']);
  assert.equal(new Set(calls.map(c => c.requestId)).size, 3);
  cancel();
  const snapshot = read();
  assert.ok(cancelled.includes(calls[2].requestId));
  calls[2].resolve(result([{id:'late'}]));
  calls[0].resolve(result([{id:'stale'}]));
  await tick();
  assert.equal(read(), snapshot);
});
