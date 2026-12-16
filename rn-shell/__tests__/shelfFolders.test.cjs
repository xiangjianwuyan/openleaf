const test = require('node:test');
const assert = require('node:assert/strict');
const ts = require('typescript');
const src = require('node:fs').readFileSync(require.resolve('../src/shelfFolders.ts'), 'utf8');
const folders = {};
new Function('exports', ts.transpileModule(src, {
  compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020},
}).outputText)(folders);
const {folderCards, indexFolders} = folders;

const book = (id, folderIds) => ({
  id,
  title: id,
  author: '',
  format: 'txt',
  progress: 0,
  coverPath: '',
  favorite: false,
  added: 0,
  opened: 0,
  tags: [],
  folderIds,
});

test('folder cards keep same-name folders distinct and identify each sibling', () => {
  const index = indexFolders([
    {id: 'a', parentId: null, name: '同名目录', bookCount: 0},
    {id: 'b', parentId: null, name: '同名目录', bookCount: 0},
    {id: 'a-child', parentId: 'a', name: '子目录', bookCount: 0},
    {id: 'b-child', parentId: 'b', name: '子目录', bookCount: 0},
  ]);

  const roots = folderCards(index, null, []);
  assert.deepEqual(roots.map(card => card.displayName), ['同名目录（1/2）', '同名目录（2/2）']);
  assert.deepEqual(roots.map(card => card.folder.id), ['a', 'b']);

  const children = folderCards(index, 'b', []);
  assert.equal(children.length, 1);
  assert.equal(children[0].displayName, '子目录');
  assert.equal(children[0].location, '同名目录（2/2）');
  assert.equal(index.displayPath(index.byId.get('b-child')), '同名目录（2/2） / 子目录');
});

test('nested folders remain navigable and recursive previews count a book once', () => {
  const index = indexFolders([
    {id: 'root', parentId: null, name: '书库', bookCount: 0},
    {id: 'child', parentId: 'root', name: '漫画', bookCount: 0},
    {id: 'grandchild', parentId: 'child', name: '同人', bookCount: 0},
  ]);
  const entry = book('book-1', ['child', 'grandchild']);

  assert.deepEqual(folderCards(index, null, [entry]).map(card => card.folder.id), ['root']);
  const child = folderCards(index, 'root', [entry])[0];
  assert.equal(child.folder.id, 'child');
  assert.equal(child.location, '书库');
  assert.equal(child.count, 1);

  const grandchild = folderCards(index, 'child', [entry])[0];
  assert.equal(grandchild.folder.id, 'grandchild');
  assert.equal(grandchild.location, '书库 / 漫画');
  assert.equal(grandchild.count, 1);
});
