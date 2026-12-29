import type {LibraryBook, LibraryFolder} from './specs/OpenLeafNativeModule';

/** 以 id 串联父子关系。同名来源独立，旧数据的孤儿或环也必须能从顶层进入。 */
export function indexFolders(folders: LibraryFolder[]) {
  const byId = new Map(folders.map(f => [f.id, f]));
  const settled = new Set<string>();
  for (const start of folders) {
    if (settled.has(start.id)) continue;
    const chain = new Set<string>();
    let node: LibraryFolder | undefined = start;
    while (node && !settled.has(node.id)) {
      chain.add(node.id);
      if (!node.parentId) break;
      if (chain.has(node.parentId) || !byId.has(node.parentId)) {
        byId.set(node.id, {...node, parentId: null});
        break;
      }
      node = byId.get(node.parentId);
    }
    chain.forEach(id => settled.add(id));
  }

  const children = new Map<string | null, LibraryFolder[]>();
  for (const folder of byId.values()) {
    const parent = folder.parentId || null;
    const siblings = children.get(parent) ?? [];
    siblings.push(folder);
    children.set(parent, siblings);
  }
  function ancestors(folder: LibraryFolder) {
    const parts: LibraryFolder[] = [];
    let current = byId.get(folder.id);
    while (current) {
      parts.push(current);
      current = current.parentId ? byId.get(current.parentId) : undefined;
    }
    return parts.reverse();
  }
  function displayName(folder: LibraryFolder) {
    const siblings = children.get(folder.parentId || null) ?? [];
    const matches = siblings.filter(sibling => sibling.name === folder.name);
    if (matches.length < 2) return folder.name;
    return `${folder.name}（${matches.findIndex(sibling => sibling.id === folder.id) + 1}/${matches.length}）`;
  }
  function path(folder: LibraryFolder) {
    return ancestors(folder).map(part => part.name).join(' / ');
  }
  function displayPath(folder: LibraryFolder) {
    return ancestors(folder).map(displayName).join(' / ');
  }
  function parentPath(folder: LibraryFolder) {
    const parent = folder.parentId ? byId.get(folder.parentId) : undefined;
    return parent ? displayPath(parent) : '';
  }
  return {byId, children, path, displayName, displayPath, parentPath};
}

/** 每个可见文件夹只保留四张封面，计数含后代；同一本在同一分支有多处归档只计一次。 */
export function folderCards(index: ReturnType<typeof indexFolders>, parent: string | null, books: LibraryBook[]) {
  const folders = index.children.get(parent) ?? [];
  const cards = folders.map(folder => {
    return {
      folder,
      count: 0,
      preview: [] as LibraryBook[],
      displayName: index.displayName(folder),
      location: index.parentPath(folder),
    };
  });
  if (!cards.length) return cards;
  const branch = new Map<string, typeof cards[number]>();
  for (const card of cards) {
    const queue = [card.folder];
    for (let i = 0; i < queue.length; i++) {
      const id = queue[i].id;
      branch.set(id, card);
      index.children.get(id)?.forEach(child => queue.push(child));
    }
  }
  for (const book of books) {
    const seen = new Set<string>();
    for (const id of book.folderIds || []) {
      const card = branch.get(id);
      if (!card || seen.has(card.folder.id)) continue;
      seen.add(card.folder.id);
      card.count++;
      if (card.preview.length < 4) card.preview.push(book);
    }
  }
  return cards;
}
