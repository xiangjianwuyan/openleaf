import {gridInset, layoutKey, nextPage, shelfColumns, shelfLayout} from '../shelfGrid';
import {folderCards, indexFolders} from '../shelfFolders';
import React, {useEffect, useMemo, useRef, useState} from 'react';
import {ActivityIndicator, Alert, Pressable, ScrollView, StyleSheet, Text, TextInput, View} from 'react-native';
import {
  ActionRow,
  Button,
  CapabilityNote,
  Chip,
  Group,
  Notice,
  PageHeader,
  ProgressBar,
  Segmented,
  Sheet,
  useBackClose,
} from '../components/Chrome';
import Icon, {type IconName} from '../components/Icon';
import BookCover, {type CoverSize} from '../components/BookCover';
import OpenLeafNativeModule, {type LibraryBook, type LibraryFolder} from '../specs/OpenLeafNativeModule';
import {FONTS, SHADOW, safeNativeCall, useSettings} from '../theme';
import {FORMAT_CAPABILITIES, FORMAT_COLORS, FORMAT_LABEL, formatKey, openNativeScreen, type FormatKey} from '../native';
import {relativeTime, SORT_LABELS, sortBooks, useLibrary, type SortKey, readStatus} from '../library';

type Status = 'all' | 'reading' | 'unread' | 'done';
type Tab = 'all' | 'folders' | 'favorites';
/** 文件夹视图内的当前目录：文件夹 id，或「未分类」。 */
const UNFILED = '__unfiled__';
/**
 * 书架每次只挂载一页卡片：上千本书一次性建树会让 JS 线程卡住数秒，
 * 表现为「正在读取书库」迟迟不消失。滚动接近底部时再追加下一页。
 */
const PAGE_SIZE = 24;
const STATUS_LABELS: Record<Status, string> = {all: '全部', reading: '在读', unread: '未读', done: '读完'};
const TAB_LABELS: Record<Tab, string> = {all: '全部', folders: '文件夹', favorites: '珍藏'};

const statusOf = (b: LibraryBook): Status => readStatus(b);
const pct = (v: number) => `${Math.round((v || 0) * 100)}%`;

export default function ShelfScreen(): React.JSX.Element {
  const {palette: p} = useSettings();
  const {library, loading, error, reload} = useLibrary();
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState<Status>('all');
  const [tab, setTab] = useState<Tab>('all');
  const [folderId, setFolderId] = useState<string | null>(null);
  const [fmt, setFmt] = useState<FormatKey | 'ALL'>('ALL');
  const [tag, setTag] = useState<string | null>(null);
  const [sort, setSort] = useState<SortKey>('lastRead');
  const [{view, compact}, setLayout] = useState(() => shelfLayout(safeNativeCall(() => OpenLeafNativeModule.shelfLayout(), 'grid')));
  const changeLayout = (mode: 'grid' | 'list', dense: boolean) => {
    setLayout({view: mode, compact: dense});
    const saved = safeNativeCall(() => {
      OpenLeafNativeModule.saveShelfLayout(layoutKey(mode, dense));
      return true;
    }, false);
    if (!saved) Alert.alert('布局已切换', '当前版本无法保存书库布局，重启后将恢复默认设置。');
  };
  const toggleView = () => changeLayout(view === 'grid' ? 'list' : 'grid', compact);
  const [shelfWidth, setShelfWidth] = useState(0);
  const columns = shelfColumns(shelfWidth, compact);
  const [opsOpen, setOpsOpen] = useState(false);
  const [fmtOpen, setFmtOpen] = useState(false);
  const [detailId, setDetailId] = useState<string | null>(null);
  const [selectMode, setSelectMode] = useState(false);
  const [picked, setSelected] = useState<Set<string>>(new Set());
  const [folderSheet, setFolderSheet] = useState(false);
  const [importMenuOpen, setImportMenuOpen] = useState(false);
  const [pasteSheetOpen, setPasteSheetOpen] = useState(false);
  const [batchTagOpen, setBatchTagOpen] = useState(false);
  const [editFolder, setEditFolder] = useState<LibraryFolder | null>(null);
  const [message, setMessage] = useState('');
  const selecting = selectMode;
  const exitSelect = () => { setSelectMode(false); setSelected(new Set()); };
  useBackClose(selecting, exitSelect);
  const books = library.books;
  const folders = library.folders;
  const folderIndex = useMemo(() => indexFolders(folders), [folders]);
  const currentFolder = folderId ? folderIndex.byId.get(folderId) : undefined;
  const parentId = currentFolder?.parentId ?? null;
  const navigateFolder = (id: string | null) => { exitSelect(); setFolderId(id); };
  useBackClose(!selecting && tab === 'folders' && folderId !== null, () => navigateFolder(parentId));
  useEffect(() => {
    if (!loading && !error && folderId && folderId !== UNFILED && !currentFolder) {
      setFolderId(null);
      setSelected(new Set());
      setSelectMode(false);
    }
  }, [loading, error, folderId, currentFolder]);
  const folderChoices = useMemo(() => (detailId || folderSheet) ?
    folders.map(f => ({...f, name: folderIndex.displayPath(f)})) : [], [folders, folderIndex, detailId, folderSheet]);
  const allTags = useMemo(() => {
    const m = new Map<string, number>();
    books.forEach(b => (b.tags || []).forEach(t => m.set(t, (m.get(t) || 0) + 1)));
    return [...m.entries()].sort((a, b) => b[1] - a[1]);
  }, [books]);
  const formats = useMemo(() => {
    const m = new Map<FormatKey, number>();
    books.forEach(b => m.set(formatKey(b.format), (m.get(formatKey(b.format)) || 0) + 1));
    return [...m.entries()];
  }, [books]);
  const favCount = useMemo(() => books.filter(b => b.favorite).length, [books]);
  const unfiled = useMemo(() => books.filter(b => !(b.folderIds || []).length), [books]);

  const showFolderOverview = tab === 'folders' && folderId === null;
  const cards = useMemo(() => tab === 'folders' && (folderId === null || currentFolder)
    ? folderCards(folderIndex, folderId, books) : [], [folderIndex, tab, folderId, currentFolder, books]);
  const visible = useMemo(() => {
    if (showFolderOverview) return []; // 顶层只有目录卡片，批量全选不得选中未展示的整库书籍。
    const q = query.trim().toLowerCase();
    const filtered = books.filter(b => {
      if (q && !`${b.title} ${b.author} ${b.format} ${(b.tags || []).join(' ')}`.toLowerCase().includes(q)) return false;
      if (status !== 'all' && statusOf(b) !== status) return false;
      if (tab === 'favorites' && !b.favorite) return false;
      if (tab === 'folders' && folderId === UNFILED && (b.folderIds || []).length) return false;
      if (tab === 'folders' && folderId && folderId !== UNFILED && !(b.folderIds || []).includes(folderId)) return false;
      if (fmt !== 'ALL' && formatKey(b.format) !== fmt) return false;
      if (tag && !(b.tags || []).includes(tag)) return false;
      return true;
    });
    return sortBooks(filtered, sort);
  }, [books, query, status, tab, folderId, fmt, tag, sort, showFolderOverview]);

  const [shown, setShown] = useState(PAGE_SIZE);
  // 翻页和排序保留选择；换查询范围时退出多选，不能让旧 ID 悄悄参与下一次批量操作。
  const changeQuery = (text: string) => {
    if (text !== query) exitSelect();
    setQuery(text);
  };
  useEffect(() => {
    setSelected(new Set());
    setSelectMode(false);
  }, [status, fmt, tag, tab, folderId]);
  // 书库回前台可在不改变筛选条件时替换数据。所有操作当帧就只认仍在结果中的书。
  const selected = useMemo(() => {
    if (!picked.size) return picked;
    const remaining = new Set(visible.filter(b => picked.has(b.id)).map(b => b.id));
    return remaining.size === picked.size ? picked : remaining;
  }, [picked, visible]);
  useEffect(() => {
    if (selected !== picked) setSelected(prev => prev === picked ? selected : prev);
  }, [picked, selected]);
  const allSelected = visible.length > 0 && visible.every(b => selected.has(b.id));
  const toggleAll = () => setSelected(allSelected ? new Set() : new Set(visible.map(b => b.id)));
  const allLabel = allSelected ? '取消全选' : `全选匹配的 ${visible.length} 本`;
  // A foreground refresh replaces the book array without changing the user's filters.
  useEffect(() => setShown(PAGE_SIZE), [query, status, tab, folderId, fmt, tag, sort]);
  const rendered = visible.slice(0, shown);
  const loadMore = () => setShown(s => nextPage(s, shown, visible.length, PAGE_SIZE));

  const activeFilters = (status !== 'all' ? 1 : 0) + (fmt !== 'ALL' ? 1 : 0) + (tag ? 1 : 0);
  const recentList = useMemo(() => sortBooks(books.filter(b => b.opened > 0), 'lastRead'), [books]);
  const recent = recentList[0];
  const otherReading = useMemo(() => recentList.slice(1).filter(b => statusOf(b) === 'reading').slice(0, 6), [recentList]);
  const detail = books.find(b => b.id === detailId) ?? null;

  const flash = (text: string) => {
    setMessage(text);
    setTimeout(() => setMessage(m => (m === text ? '' : m)), 2600);
  };
  const busy = useRef(false);
  /** 写操作串行化：进行中再次点击直接忽略，避免重复提交与收藏/标签并发写。 */
  const run = async (label: string, task: (report: (summary: string) => void) => Promise<unknown>) => {
    if (busy.current) { flash('上一项操作进行中…'); return; }
    busy.current = true;
    try {
      let summary = `${label}完成`;
      await task(text => { summary = text; });
      await reload();
      flash(summary);
    } catch (e) {
      flash(`${label}失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      busy.current = false;
    }
  };

  const openBook = (b: LibraryBook) => safeNativeCall<void>(() => OpenLeafNativeModule.openReader(b.id), undefined);
  const toggleSelect = (id: string) =>
    setSelected(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id); else next.add(id);
      return next;
    });
  const onCardPress = (b: LibraryBook) => (selecting ? toggleSelect(b.id) : openBook(b));
  const onCardLong = (b: LibraryBook) => { setSelectMode(true); toggleSelect(b.id); };
  const resetFilters = () => { exitSelect(); setStatus('all'); setFmt('ALL'); setTag(null); setQuery(''); };
  const pickTab = (t: Tab) => { setTab(t); navigateFolder(null); };
  const openTool = (screen: Parameters<typeof openNativeScreen>[0], params?: Parameters<typeof openNativeScreen>[1]) => {
    setOpsOpen(false);
    openNativeScreen(screen, params);
  };

  const selIds = [...selected];
  const singleSelectedBook = useMemo(
    () => (selIds.length === 1 ? books.find(b => b.id === selIds[0]) ?? null : null),
    [books, selIds],
  );
  const batchFavorite = (fav: boolean) =>
    run(fav ? '批量收藏' : '取消收藏', async () => {
      for (const id of selIds) await OpenLeafNativeModule.setFavorite(id, fav);
      exitSelect();
    });
  const batchUnfile = () => run('移出文件夹', async () => {
    if (currentFolder) await OpenLeafNativeModule.unfileFromFolder(selIds, currentFolder.id);
    else await OpenLeafNativeModule.unfileBooks(selIds);
    exitSelect();
  });
  const batchAddTag = (tagName: string) =>
    run('批量添加标签', async () => {
      for (const id of selIds) await OpenLeafNativeModule.addTag(id, tagName);
      setBatchTagOpen(false);
      exitSelect();
    });
  const confirmBatchDelete = () => {
    if (!selIds.length) return;
    // 提示与提交共用本次选择快照；短列表逐本展示，长列表同时标出剩余数量。
    const names = visible.filter(b => selected.has(b.id)).slice(0, 3).map(b => `《${b.title}》`).join('、');
    const summary = selIds.length > 3 ? `${names} 等 ${selIds.length} 本` : names;
    Alert.alert(
      `从书库删除 ${selIds.length} 本书？`,
      `${summary}\n原位引用的手机本地文件不会被删除；仅移除书架记录与应用内副本。`,
      [
        {text: '取消', style: 'cancel'},
        {
          text: '删除',
          style: 'destructive',
          onPress: () =>
            void run('删除书籍', async report => {
              try {
                const {removedIds, missingIds, failedIds} = await OpenLeafNativeModule.deleteBooks(selIds);
                const reported = [...removedIds, ...missingIds, ...failedIds];
                if (reported.length !== selIds.length || new Set(reported).size !== selIds.length ||
                    !reported.every(id => selected.has(id))) throw new Error('删除回执不完整，请核对书库');
                if (removedIds.length === selIds.length) { exitSelect(); return; }
                // 刷新或切换筛选期间只缩小集合，不把已退出多选或已经消失的书重新选中。
                const retry = new Set(failedIds);
                if (retry.size) setSelected(prev => new Set([...prev].filter(id => retry.has(id))));
                else exitSelect();
                report(`实际移除 ${removedIds.length}/${selIds.length} 本，缺项 ${missingIds.length}，失败 ${retry.size}` +
                  (retry.size ? '。可再次点删除重试失败项' : ''));
                return;
              } catch (error) {
                // 原生逐本提交，部分成功或异常都要重新取库，避免再次提交旧记录。
                exitSelect();
                await reload();
                throw error;
              }
            }),
        },
      ],
    );
  };
  const confirmDeleteFolder = (f: LibraryFolder) => {
    Alert.alert(
      `删除文件夹「${f.name}」？`,
      '将删除此文件夹及全部子文件夹的分组关系。书籍、阅读进度和手机原文件都会保留。',
      [
        {text: '取消', style: 'cancel'},
        {
          text: '删除文件夹',
          style: 'destructive',
          onPress: () =>
            void run('删除文件夹', async () => {
              await OpenLeafNativeModule.deleteFolder(f.id);
              if (folderId === f.id) navigateFolder(parentId);
              setEditFolder(null);
            }),
        },
      ],
    );
  };

  const cardProps = {selecting, selected, onPress: onCardPress, onLong: onCardLong, onDetail: (b: LibraryBook) => setDetailId(b.id)};
  // 空书库引导卡不使用一次性的“首次导入”标志；
  // 书籍被全部删除后也应继续显示，保证导入入口不会凭空消失。
  const showImportGuide = !loading && !error && books.length === 0;
  const imports = {
    onPickFiles: () => { setImportMenuOpen(false); openNativeScreen('folderImport', {startMode: 'pickFiles'}); },
    onPickFolder: () => { setImportMenuOpen(false); openNativeScreen('folderImport', {startMode: 'config'}); },
    onPasteText: () => { setImportMenuOpen(false); setPasteSheetOpen(true); },
    onWeb: () => { setImportMenuOpen(false); openNativeScreen('web'); },
    onLegado: () => { setImportMenuOpen(false); openNativeScreen('legado'); },
    onCatalog: () => { setImportMenuOpen(false); openNativeScreen('catalog'); },
  };

  return (
    <View style={[styles.root, {backgroundColor: p.paper}]}>
      <ScrollView
        contentContainerStyle={[styles.scroll, selecting ? styles.scrollBatch : null]}
        keyboardShouldPersistTaps="handled"
        onLayout={e => setShelfWidth(e.nativeEvent.layout.width)}
        scrollEventThrottle={16}
        onScroll={e => {
          const {contentOffset, contentSize, layoutMeasurement} = e.nativeEvent;
          if (contentSize.height - layoutMeasurement.height - contentOffset.y < 900) loadMore();
        }}
      >
        <PageHeader
          title="书库"
          badge={showImportGuide ? undefined : `${books.length} 本藏书`}
          badgeIcon="BookOpen"
          action={{label: '导入书籍', icon: 'FilePlus2', onPress: () => setImportMenuOpen(true)}}
        />

        <View style={[styles.toolCard, {backgroundColor: p.card, borderColor: p.line}]}>
          <View style={styles.row}>
            <View style={[styles.search, {backgroundColor: p.paper2}]}>
              <Icon name="Search" size={16} color={p.muted} />
              <TextInput
                value={query}
                onChangeText={changeQuery}
                placeholder={`搜索 ${books.length} 本书…`}
                placeholderTextColor={p.muted}
                multiline={false}
                numberOfLines={1}
                returnKeyType="search"
                style={[styles.searchInput, {color: p.ink}]}
              />
              {query ? (
                <Pressable accessibilityRole="button" accessibilityLabel="清空搜索" hitSlop={8} onPress={() => changeQuery('')}>
                  <Icon name="X" size={15} color={p.muted} />
                </Pressable>
              ) : null}
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={selecting ? '退出多选' : '多选管理'}
                hitSlop={8}
                onPress={() => (selecting ? exitSelect() : setSelectMode(true))}
              >
                <Icon name="CheckSquare" size={17} color={selecting ? p.cloth : p.ink2} />
              </Pressable>
            </View>
            {selecting ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={allLabel}
                onPress={toggleAll}
                style={[styles.outlineBtn, {backgroundColor: p.accentSoft, borderColor: p.cloth}]}
              >
                <Text style={[styles.outlineText, {color: p.cloth}]}>
                  {allLabel}
                </Text>
              </Pressable>
            ) : (
              <OutlineButton
                icon="SlidersHorizontal"
                label="管理"
                accessibilityLabel="打开书库管理"
                trailing="ChevronDown"
                onPress={() => setOpsOpen(true)}
              />
            )}
          </View>
        </View>
        {message ? <Notice>{message}</Notice> : null}
        {error ? (
          <View style={styles.readError}>
            <Notice tone="warn">读取书库失败：{error}</Notice>
            <Pressable accessibilityRole="button" accessibilityLabel="重试读取书库" hitSlop={6} onPress={() => void reload()} style={[styles.retryButton, {borderColor: p.line2, backgroundColor: p.card}]}>
              <Icon name="RefreshCw" size={14} color={p.cloth} />
              <Text style={[styles.retryText, {color: p.cloth}]}>重试读取</Text>
            </Pressable>
          </View>
        ) : null}
        {loading ? (
          <View style={[styles.loadingCard, {backgroundColor: p.card, borderColor: p.line}]}>
            <View style={[styles.loadingIcon, {backgroundColor: p.accentSoft}]}>
              <ActivityIndicator size="small" color={p.cloth} />
            </View>
            <View style={styles.loadingCopy}>
              <Text style={[styles.loadingTitle, {color: p.ink}]}>正在读取书库</Text>
              <Text style={[styles.loadingText, {color: p.ink2}]}>首次读取可能需要一些时间，书籍与阅读记录会在读取完成后显示。</Text>
            </View>
          </View>
        ) : null}

        {/* 最近阅读 */}
        {recent && !query.trim() ? (
          <RecentCard
            book={recent}
            others={otherReading}
            onOpen={openBook}
            onDetail={b => setDetailId(b.id)}
          />
        ) : null}

        {showImportGuide ? (
          <View style={[styles.emptyCard, {backgroundColor: p.card, borderColor: p.line}]}>
            <Icon name="Library" size={30} color={p.cloth} />
            <Text style={[styles.emptyTitle, {color: p.ink}]}>书库还是空的</Text>
            <Text style={[styles.emptyText, {color: p.ink2}]}>从本地文件、文件夹或在线书源导入第一本书，之后就能在这里阅读和管理。</Text>
            <Button label="导入第一本书" onPress={() => setImportMenuOpen(true)} />
          </View>
        ) : null}
            {/* 我的藏书：全部 / 文件夹 / 珍藏 + 格式下拉 */}
            <View style={styles.sectionHead}>
              <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>我的藏书</Text>
              <View style={[styles.tabs, {backgroundColor: p.paper2, borderColor: p.line}]}>
                {(['all', 'folders', 'favorites'] as Tab[]).map(t => {
                  const on = tab === t;
                  const n = t === 'all' ? books.length : t === 'folders' ? folders.length : favCount;
                  return (
                    <Pressable
                      key={t}
                      accessibilityRole="tab"
                      accessibilityState={{selected: on}}
                      onPress={() => pickTab(t)}
                      style={[styles.tabItem, on ? [{backgroundColor: p.card}, SHADOW.card] : null]}
                    >
                      <Text style={[styles.tabText, {color: on ? p.ink : p.ink2, fontWeight: on ? '600' : '400'}]}>{TAB_LABELS[t]}</Text>
                      <Text style={[styles.tabCount, {color: on ? p.cloth : p.muted}]}>{n}</Text>
                    </Pressable>
                  );
                })}
              </View>
            </View>
            <View style={[styles.row, styles.filterRow]}>
              <Text style={[styles.filterNote, {color: p.muted}]} numberOfLines={1}>
                按{SORT_LABELS[sort]}
                {status !== 'all' ? ` · ${STATUS_LABELS[status]}` : ''}
                {tag ? ` · #${tag}` : ''}
              </Text>
              {activeFilters || query ? (
                <Pressable accessibilityRole="button" hitSlop={6} onPress={resetFilters}>
                  <Text style={[styles.clearLink, {color: p.cloth}]}>清除筛选</Text>
                </Pressable>
              ) : null}
              <View style={styles.flex} />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="选择格式"
                onPress={() => setFmtOpen(true)}
                style={[styles.dropdown, {backgroundColor: p.card, borderColor: p.line}]}
              >
                <Text style={[styles.dropdownText, {color: p.ink}]}>{fmt === 'ALL' ? '全部格式' : FORMAT_LABEL[fmt]}</Text>
                <Icon name="ChevronDown" size={13} color={p.muted} />
              </Pressable>
              {!showFolderOverview ? (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={view === 'grid' ? '切换列表视图' : '切换网格视图'}
                  hitSlop={6}
                  onPress={toggleView}
                  style={[styles.viewToggleBtn, {backgroundColor: p.card, borderColor: p.line}]}
                >
                  <Icon name={view === 'grid' ? 'List' : 'LayoutGrid'} size={15} color={p.ink2} />
                </Pressable>
              ) : null}
            </View>

            {/* 进入某文件夹后的返回行 + Readest 文件夹编辑入口 */}
            {tab === 'folders' && folderId !== null ? (
              <View style={[styles.crumb, {backgroundColor: p.rail, borderColor: p.line}]}>
                <Pressable accessibilityRole="button" accessibilityLabel={parentId ? '返回上一级文件夹' : '返回全部文件夹'} hitSlop={8} onPress={() => navigateFolder(parentId)} style={styles.crumbBack}>
                  <Icon name="ChevronLeft" size={18} color={p.cloth} />
                  <Text style={[styles.crumbLink, {color: p.cloth}]}>{parentId ? '上一级' : '全部文件夹'}</Text>
                </Pressable>
                <Icon name="ChevronRight" size={14} color={p.muted} />
                <Text style={[styles.crumbName, {color: p.ink}]} numberOfLines={1} ellipsizeMode="head">
                  {folderId === UNFILED ? '未分类书籍' : currentFolder ? folderIndex.displayPath(currentFolder) : '文件夹'}
                </Text>
                <Text style={[styles.crumbCount, {color: p.muted}]}>本层 {visible.length} 本</Text>
                <View style={styles.flex} />
                {currentFolder ? (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={`编辑文件夹 ${currentFolder.name}`}
                    hitSlop={8}
                    onPress={() => setEditFolder(currentFolder)}
                    style={[styles.crumbEditBtn, {backgroundColor: p.card, borderColor: p.line}]}
                  >
                    <Icon name="Edit3" size={13} color={p.cloth} />
                    <Text style={[styles.crumbLink, {color: p.cloth}]}>编辑</Text>
                  </Pressable>
                ) : null}
              </View>
            ) : null}

            {showFolderOverview || cards.length > 0 ? (
              <FolderGrid
                cards={cards}
                unfiledCount={showFolderOverview ? unfiled.length : undefined}
                onOpen={navigateFolder}
                onEdit={setEditFolder}
                onCreate={() => setFolderSheet(true)}
              />
            ) : currentFolder && !selecting ? (
              <Button label="新建子文件夹" onPress={() => setFolderSheet(true)} />
            ) : null}
            {showFolderOverview || (!visible.length && cards.length > 0) ? null : visible.length === 0 ? (
              <Notice tone="warn">当前列表为空，可切换分类或调整筛选条件后再试。</Notice>
            ) : view === 'grid' ? (
              <View style={styles.grid}>
                {rendered.map(b => <GridCard key={b.id} columns={columns} book={b} {...cardProps} />)}
              </View>
            ) : (
              <Group>
                {rendered.map(b => <ListRow key={b.id} book={b} {...cardProps} />)}
              </Group>
            )}
            {rendered.length < visible.length && !showFolderOverview ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="加载更多书籍"
                onPress={loadMore}
                style={styles.moreRow}
              >
                <Text style={[styles.moreText, {color: p.muted}]}>
                  已显示 {rendered.length} / {visible.length} 本 · 继续下滑或点此加载更多
                </Text>
              </Pressable>
            ) : null}
      </ScrollView>

      {selecting ? (
        <View style={[styles.batchGridCard, {backgroundColor: p.card, borderColor: p.line}]}>
          <View style={styles.batchHeaderRow}>
            <Text style={[styles.batchCount, {color: p.ink}]}>已选 {selected.size} 本</Text>
            <Pressable
              onPress={toggleAll}
              hitSlop={6}
            >
              <Text style={[styles.batchLink, {color: p.cloth}]}>
                {allLabel}
              </Text>
            </Pressable>
          </View>
          <View style={styles.batchGrid}>
            <BatchGridAction
              icon="ExternalLink"
              label="打开"
              disabled={!singleSelectedBook}
              onPress={() => { if (singleSelectedBook) { exitSelect(); openBook(singleSelectedBook); } }}
            />
            <BatchGridAction
              icon="FolderPlus"
              label="分组"
              disabled={!selected.size}
              onPress={() => setFolderSheet(true)}
            />
            <BatchGridAction
              icon="Tag"
              label="标签"
              disabled={!selected.size}
              onPress={() => setBatchTagOpen(true)}
            />
            <BatchGridAction
              icon="Star"
              label="收藏"
              disabled={!selected.size}
              onPress={() => batchFavorite(true)}
            />
            <BatchGridAction
              icon="Info"
              label="详情"
              disabled={!singleSelectedBook}
              onPress={() => { if (singleSelectedBook) { const id = singleSelectedBook.id; exitSelect(); setDetailId(id); } }}
            />
            <BatchGridAction
              icon="FolderInput"
              label={currentFolder ? '移出本组' : '移出全部组'}
              disabled={!selected.size || folderId === UNFILED}
              onPress={batchUnfile}
            />
            <BatchGridAction
              icon="Trash2"
              label="删除"
              danger
              disabled={!selected.size}
              onPress={confirmBatchDelete}
            />
            <BatchGridAction
              icon="X"
              label="取消"
              onPress={exitSelect}
            />
          </View>
        </View>
      ) : null}

      <Sheet visible={opsOpen} onClose={() => setOpsOpen(false)} title="管理书库">
        <Text style={[styles.sheetLabel, {color: p.ink2}]}>快速操作</Text>
        <Group>
          <ActionRow
            icon="CheckSquare"
            title={selecting ? '退出批量选择' : '批量选择'}
            detail={selected.size ? `已选 ${selected.size} 本` : '选择多本书后批量收藏或归档'}
            onPress={() => { setOpsOpen(false); selecting ? exitSelect() : setSelectMode(true); }}
          />
          {!showFolderOverview && (
            <ActionRow
              icon={view === 'grid' ? 'List' : 'LayoutGrid'}
              title={view === 'grid' ? '切换列表' : '切换网格'}
              detail={view === 'grid' ? '改为紧凑列表显示' : '改为封面网格显示'}
              onPress={() => { toggleView(); setOpsOpen(false); }}
            />
          )}
          {!showFolderOverview && view === 'grid' && columns !== shelfColumns(shelfWidth, !compact) && (
            <ActionRow
              icon="LayoutGrid"
              title={compact ? '切换舒适网格' : '切换紧凑网格'}
              detail={`当前${compact ? '紧凑' : '舒适'} · ${columns} 列 → ${shelfColumns(shelfWidth, !compact)} 列`}
              onPress={() => { changeLayout(view, !compact); setOpsOpen(false); }}
            />
          )}
        </Group>
        <Text style={[styles.sheetLabel, {color: p.ink2}]}>排序方式</Text>
        <Group>
          {(Object.keys(SORT_LABELS) as SortKey[]).map(k => (
            <ActionRow
              key={k}
              title={SORT_LABELS[k]}
              onPress={() => setSort(k)}
              trailing={sort === k ? <Icon name="Check" size={18} color={p.cloth} /> : <View />}
            />
          ))}
        </Group>
        <Text style={[styles.sheetLabel, {color: p.ink2}]}>阅读状态</Text>
        <View style={styles.sheetPadH}>
          <Segmented values={['all', 'reading', 'unread', 'done'] as Status[]} value={status} onChange={setStatus} labels={STATUS_LABELS} />
        </View>
        {allTags.length ? (
          <>
            <Text style={[styles.sheetLabel, {color: p.ink2}]}>标签筛选</Text>
            <View style={styles.tagWrap}>
              <Chip label="全部标签" active={!tag} onPress={() => setTag(null)} />
              {allTags.map(([t, n]) => (
                <Chip key={`tag-${t}`} label={`# ${t}`} count={n} active={tag === t} tone="seal" onPress={() => setTag(tag === t ? null : t)} />
              ))}
            </View>
          </>
        ) : null}
        <Text style={[styles.sheetLabel, {color: p.ink2}]}>书库工具</Text>
        <Group>
          <ActionRow icon="HardDrive" title="扫描大文件" detail="按占用空间分析并清理" onPress={() => openTool('folderImport', {storageAnalysis: true})} />
          <ActionRow icon="FolderOpen" title="本地文件" detail="浏览、打开与管理本机文件" onPress={() => openTool('localFiles')} />
          <ActionRow icon="FolderPlus" title="新建文件夹" detail="在本页直接创建分组" onPress={() => { setOpsOpen(false); setFolderSheet(true); }} />
          <ActionRow icon="FolderCog" title="分组管理" detail="重命名或删除分组" onPress={() => openTool('organize', {action: 'create'})} />
          <ActionRow icon="BarChart3" title="阅读统计" detail="时长、进度与阅读记录" onPress={() => openTool('stats')} />
          <ActionRow icon="NotebookPen" title="想法与批注" detail="集中查看书摘与批注" onPress={() => openTool('ideas')} />
          <ActionRow icon="ListChecks" title="任务中心" detail="后台导入与缓存任务" onPress={() => openTool('jobs')} />
          <ActionRow icon="DatabaseBackup" title="备份与恢复" detail="导出或恢复书库数据" onPress={() => openTool('backup')} />
        </Group>
        <View style={styles.sheetNote}>
          <CapabilityNote>
            排序、文件夹/珍藏/格式/标签筛选、多选批量收藏与归档、书籍详情与标签编辑都在本页直接完成；阅读器、正文编辑、书内查找与删除确认由原生页面承担。
          </CapabilityNote>
        </View>
      </Sheet>

      <Sheet visible={fmtOpen} onClose={() => setFmtOpen(false)} title="按格式筛选">
        <Group>
          <ActionRow
            title="全部格式"
            detail={`${books.length} 本`}
            onPress={() => { setFmt('ALL'); setFmtOpen(false); }}
            trailing={fmt === 'ALL' ? <Icon name="Check" size={18} color={p.cloth} /> : <View />}
          />
          {formats.map(([k, n]) => (
            <ActionRow
              key={k}
              title={FORMAT_LABEL[k]}
              detail={`${n} 本`}
              onPress={() => { setFmt(k); setFmtOpen(false); }}
              trailing={fmt === k ? <Icon name="Check" size={18} color={p.cloth} /> : <View />}
            />
          ))}
        </Group>
      </Sheet>

      <FolderSheet
        visible={folderSheet}
        onClose={() => setFolderSheet(false)}
        folders={folderChoices}
        parentName={currentFolder ? folderIndex.displayPath(currentFolder) : '书库顶层'}
        targetCount={selecting ? selected.size : 0}
        onCreate={name => run('新建分组', async () => {
          const id = currentFolder
            ? await OpenLeafNativeModule.createChildFolder(currentFolder.id, name)
            : await OpenLeafNativeModule.createFolder(name);
          if (selIds.length) {
            await OpenLeafNativeModule.organizeBooks(selIds, id, false);
            exitSelect();
          }
          setFolderSheet(false);
        })}
        onPick={id =>
          run('归入分组', async () => {
            await OpenLeafNativeModule.organizeBooks(selIds, id, false);
            exitSelect();
            setFolderSheet(false);
          })
        }
      />

      <ImportMenuSheet
        visible={importMenuOpen}
        onClose={() => setImportMenuOpen(false)}
        {...imports}
      />

      <PasteTextSheet
        visible={pasteSheetOpen}
        onClose={() => setPasteSheetOpen(false)}
        onImport={(title, content) =>
          run('导入粘贴文本', async () => {
            await OpenLeafNativeModule.importPastedText(title, content);
            setPasteSheetOpen(false);
          })
        }
      />

      <BatchTagSheet
        visible={batchTagOpen}
        count={selected.size}
        existingTags={allTags.map(([t]) => t)}
        onClose={() => setBatchTagOpen(false)}
        onApply={batchAddTag}
      />

      <FolderEditSheet
        folder={editFolder}
        onClose={() => setEditFolder(null)}
        onOpen={f => { setEditFolder(null); setTab('folders'); navigateFolder(f.id); }}
        onRename={(f, newName) =>
          run('重命名文件夹', async () => {
            await OpenLeafNativeModule.renameFolder(f.id, newName);
            setEditFolder(null);
          })
        }
        onDelete={confirmDeleteFolder}
      />

      <DetailSheet
        key={detail?.id ?? 'none'}
        book={detail}
        folders={folderChoices}
        onClose={() => setDetailId(null)}
        onOpen={b => { setDetailId(null); openBook(b); }}
        onFavorite={(b, fav) => run(fav ? '收藏' : '取消收藏', () => OpenLeafNativeModule.setFavorite(b.id, fav))}
        onAddTag={(b, t) => run('添加标签', () => OpenLeafNativeModule.addTag(b.id, t))}
        onRemoveTag={(b, t) => run('移除标签', () => OpenLeafNativeModule.removeTag(b.id, t))}
        onFolder={(b, id) => run('归入分组', () => OpenLeafNativeModule.organizeBooks([b.id], id, false))}
        onUnfile={b => run('移出分组', () => OpenLeafNativeModule.unfileBooks([b.id]))}
        message={message}
      />
    </View>
  );
}

/** 白底描边按钮（工具卡里的「批量选择 / 书库操作 / 切换视图」）。 */
function OutlineButton({icon, label, trailing, active, accessibilityLabel, onPress}: {
  icon: IconName;
  label: string;
  trailing?: IconName;
  active?: boolean;
  accessibilityLabel?: string;
  onPress: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const fg = active ? p.cloth : p.ink;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? label}
      onPress={onPress}
      style={({pressed}) => [
        styles.outlineBtn,
        {backgroundColor: active ? p.accentSoft : pressed ? p.rail : p.card, borderColor: active ? p.cloth : p.line2},
      ]}
    >
      <Icon name={icon} size={16} color={fg} />
      <Text style={[styles.outlineText, {color: fg}]}>{label}</Text>
      {trailing ? <Icon name={trailing} size={14} color={p.muted} /> : null}
    </Pressable>
  );
}

function FormatPill({format}: {format: string}): React.JSX.Element {
  const fk = formatKey(format);
  return (
    <View style={[styles.fmtTag, {backgroundColor: FORMAT_COLORS[fk].bg}]}>
      <Text style={[styles.fmtTagText, {color: FORMAT_COLORS[fk].fg}]}>{FORMAT_LABEL[fk]}</Text>
    </View>
  );
}

function Cover({book, size, showProgress}: {book: LibraryBook; size: CoverSize; showProgress?: boolean}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <BookCover
      id={book.id}
      title={book.title}
      author={book.author}
      format={book.format}
      coverPath={book.coverPath}
      size={size}
      favorite={book.favorite}
      progress={showProgress ? book.progress : undefined}
      progressColor={p.cloth}
    />
  );
}

/** 「最近阅读」续读卡：大封面 + 格式/书名/作者/进度 + 继续阅读；下方其他在读横滑。 */
function RecentCard({book, others, onOpen, onDetail}: {
  book: LibraryBook;
  others: LibraryBook[];
  onOpen: (b: LibraryBook) => void;
  onDetail: (b: LibraryBook) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={styles.section}>
      <View style={styles.recentHead}>
        <View style={styles.recentHeadLeft}>
          <Icon name="Clock" size={15} color={p.cloth} />
          <Text style={[styles.recentLabel, {color: p.ink}]}>最近阅读</Text>
        </View>
        <Text style={[styles.recentWhen, {color: p.muted}]}>上次读至 {relativeTime(book.opened)}</Text>
      </View>
      <View style={[styles.card, styles.recentCard, {backgroundColor: p.card, borderColor: p.line}, SHADOW.card]}>
        <View style={styles.recentMain}>
          <Pressable accessibilityRole="button" accessibilityLabel={`继续阅读 ${book.title}`} onPress={() => onOpen(book)}>
            <Cover book={book} size="md" />
          </Pressable>
          <View style={styles.flex}>
            <View style={styles.recentMetaTop}>
              <FormatPill format={book.format} />
              <Text style={[styles.recentPctInline, {color: p.cloth}]}>已读 {pct(book.progress)}</Text>
            </View>
            <Text style={[styles.recentTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={2}>{book.title}</Text>
            <Text style={[styles.recentAuthor, {color: p.ink2}]} numberOfLines={1}>{book.author || '佚名'}</Text>
            <View style={styles.recentBarWrap}>
              <ProgressBar value={Math.max(0.04, book.progress)} height={6} />
            </View>
          </View>
        </View>
        <View style={styles.recentActions}>
          <Pressable
            accessibilityRole="button"
            onPress={() => onOpen(book)}
            style={({pressed}) => [styles.primaryBtn, styles.flex, {backgroundColor: pressed ? p.cloth2 : p.cloth}]}
          >
            <Icon name="BookOpen" size={15} color={p.onAccent} />
            <Text style={[styles.primaryBtnText, {color: p.onAccent}]}>继续阅读</Text>
          </Pressable>
          <Pressable
            accessibilityRole="button"
            onPress={() => onDetail(book)}
            style={({pressed}) => [styles.textBtn, {borderColor: p.line, backgroundColor: pressed ? p.rail : p.paper2}]}
          >
            <Text style={[styles.textBtnText, {color: p.ink2}]}>详情</Text>
          </Pressable>
        </View>
        {others.length ? (
          <View style={[styles.othersWrap, {borderTopColor: p.line}]}>
            <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.others}>
              <Text style={[styles.othersLabel, {color: p.muted}]}>其他在读</Text>
              {others.map(b => (
                <Pressable
                  key={b.id}
                  accessibilityRole="button"
                  accessibilityLabel={`继续阅读 ${b.title}`}
                  onPress={() => onOpen(b)}
                  style={({pressed}) => [styles.otherPill, {backgroundColor: pressed ? p.rail : p.paper2, borderColor: p.line}]}
                >
                  <BookCover id={b.id} title={b.title} format={b.format} coverPath={b.coverPath} size="xs" />
                  <Text style={[styles.otherTitle, {color: p.ink}]} numberOfLines={1}>{b.title}</Text>
                  <Text style={[styles.otherPct, {color: p.cloth}]}>{pct(b.progress)}</Text>
                </Pressable>
              ))}
            </ScrollView>
          </View>
        ) : null}
      </View>
    </View>
  );
}

type CardProps = {
  book: LibraryBook;
  selecting: boolean;
  selected: Set<string>;
  onPress: (b: LibraryBook) => void;
  onLong: (b: LibraryBook) => void;
  onDetail: (b: LibraryBook) => void;
};

function CheckMark({on}: {on: boolean}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.check, {backgroundColor: on ? p.cloth : 'rgba(255,255,255,0.92)', borderColor: on ? p.cloth : p.line2}]}>
      {on ? <Icon name="Check" size={13} color={p.onAccent} /> : null}
    </View>
  );
}

function gridProgressLabel(b: LibraryBook): string {
  const st = statusOf(b);
  if (st === 'done') return '已读完';
  if (st === 'unread') return '未读';
  return pct(b.progress);
}

function GridCard({columns, book: b, selecting, selected, onPress, onLong, onDetail}: CardProps & {columns: number}): React.JSX.Element {
  const {palette: p} = useSettings();
  const on = selected.has(b.id);
  const st = statusOf(b);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={b.title}
      accessibilityState={{selected: on}}
      onPress={() => onPress(b)}
      onLongPress={() => onLong(b)}
      style={({pressed}) => [styles.gridItem, {width: `${Math.floor(100000 / columns) / 1000}%` as const}, pressed ? styles.gridItemPressed : null]}
    >
      <View style={[styles.gridCoverWrap, on ? {borderColor: p.cloth} : null]}>
        <Cover book={b} size="fill" showProgress />
        {selecting ? <CheckMark on={on} /> : null}
      </View>
      <Text style={[styles.gridTitle, {color: p.ink}]} numberOfLines={2}>{b.title}</Text>
      <View style={styles.gridFooter}>
        <Text
          style={[styles.gridStatusText, {color: st === 'reading' ? p.cloth : p.muted}]}
          numberOfLines={1}
        >
          {gridProgressLabel(b)}
        </Text>
        {!selecting ? (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`${b.title} 详情`}
            hitSlop={10}
            onPress={() => onDetail(b)}
            style={styles.gridMoreBtn}
          >
            <Icon name="MoreHorizontal" size={15} color={p.muted} />
          </Pressable>
        ) : null}
      </View>
    </Pressable>
  );
}

function ListRow({book: b, selecting, selected, onPress, onLong, onDetail}: CardProps): React.JSX.Element {
  const {palette: p} = useSettings();
  const on = selected.has(b.id);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={b.title}
      accessibilityState={{selected: on}}
      onPress={() => onPress(b)}
      onLongPress={() => onLong(b)}
      style={({pressed}) => [
        styles.listRow,
        {borderBottomColor: p.line, backgroundColor: on ? p.accentSoft : pressed ? p.paper2 : 'transparent'},
      ]}
    >
      {selecting ? <View style={styles.listCheck}><CheckMark on={on} /></View> : null}
      <BookCover id={b.id} title={b.title} format={b.format} coverPath={b.coverPath} size="sm" />
      <View style={styles.flex}>
        <View style={styles.listTitleRow}>
          {b.favorite ? <Icon name="Star" size={13} color={p.seal} /> : null}
          <Text style={[styles.listTitle, {color: p.ink}]} numberOfLines={1}>{b.title}</Text>
        </View>
        <Text style={[styles.listMeta, {color: p.ink2}]} numberOfLines={1}>{b.author || '佚名'} · {relativeTime(b.opened)}</Text>
        <View style={styles.listBottom}>
          <FormatPill format={b.format} />
          <View style={styles.flex}><ProgressBar value={b.progress} height={3} /></View>
          <Text style={[styles.gridPct, {color: p.muted}]}>{gridProgressLabel(b)}</Text>
        </View>
      </View>
      {!selecting ? (
        <Pressable accessibilityRole="button" accessibilityLabel={`${b.title} 详情`} hitSlop={10} onPress={() => onDetail(b)}>
          <Icon name="MoreHorizontal" size={18} color={p.ink2} />
        </Pressable>
      ) : null}
    </Pressable>
  );
}

/** Readest 风格文件夹总览：2×2 四宫格封面拼贴卡片 + 长按/图标直接编辑 + 未分类入口 + 「+」新建卡片。 */
function FolderGrid({cards, unfiledCount, onOpen, onEdit, onCreate}: {
  cards: ReturnType<typeof folderCards>;
  unfiledCount?: number;
  onOpen: (id: string) => void;
  onEdit: (f: LibraryFolder) => void;
  onCreate: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={styles.grid}>
      {cards.map(({folder: f, preview, count, displayName, location}) => {
        return (
          <View key={f.id} style={styles.folderCell}>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={`打开文件夹 ${displayName}${location ? `，位于 ${location}` : ''}`}
              onPress={() => onOpen(f.id)}
              onLongPress={() => onEdit(f)}
              style={({pressed}) => [
                styles.collageCard,
                {backgroundColor: p.card, borderColor: pressed ? p.cloth : p.line},
                SHADOW.card,
              ]}
            >
              <View style={styles.collageGrid}>
                {[0, 1, 2, 3].map(slot => {
                  const b = preview[slot];
                  return (
                    <View key={slot} style={[styles.collageSlot, {backgroundColor: p.paper2}]}>
                      {b ? (
                        <BookCover id={b.id} title={b.title} format={b.format} coverPath={b.coverPath} size="xs" />
                      ) : null}
                    </View>
                  );
                })}
              </View>
            </Pressable>
            <View style={styles.folderFooterRow}>
              <View style={styles.flex}>
                <Text style={[styles.collageTitle, {color: p.ink}]} numberOfLines={2}>{displayName}</Text>
                {location ? (
                  <Text style={[styles.folderLocation, {color: p.muted}]} numberOfLines={2}>
                    位于 {location}
                  </Text>
                ) : null}
                <Text style={[styles.folderCount, {color: p.muted}]}>{count} 本</Text>
              </View>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={`编辑文件夹 ${f.name}`}
                hitSlop={10}
                onPress={() => onEdit(f)}
                style={styles.folderEditTrigger}
              >
                <Icon name="MoreHorizontal" size={16} color={p.muted} />
              </Pressable>
            </View>
          </View>
        );
      })}
      {unfiledCount !== undefined ? <View style={styles.folderCell}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="未分类书籍"
          onPress={() => onOpen(UNFILED)}
          style={({pressed}) => [
            styles.collageCard,
            styles.collageCenter,
            {backgroundColor: p.rail, borderColor: pressed ? p.seal : p.line},
          ]}
        >
          <View style={[styles.folderIcon, {backgroundColor: p.paper2}]}>
            <Icon name="FolderOpen" size={20} color={p.ink2} />
          </View>
          <Text style={[styles.folderCount, {color: p.muted, marginTop: 8}]}>{unfiledCount} 本待整理</Text>
        </Pressable>
        <View style={styles.folderFooterRow}>
          <Text style={[styles.collageTitle, {color: p.ink}]} numberOfLines={1}>未分类书籍</Text>
        </View>
      </View> : null}
      <View style={styles.folderCell}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="新建文件夹"
          onPress={onCreate}
          style={({pressed}) => [
            styles.collageCard,
            styles.collageCenter,
            styles.collageAdd,
            {borderColor: pressed ? p.cloth : p.line2, backgroundColor: pressed ? p.accentSoft : p.card},
          ]}
        >
          <Icon name="Plus" size={28} color={p.muted} />
        </Pressable>
        <View style={styles.folderFooterRow}>
          <Text style={[styles.collageTitle, {color: p.ink2}]} numberOfLines={1}>新建文件夹</Text>
        </View>
      </View>
    </View>
  );
}

function BatchGridAction({icon, label, disabled, danger, onPress}: {
  icon: IconName;
  label: string;
  disabled?: boolean;
  danger?: boolean;
  onPress: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const color = disabled ? p.muted : danger ? '#D93025' : p.ink;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={disabled}
      onPress={onPress}
      style={({pressed}) => [
        styles.batchCell,
        pressed && !disabled ? {backgroundColor: p.rail} : null,
        disabled ? {opacity: 0.42} : null,
      ]}
    >
      <Icon name={icon} size={20} color={color} />
      <Text style={[styles.batchCellLabel, {color}]} numberOfLines={1}>{label}</Text>
    </Pressable>
  );
}

function ImportMenuSheet({visible, onClose, onPickFiles, onPickFolder, onPasteText, onWeb, onLegado, onCatalog}: {
  visible: boolean;
  onClose: () => void;
  onPickFiles: () => void;
  onPickFolder: () => void;
  onPasteText: () => void;
  onWeb: () => void;
  onLegado: () => void;
  onCatalog: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Sheet visible={visible} onClose={onClose} title="导入书籍">
      <Group>
        <ActionRow icon="FilePlus2" title="从本地文件导入" detail="直接选择本机 TXT / EPUB / PDF / MOBI / 漫画" onPress={onPickFiles} />
        <ActionRow icon="FolderOpen" title="从文件夹导入" detail="格式筛选、文件大小过滤、原位读取与自动导入" onPress={onPickFolder} />
        <ActionRow icon="FileText" title="从粘贴的文本" detail="输入或粘贴文字直接生成本地电子书" onPress={onPasteText} />
      </Group>
      <Text style={[styles.sheetLabel, {color: p.ink2}]}>在线与扩展来源</Text>
      <Group>
        <ActionRow icon="Globe" title="从网页浏览器" detail="浏览网页或直接保存网页正文" onPress={onWeb} />
        <ActionRow icon="BookOpen" title="从网络小说" detail="通过书源搜索与加入书架" onPress={onLegado} />
        <ActionRow icon="Rss" title="OPDS 在线书库" detail="添加订阅源链接或浏览已配置的目录" onPress={onCatalog} />
      </Group>
    </Sheet>
  );
}

function PasteTextSheet({visible, onClose, onImport}: {
  visible: boolean;
  onClose: () => void;
  onImport: (title: string, content: string) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  return (
    <Sheet visible={visible} onClose={onClose} title="从粘贴的文本导入">
      <View style={styles.pasteBody}>
        <View style={[styles.input, styles.pasteInputWrap, {backgroundColor: p.paper2}]}>
          <TextInput
            value={title}
            onChangeText={setTitle}
            placeholder="书名（留空则自动取首行）"
            placeholderTextColor={p.muted}
            maxLength={64}
            style={[styles.inputText, {color: p.ink}]}
          />
        </View>
        <View style={[styles.pasteAreaWrap, {backgroundColor: p.paper2}]}>
          <TextInput
            value={content}
            onChangeText={setContent}
            placeholder="在此粘贴或输入正文内容…"
            placeholderTextColor={p.muted}
            multiline
            textAlignVertical="top"
            style={[styles.pasteArea, {color: p.ink}]}
          />
        </View>
        <View style={styles.pasteActions}>
          <Button kind="secondary" label="取消" onPress={onClose} />
          <View style={styles.flex} />
          <Button
            label="导入书库"
            disabled={!content.trim()}
            onPress={() => {
              onImport(title.trim(), content);
              setTitle('');
              setContent('');
            }}
          />
        </View>
      </View>
    </Sheet>
  );
}

function BatchTagSheet({visible, count, existingTags, onClose, onApply}: {
  visible: boolean;
  count: number;
  existingTags: string[];
  onClose: () => void;
  onApply: (tag: string) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [tagName, setTagName] = useState('');
  return (
    <Sheet visible={visible} onClose={onClose} title={`为 ${count} 本书添加标签`}>
      <View style={styles.sheetPad}>
        <View style={[styles.input, {backgroundColor: p.paper2}]}>
          <TextInput
            value={tagName}
            onChangeText={setTagName}
            placeholder="输入标签名（如：科幻、待读）"
            placeholderTextColor={p.muted}
            maxLength={32}
            style={[styles.inputText, {color: p.ink}]}
          />
        </View>
        <Button label="添加" disabled={!tagName.trim()} onPress={() => { onApply(tagName.trim()); setTagName(''); }} />
      </View>
      {existingTags.length ? (
        <View style={styles.tagWrap}>
          {existingTags.slice(0, 12).map(t => (
            <Chip key={t} label={`# ${t}`} tone="seal" onPress={() => onApply(t)} />
          ))}
        </View>
      ) : null}
    </Sheet>
  );
}

function FolderEditSheet({folder, onClose, onOpen, onRename, onDelete}: {
  folder: LibraryFolder | null;
  onClose: () => void;
  onOpen: (f: LibraryFolder) => void;
  onRename: (f: LibraryFolder, name: string) => void;
  onDelete: (f: LibraryFolder) => void;
}): React.JSX.Element | null {
  const {palette: p} = useSettings();
  const [name, setName] = useState(folder?.name ?? '');
  useEffect(() => {
    setName(folder?.name ?? '');
  }, [folder]);
  if (!folder) return null;
  const changed = name.trim().length > 0 && name.trim() !== folder.name;
  return (
    <Sheet visible onClose={onClose} title={`编辑文件夹 · ${folder.name}`}>
      <Text style={[styles.sheetLabel, {color: p.ink2}]}>重命名</Text>
      <View style={styles.sheetPad}>
        <View style={[styles.input, {backgroundColor: p.paper2}]}>
          <TextInput
            value={name}
            onChangeText={setName}
            placeholder="输入新的文件夹名称"
            placeholderTextColor={p.muted}
            maxLength={64}
            style={[styles.inputText, {color: p.ink}]}
          />
        </View>
        <Button label="保存" disabled={!changed} onPress={() => onRename(folder, name.trim())} />
      </View>
      <Group>
        <ActionRow icon="FolderOpen" title="打开文件夹" detail={`本层 ${folder.bookCount} 本，可浏览子文件夹`} onPress={() => onOpen(folder)} />
        <ActionRow
          icon="Trash2"
          title="删除文件夹"
          detail="同时删除子文件夹，保留书架书籍与手机原文件"
          danger
          onPress={() => onDelete(folder)}
        />
      </Group>
    </Sheet>
  );
}

function FolderSheet({visible, onClose, folders, parentName, targetCount, onCreate, onPick}: {
  visible: boolean;
  onClose: () => void;
  folders: {id: string; name: string; bookCount: number}[];
  parentName: string;
  targetCount: number;
  onCreate: (name: string) => void;
  onPick: (id: string) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [name, setName] = useState('');
  return (
    <Sheet visible={visible} onClose={onClose} title={targetCount ? `把 ${targetCount} 本书归入文件夹` : '新建文件夹'}>
      <View style={styles.sheetPad}>
        <Text style={{color: p.ink2}}>新建位置：{parentName}</Text>
        <View style={[styles.input, {backgroundColor: p.paper2}]}>
          <TextInput value={name} onChangeText={setName} placeholder="新文件夹名称（最多 64 字）" placeholderTextColor={p.muted} maxLength={64} style={[styles.inputText, {color: p.ink}]} />
        </View>
        <Button label="新建" disabled={!name.trim()} onPress={() => { onCreate(name.trim()); setName(''); }} />
      </View>
      {targetCount ? (
        <Group>
          {folders.length === 0 ? <ActionRow title="还没有文件夹" detail="先在上方新建一个" /> : null}
          {folders.map(f => (
            <ActionRow key={f.id} icon="Folder" title={f.name} detail={`${f.bookCount} 本`} onPress={() => onPick(f.id)} />
          ))}
        </Group>
      ) : null}
    </Sheet>
  );
}

function DetailSheet({book, folders, onClose, onOpen, onFavorite, onAddTag, onRemoveTag, onFolder, onUnfile, message}: {
  book: LibraryBook | null;
  folders: {id: string; name: string}[];
  onClose: () => void;
  onOpen: (b: LibraryBook) => void;
  onFavorite: (b: LibraryBook, fav: boolean) => void;
  onAddTag: (b: LibraryBook, t: string) => void;
  onRemoveTag: (b: LibraryBook, t: string) => void;
  onFolder: (b: LibraryBook, folderId: string) => void;
  onUnfile: (b: LibraryBook) => void;
  message: string;
}): React.JSX.Element | null {
  const {palette: p} = useSettings();
  const [tagInput, setTagInput] = useState('');
  const [pickFolder, setPickFolder] = useState(false);
  if (!book) return null;
  const fk = formatKey(book.format);
  const cap = FORMAT_CAPABILITIES[fk];
  const inFolders = folders.filter(f => (book.folderIds || []).includes(f.id));
  const go = (screen: 'bookDetail' | 'bookSearch' | 'textEditor' | 'deleteBook') => {
    onClose();
    openNativeScreen(screen, {bookId: book.id});
  };
  const textual = fk === 'TXT' || fk === 'MD' || fk === 'EPUB';
  return (
    <Sheet visible onClose={() => { setPickFolder(false); onClose(); }}>
      <View style={styles.detailHead}>
        <Cover book={book} size="lg" />
        <View style={styles.flex}>
          <Text style={[styles.detailTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={3}>{book.title}</Text>
          <Text style={[styles.detailAuthor, {color: p.ink2}]}>{book.author || '佚名'}</Text>
          <View style={styles.detailPill}><FormatPill format={book.format} /></View>
          <Text style={[styles.detailMeta, {color: p.muted}]}>加入 {relativeTime(book.added)} · 上次阅读 {relativeTime(book.opened)}</Text>
          <View style={styles.detailProgress}>
            <View style={styles.flex}><ProgressBar value={book.progress} height={5} /></View>
            <Text style={[styles.detailPct, {color: p.ink2}]}>{pct(book.progress)}</Text>
          </View>
        </View>
      </View>
      <View style={styles.detailButtons}>
        <Pressable
          accessibilityRole="button"
          onPress={() => onOpen(book)}
          style={({pressed}) => [styles.primaryBtn, styles.flex, {backgroundColor: pressed ? p.cloth2 : p.cloth}]}
        >
          <Icon name="BookOpen" size={16} color={p.onAccent} />
          <Text style={[styles.primaryBtnText, {color: p.onAccent}]}>{book.progress > 0 ? '继续阅读' : '开始阅读'}</Text>
        </Pressable>
        <OutlineButton
          icon="Star"
          label={book.favorite ? '已收藏' : '收藏'}
          active={book.favorite}
          onPress={() => onFavorite(book, !book.favorite)}
        />
      </View>

      {message ? <Notice>{message}</Notice> : null}
      <Text style={[styles.sheetLabel, {color: p.ink2}]}>标签</Text>
      <View style={styles.tagWrap}>
        {(book.tags || []).map(t => (
          <Pressable key={t} accessibilityRole="button" accessibilityLabel={`移除标签 ${t}`} onPress={() => onRemoveTag(book, t)} style={[styles.tag, {backgroundColor: p.warmSoft}]}>
            <Icon name="Tag" size={12} color={p.seal} />
            <Text style={[styles.tagText, {color: p.seal}]}>{t}</Text>
            <Icon name="X" size={12} color={p.seal} />
          </Pressable>
        ))}
        <View style={[styles.tagInput, {backgroundColor: p.paper2}]}>
          <TextInput
            value={tagInput}
            onChangeText={setTagInput}
            placeholder="添加标签"
            placeholderTextColor={p.muted}
            maxLength={32}
            returnKeyType="done"
            onSubmitEditing={() => { if (tagInput.trim()) { onAddTag(book, tagInput.trim()); setTagInput(''); } }}
            style={[styles.tagInputText, {color: p.ink}]}
          />
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="添加标签"
          disabled={!tagInput.trim()}
          onPress={() => { onAddTag(book, tagInput.trim()); setTagInput(''); }}
          style={[styles.tag, {backgroundColor: tagInput.trim() ? p.cloth : p.paper2}]}
        >
          <Icon name="Plus" size={12} color={tagInput.trim() ? p.onAccent : p.muted} />
          <Text style={[styles.tagText, {color: tagInput.trim() ? p.onAccent : p.muted, fontWeight: '600'}]}>添加</Text>
        </Pressable>
      </View>

      <Text style={[styles.sheetLabel, {color: p.ink2}]}>文件夹</Text>
      <View style={styles.tagWrap}>
        {inFolders.length === 0 ? <Text style={[styles.tagText, {color: p.muted}]}>未归入文件夹</Text> : null}
        {inFolders.map(f => (
          <View key={f.id} style={[styles.tag, {backgroundColor: p.accentSoft}]}>
            <Icon name="Folder" size={12} color={p.cloth} />
            <Text style={[styles.tagText, {color: p.cloth}]}>{f.name}</Text>
          </View>
        ))}
        <Pressable onPress={() => setPickFolder(v => !v)} style={[styles.tag, {borderWidth: 1, borderColor: p.line2}]}>
          <Icon name={pickFolder ? 'ChevronUp' : 'FolderPlus'} size={12} color={p.ink2} />
          <Text style={[styles.tagText, {color: p.ink2}]}>{pickFolder ? '收起' : '归入'}</Text>
        </Pressable>
        {inFolders.length ? (
          <Pressable onPress={() => onUnfile(book)} style={[styles.tag, {borderWidth: 1, borderColor: p.line2}]}>
            <Text style={[styles.tagText, {color: p.ink2}]}>移出全部文件夹</Text>
          </Pressable>
        ) : null}
      </View>
      {pickFolder ? (
        <View style={[styles.tagWrap, styles.pickWrap]}>
          {folders.length === 0 ? <Text style={[styles.tagText, {color: p.muted}]}>还没有文件夹，可在「我的藏书 · 文件夹」里新建。</Text> : null}
          {folders.map(f => (
            <Chip key={f.id} label={f.name} onPress={() => { setPickFolder(false); onFolder(book, f.id); }} />
          ))}
        </View>
      ) : null}

      <Text style={[styles.sheetLabel, {color: p.ink2}]}>本格式可用工具</Text>
      <View style={styles.tagWrap}>
        {cap.tools.map(t => (
          <View key={t} style={[styles.tag, {backgroundColor: p.paper2}]}>
            <Text style={[styles.tagText, {color: p.ink2}]}>{t}</Text>
          </View>
        ))}
      </View>
      <Text style={[styles.capLine, {color: p.muted}]}>{cap.note}</Text>

      <View style={styles.detailActions}>
        <Group>
          {textual ? <ActionRow icon="Search" title="书内查找" detail="在原生检索页搜索全文" onPress={() => go('bookSearch')} /> : null}
          {textual ? (
            <ActionRow icon="Headphones" title="朗读本书" detail="从上次章节开始，播放条可在各页控制" onPress={() => { onClose(); safeNativeCall<void>(() => OpenLeafNativeModule.playBookTts(book.id), undefined); }} />
          ) : null}
          {fk === 'TXT' || fk === 'MD' ? <ActionRow icon="Edit3" title="编辑正文" detail="原生文本编辑器" onPress={() => go('textEditor')} /> : null}
          <ActionRow icon="Info" title="编辑书籍信息" detail="书名、作者、简介、封面（原生详情页）" onPress={() => go('bookDetail')} />
          <ActionRow icon="Trash2" title="删除本书" detail="在原生页确认后移除" danger onPress={() => go('deleteBook')} />
        </Group>
      </View>
    </Sheet>
  );
}

const styles = StyleSheet.create({
  root: {flex: 1},
  scroll: {paddingBottom: 24},
  scrollBatch: {paddingBottom: 96},
  flex: {flex: 1},
  row: {flexDirection: 'row', alignItems: 'center', gap: 8},
  rowBetween: {justifyContent: 'space-between', marginTop: 10},
  card: {borderRadius: 16, borderWidth: 1},
  section: {paddingHorizontal: 16, marginTop: 20},

  toolCard: {marginHorizontal: 16, padding: 9, borderRadius: 14, borderWidth: 1},
  search: {flex: 1, flexDirection: 'row', alignItems: 'center', gap: 8, height: 38, borderRadius: 11, paddingHorizontal: 10},
  searchInput: {flex: 1, fontSize: 13.5, paddingVertical: 0, includeFontPadding: false},
  outlineBtn: {flexDirection: 'row', alignItems: 'center', gap: 5, height: 40, paddingHorizontal: 9, borderRadius: 11, borderWidth: 1},
  outlineText: {fontSize: 12, fontWeight: '600'},
  readError: {marginHorizontal: 16, gap: 6},
  loadingCard: {marginHorizontal: 16, marginTop: 16, padding: 16, borderRadius: 14, borderWidth: 1, flexDirection: 'row', alignItems: 'center', gap: 12},
  loadingIcon: {width: 40, height: 40, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  loadingCopy: {flex: 1, gap: 4},
  loadingTitle: {fontSize: 15, fontWeight: '700'},
  loadingText: {fontSize: 13, lineHeight: 19},
  retryButton: {alignSelf: 'flex-start', flexDirection: 'row', alignItems: 'center', gap: 6, minHeight: 40, paddingHorizontal: 12, borderWidth: 1, borderRadius: 10},
  retryText: {fontSize: 12, fontWeight: '600'},

  recentHead: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8},
  recentHeadLeft: {flexDirection: 'row', alignItems: 'center', gap: 6},
  recentLabel: {fontSize: 13.5, fontWeight: '700', letterSpacing: 0.4},
  recentWhen: {fontSize: 11.5, fontVariant: ['tabular-nums']},
  recentCard: {padding: 14},
  recentMain: {flexDirection: 'row', gap: 13, alignItems: 'flex-start'},
  recentMetaTop: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8},
  recentPctInline: {fontSize: 12, fontWeight: '700', fontVariant: ['tabular-nums']},
  recentTitle: {fontSize: 17, fontWeight: '700', marginTop: 6, lineHeight: 22},
  recentAuthor: {fontSize: 12.5, marginTop: 3},
  recentBarWrap: {marginTop: 12},
  recentActions: {flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 12},
  primaryBtn: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 6, height: 40, paddingHorizontal: 16, borderRadius: 11},
  primaryBtnText: {fontSize: 13.5, fontWeight: '600'},
  textBtn: {height: 40, paddingHorizontal: 14, borderRadius: 11, borderWidth: 1, alignItems: 'center', justifyContent: 'center'},
  textBtnText: {fontSize: 13, fontWeight: '600'},
  othersWrap: {marginTop: 12, paddingTop: 10, borderTopWidth: 1, marginHorizontal: -14},
  others: {flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 14},
  othersLabel: {fontSize: 11, fontWeight: '600'},
  otherPill: {flexDirection: 'row', alignItems: 'center', gap: 7, paddingLeft: 5, paddingRight: 10, paddingVertical: 4, borderRadius: 10, borderWidth: 1},
  otherTitle: {fontSize: 12, fontWeight: '500', maxWidth: 112},
  otherPct: {fontSize: 11, fontWeight: '600', fontVariant: ['tabular-nums']},

  emptyCard: {marginHorizontal: 16, marginTop: 20, padding: 20, borderRadius: 16, borderWidth: 1, gap: 10, alignItems: 'flex-start'},
  emptyIcon: {width: 40, height: 40, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  emptyTitle: {fontSize: 18, fontWeight: '700'},
  emptyText: {fontSize: 13, lineHeight: 20},

  sectionHead: {flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 10, paddingHorizontal: 16, marginTop: 20},
  sectionTitle: {fontSize: 17, fontWeight: '700'},
  tabs: {flexDirection: 'row', padding: 3, borderRadius: 11, borderWidth: 1, gap: 2},
  tabItem: {flexDirection: 'row', alignItems: 'center', gap: 4, paddingHorizontal: 10, paddingVertical: 5, borderRadius: 8},
  tabText: {fontSize: 12.5},
  tabCount: {fontSize: 11, fontVariant: ['tabular-nums']},
  filterRow: {paddingHorizontal: 16, marginTop: 10, marginBottom: 12},
  filterNote: {fontSize: 12},
  clearLink: {fontSize: 12, fontWeight: '600'},
  dropdown: {flexDirection: 'row', alignItems: 'center', gap: 5, height: 32, paddingHorizontal: 10, borderRadius: 9, borderWidth: 1},
  dropdownText: {fontSize: 12.5, fontWeight: '500'},
  viewToggleBtn: {width: 32, height: 32, borderRadius: 9, borderWidth: 1, alignItems: 'center', justifyContent: 'center'},
  crumb: {flexDirection: 'row', alignItems: 'center', gap: 6, marginHorizontal: 16, marginBottom: 12, paddingHorizontal: 10, paddingVertical: 8, borderRadius: 12, borderWidth: 1},
  crumbBack: {flexDirection: 'row', alignItems: 'center', gap: 2},
  crumbLink: {fontSize: 13, fontWeight: '600'},
  crumbName: {flexShrink: 1, fontSize: 13, fontWeight: '700'},
  crumbCount: {fontSize: 12, fontVariant: ['tabular-nums']},

  grid: {flexDirection: 'row', flexWrap: 'wrap', paddingHorizontal: gridInset},
  gridItem: {paddingHorizontal: 5, marginBottom: 16},
  gridItemPressed: {opacity: 0.82},
  gridCoverWrap: {borderRadius: 9, borderWidth: 2, borderColor: 'transparent', padding: 0},
  gridTitle: {fontSize: 12.5, lineHeight: 16.5, fontWeight: '600', marginTop: 6, minHeight: 33},
  gridFooter: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginTop: 2, gap: 4},
  gridStatusText: {flex: 1, fontSize: 11, fontVariant: ['tabular-nums']},
  gridMoreBtn: {paddingVertical: 1, paddingHorizontal: 2},
  gridPct: {fontSize: 11, fontVariant: ['tabular-nums']},
  moreRow: {alignItems: 'center', paddingVertical: 14},
  moreText: {fontSize: 12},
  check: {position: 'absolute', top: 6, left: 6, width: 22, height: 22, borderRadius: 11, borderWidth: 1, alignItems: 'center', justifyContent: 'center'},
  listRow: {flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 12, paddingVertical: 10, borderBottomWidth: StyleSheet.hairlineWidth},
  listCheck: {width: 22, height: 22},
  listTitleRow: {flexDirection: 'row', alignItems: 'center', gap: 4},
  listTitle: {flexShrink: 1, fontSize: 14, fontWeight: '600'},
  listMeta: {fontSize: 12, marginTop: 2},
  listBottom: {flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 6},
  fmtTag: {paddingHorizontal: 7, paddingVertical: 2, borderRadius: 6},
  fmtTagText: {fontSize: 11, fontWeight: '700'},

  folderCell: {width: '50%', paddingHorizontal: 6, marginBottom: 12},
  folderCard: {flexDirection: 'row', alignItems: 'flex-start', gap: 6, padding: 12, minHeight: 112},
  folderIcon: {width: 32, height: 32, borderRadius: 9, alignItems: 'center', justifyContent: 'center'},
  folderName: {fontSize: 14, fontWeight: '700', marginTop: 10},
  folderCount: {fontSize: 12, marginTop: 2, fontVariant: ['tabular-nums']},
  stack: {flexDirection: 'row', paddingTop: 2},
  stackItem: {position: 'relative'},
  stackEmpty: {width: 40, height: 56, borderRadius: 4, borderWidth: 1, borderStyle: 'dashed', alignItems: 'center', justifyContent: 'center'},
  newFolder: {minHeight: 112, borderRadius: 16, borderWidth: 1.5, borderStyle: 'dashed', flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 6},
  newFolderText: {fontSize: 14, fontWeight: '600'},

  batchBar: {
    position: 'absolute', left: 10, right: 10, bottom: 8, flexDirection: 'row', alignItems: 'center', gap: 6,
    paddingHorizontal: 12, paddingVertical: 8, borderWidth: 1, borderRadius: 16,
    shadowColor: '#1E201D', shadowOpacity: 0.14, shadowRadius: 14, shadowOffset: {width: 0, height: 4}, elevation: 6,
  },
  batchGridCard: {
    position: 'absolute', left: 16, right: 16, bottom: 12, borderWidth: 1, borderRadius: 20,
    paddingHorizontal: 12, paddingTop: 10, paddingBottom: 12,
    shadowColor: '#1E201D', shadowOpacity: 0.16, shadowRadius: 18, shadowOffset: {width: 0, height: 6}, elevation: 8,
  },
  batchHeaderRow: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 6, marginBottom: 8},
  batchGrid: {flexDirection: 'row', flexWrap: 'wrap'},
  batchCell: {width: '25%', alignItems: 'center', justifyContent: 'center', paddingVertical: 10, borderRadius: 12, gap: 5},
  batchCellLabel: {fontSize: 12, fontWeight: '500'},
  batchCount: {fontSize: 13, fontWeight: '700'},
  batchLink: {fontSize: 13, fontWeight: '600'},
  searchDivider: {width: 1, height: 16, marginHorizontal: 4},
  crumbEditBtn: {flexDirection: 'row', alignItems: 'center', gap: 4, paddingHorizontal: 10, paddingVertical: 5, borderRadius: 9, borderWidth: 1},
  collageCard: {aspectRatio: 0.78, borderRadius: 14, borderWidth: 1, padding: 8, justifyContent: 'center'},
  collageGrid: {flex: 1, flexDirection: 'row', flexWrap: 'wrap', gap: 6, alignContent: 'space-between', justifyContent: 'space-between'},
  collageSlot: {width: '47%', height: '47%', borderRadius: 6, overflow: 'hidden', alignItems: 'center', justifyContent: 'center'},
  collageCenter: {alignItems: 'center', justifyContent: 'center'},
  collageAdd: {borderStyle: 'dashed', borderWidth: 1.5},
  folderFooterRow: {flexDirection: 'row', alignItems: 'flex-start', gap: 4, marginTop: 8, paddingHorizontal: 2},
  collageTitle: {fontSize: 14, fontWeight: '600'},
  folderLocation: {fontSize: 11, lineHeight: 15, marginTop: 2},
  folderEditTrigger: {padding: 4},
  pasteBody: {paddingHorizontal: 16, gap: 12, paddingBottom: 8},
  pasteInputWrap: {flex: 0},
  pasteAreaWrap: {borderRadius: 12, paddingHorizontal: 12, paddingVertical: 10, minHeight: 160},
  pasteArea: {fontSize: 14, lineHeight: 21, minHeight: 140},
  pasteActions: {flexDirection: 'row', alignItems: 'center', gap: 10, marginTop: 4},

  sheetPad: {flexDirection: 'row', gap: 8, paddingHorizontal: 16, paddingBottom: 12, alignItems: 'center'},
  sheetPadH: {paddingHorizontal: 16},
  sheetNote: {marginTop: 12},
  input: {flex: 1, borderRadius: 12, paddingHorizontal: 12},
  inputText: {fontSize: 14, paddingVertical: 9},
  detailHead: {flexDirection: 'row', gap: 16, paddingHorizontal: 18, paddingTop: 10},
  detailTitle: {fontSize: 20, fontWeight: '700'},
  detailAuthor: {fontSize: 13, marginTop: 4},
  detailPill: {flexDirection: 'row', marginTop: 8},
  detailMeta: {fontSize: 11, marginTop: 8},
  detailProgress: {flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 10},
  detailPct: {fontSize: 12, fontVariant: ['tabular-nums'], width: 36, textAlign: 'right'},
  detailButtons: {flexDirection: 'row', alignItems: 'center', gap: 10, paddingHorizontal: 18, marginTop: 16},
  detailActions: {marginTop: 10},
  sheetLabel: {fontSize: 12, fontWeight: '600', paddingHorizontal: 18, marginTop: 16, marginBottom: 8},
  tagWrap: {flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 8, paddingHorizontal: 18},
  pickWrap: {marginTop: 8},
  tag: {flexDirection: 'row', alignItems: 'center', gap: 4, paddingHorizontal: 10, paddingVertical: 5, borderRadius: 999},
  tagText: {fontSize: 12},
  tagInput: {minWidth: 110, borderRadius: 999, paddingHorizontal: 10},
  tagInputText: {fontSize: 12, paddingVertical: 4},
  capLine: {fontSize: 11, paddingHorizontal: 18, marginTop: 8},
});
