/** 文件名：shelfSelection.test.cjs；模块：RN 书架；职责：执行真实页面回调，用合成书库拦截批量删除。 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const ts = require('typescript');
const slots = [];
let pos, effects, submitted, prompt, buttons;
const books = ['alpha', 'beta'].map((title, i) => ({
  id: ['A', 'B'][i], title, author: '', format: 'txt', tags: [], folderIds: [], opened: 0, progress: 0,
}));
const hooks = {
  createElement: (type, props, ...children) => ({type, props: props || {}, children}),
  createContext: () => ({}), useMemo: fn => fn(), useRef: current => ({current}),
  useEffect(fn, deps) {
    const i = pos++, prev = slots[i];
    if (!prev || !deps || deps.some((v,j) => prev[j] !== v)) effects.push(fn);
    slots[i] = deps;
  },
  useState(init) {
    const i = pos++;
    if (!(i in slots)) slots[i] = typeof init === 'function' ? init() : init;
    return [slots[i], val => { slots[i] = typeof val === 'function' ? val(slots[i]) : val; }];
  },
};
const stub = {
  'react': hooks,
  'react-native': {StyleSheet: {create: s => s}, TextInput: 'Input', Text: 'Text',
    Alert: {alert: (title, msg, opts) => {prompt = title; buttons = opts;}}},
  'theme': {useSettings: () => ({palette: {}}), FONTS: {}, SHADOW: {}, safeNativeCall: f => f()},
  'OpenLeafNativeModule': {shelfLayout: () => 'grid', deleteBooks: async ids => { submitted = ids; return 0; }},
  'Chrome': {useBackClose: () => {}, Button: 'Button'},
  'Icon': {}, 'BookCover': {},
};
function load(file) {
  const src = fs.readFileSync(require('node:path').join(__dirname, '../src', file), 'utf8');
  const js = ts.transpileModule(src, {fileName: file, compilerOptions: {
    target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.React, esModuleInterop: true
  }}).outputText;
  const out = {};
  new Function('require', 'exports', 'setTimeout', js)(name => stub[name.split('/').pop()], out, () => {});
  return out;
}
for (const file of ['shelfGrid','shelfFolders','native','library']) stub[file] = load(file + '.ts');
stub.library.useLibrary = () => ({library: {books, folders: []}, loading: false, reload: async () => {}});
const Shelf = load('screens/ShelfScreen.tsx').default;
function render() {
  effects = []; pos = 0;
  const nodes = [];
  function visit(n) {
    if (Array.isArray(n)) return n.forEach(visit);
    if (!n || !n.children) return;
    nodes.push(n);
    visit(n.children);
  }
  visit(Shelf());
  effects.forEach(fn => fn());
  return nodes;
}
const cards = ns => ns.filter(n => n.props.book && typeof n.props.onLong === 'function');
const query = q => render().find(n => n.type === 'Input').props.onChangeText(q);
// 重放“选 A → 搜到 B → 提交”的完整事件，确认对话框和原生桥不接收隐藏书籍。
test('切换搜索范围清除旧书，删除零本时不报成功', async () => {
  query('alpha');
  cards(render())[0].props.onLong(books[0]);
  assert.equal(cards(render())[0].props.selected.has('A'), true);
  query('beta');
  const after = render();
  assert.deepEqual(cards(after).map(n => n.props.book.id), ['B']);
  assert.equal(cards(after)[0].props.selected.size, 0);
  assert.ok(!after.some(n => n.props.label === '删除' && !n.props.disabled));
  assert.equal(submitted, undefined);
  cards(after)[0].props.onLong(books[1]);
  render().find(n => n.props.label === '删除').props.onPress();
  assert.ok(prompt.includes('1 本'));
  assert.equal(submitted, undefined);
  buttons.find(b => b.style === 'destructive').onPress();
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(submitted, ['B']);
  assert.ok(render().some(n => n.children.some(text => typeof text === 'string' && text.includes('0/1'))));
});
