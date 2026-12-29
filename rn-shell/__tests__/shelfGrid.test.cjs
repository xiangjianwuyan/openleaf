const test = require('node:test');
const assert = require('node:assert/strict');
const ts = require('typescript');
const src = require('node:fs').readFileSync(require.resolve('../src/shelfGrid.ts'), 'utf8');
const grid = {};
new Function('exports', ts.transpileModule(src, {compilerOptions: {module: ts.ModuleKind.CommonJS}}).outputText)(grid);
const {shelfColumns} = grid;

test('layout retains density even in list view', () => {
  for (const view of ['grid','list']) for (const compact of [true,false]) {
    assert.deepEqual(grid.shelfLayout(grid.layoutKey(view,compact)),{view,compact});
  }
  assert.deepEqual(grid.shelfLayout('unknown'),{view:'grid',compact:false});
});
test('a burst of stale scroll events advances one batch only', () => {
  let shown = 24;
  for (let i=0;i<10;i++) shown = grid.nextPage(shown,24,56,24);
  assert.equal(shown,48);
  assert.equal(grid.nextPage(48,48,56,24),56);
  assert.equal(grid.nextPage(56,56,56,24),56);
  assert.equal(grid.nextPage(24,48,100,24),24);
});

test('shelf: narrow screens, phone, portrait and landscape', () => {
  for (const [width, normal, dense] of [[320,2,3],[360,3,4],[617,5,7],[1097,9,12]]) {
    assert.equal(shelfColumns(width,false), normal);
    assert.equal(shelfColumns(width,true), dense);
  }
});
test('shelf: reserve both margins at the exact wrap threshold', () => {
  for (const compact of [false,true]) {
    for (const width of [0,-1,NaN,Infinity]) assert.equal(shelfColumns(width,compact),3);
    assert.equal(shelfColumns(10,compact),1);
    const threshold = 22 + (compact ? 84 : 112)*4;
    assert.equal(shelfColumns(threshold-0.01,compact),3);
    assert.equal(shelfColumns(threshold,compact),4);
  }
});
