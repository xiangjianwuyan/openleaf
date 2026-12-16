import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {Alert, AppState, Image, Modal, Pressable, ScrollView, type ScrollViewInstance, StyleSheet, Text, TextInput, View} from 'react-native';
import OpenLeafNativeModule, {
  type ExploreComic,
  type ExplorePart,
  type ExploreResult,
  type ExploreSource,
  type Overview,
  type VeneraIndexEntry,
} from '../specs/OpenLeafNativeModule';
import {Notice} from '../components/Chrome';
import Icon, {type IconName} from '../components/Icon';
import BookCover from '../components/BookCover';
import {sortBooks, useLibrary} from '../library';
import {
  aspectForChannel,
  buildSearchSummary,
  createExploreSearch,
  gridColumnsForChannel,
  parseDirectUrl,
  sourceBadgeTone,
  sourceMonogram,
  type ExploreChannelId,
  type ExploreItem as Item,
  type SearchSection,
} from '../exploreLogic';
import {openNativeScreen} from '../native';
import {FONTS, SHADOW, safeNativeCall, safeNativeCallAsync, useSettings} from '../theme';

/**
 * 探索页（借鉴 Hentai-Park 发现页暖纸编辑风与多源书架架构）：
 * 顶部衬线标题栏 + 双筛选胶囊（来源范围 / 媒体类型）+ 胶囊聚合搜索框（支持粘贴链接直达网页阅读）
 * → 横向方圆频道磁贴（「全部频道」）→ 频道域头（切换源 / 网格列表切换 / 管理）
 * → 来源书架头（站点首字母徽章 + 眼睛显隐暂停自动加载 + 进入/搜索）→ 分类标签 → 3 列封面书架 / 详情列表 + {{page}} 分页。
 * 所有内容严格来自用户导入的外置源（Legado / Venera / OpenLeaf 媒体 JSON 源包 / OPDS）；不内置任何硬编码演示数据。
 */
type Channel = ExploreChannelId;
type SourceKey = keyof Overview['sources'];
type SortKey = 'default' | 'az';
type LayoutMode = 'grid' | 'list';

const CHANNELS: {id: Channel; label: string; icon: IconName; source?: SourceKey}[] = [
  {id: 'BOOK', label: '图书', icon: 'BookOpen', source: 'books'},
  {id: 'COMIC', label: '漫画', icon: 'Image', source: 'comics'},
  {id: 'AUDIO', label: '音频', icon: 'Headphones', source: 'music'},
  {id: 'VIDEO', label: '视频', icon: 'Film', source: 'video'},
  {id: 'OPDS', label: 'OPDS', icon: 'Rss', source: 'opds'},
  {id: 'WEB', label: '网页', icon: 'Globe'},
];

const CHANNEL_KIND: Record<Exclude<Channel, 'WEB'>, string> = {
  BOOK: 'books',
  COMIC: 'comics',
  AUDIO: 'music',
  VIDEO: 'video',
  OPDS: 'opds',
};

const CHANNEL_NATIVE: Record<Exclude<Channel, 'WEB'>, {hint: string; open: () => void}> = {
  BOOK: {hint: '管理 Legado 书源', open: () => openNativeScreen('legado')},
  COMIC: {hint: '管理漫画来源', open: () => openNativeScreen('mediaSources', {kind: 'comics'})},
  AUDIO: {hint: '管理音频来源', open: () => openNativeScreen('mediaSources', {kind: 'music'})},
  VIDEO: {hint: '管理视频来源', open: () => openNativeScreen('mediaSources', {kind: 'video'})},
  OPDS: {hint: '打开 OPDS 目录', open: () => openNativeScreen('catalog')},
};

const SORTS: {id: SortKey; label: string}[] = [
  {id: 'default', label: '综合排序'},
  {id: 'az', label: 'A→Z'},
];

const errorText = (error: unknown) => (error instanceof Error ? error.message : String(error));

function httpsOrigin(value: string): string | null {
  if (value.length > 4096 || /[\s\\]/.test(value)) return null;
  const match = /^(https:\/\/[^/?#@]+)(?:[/?]|$)/i.exec(value);
  return match && !value.includes('#') ? match[1] : null;
}

export default function ExploreScreen(): React.JSX.Element {
  const {palette: p} = useSettings();
  const {library} = useLibrary();
  const recentBooks = useMemo(
    () => sortBooks(library.books.filter(book => book.opened > 0), 'lastRead').slice(0, 8),
    [library.books],
  );
  const scrollRef = useRef<ScrollViewInstance>(null);
  const [channel, setChannel] = useState<Channel>('BOOK');
  const [counts, setCounts] = useState<Overview['sources'] | null>(null);
  const [countsError, setCountsError] = useState(false);

  const [sources, setSources] = useState<ExploreSource[] | null>(null);
  const [sourcesError, setSourcesError] = useState('');
  const [sourceId, setSourceId] = useState('');
  const [sourcePickerOpen, setSourcePickerOpen] = useState(false);
  const [channelPickerOpen, setChannelPickerOpen] = useState(false);

  // 借鉴 Hentai-Park ShelfToggle：隐藏指定来源书架并停止自动加载，节省流量与首屏干扰
  const [hiddenSources, setHiddenSources] = useState<Record<string, boolean>>({});
  const [layoutMode, setLayoutMode] = useState<LayoutMode>('grid');

  const [sourceParts, setSourceParts] = useState<{id: string; rows: ExplorePart[]} | null>(null);
  const [partIndex, setPartIndex] = useState<number>(0);
  const [items, setItems] = useState<Item[]>([]);
  const [page, setPage] = useState(1);
  const [maxPage, setMaxPage] = useState(1);
  const [busy, setBusy] = useState('');
  const [feedError, setFeedError] = useState('');

  const [searchOpen, setSearchOpen] = useState(false);
  const [searchHistory, setSearchHistory] = useState<string[]>([]);
  const [manageOpen, setManageOpen] = useState(false);
  const [detail, setDetail] = useState<{sourceId: string; engine: string; item: Item} | null>(null);
  const [webUrl, setWebUrl] = useState('');
  const [toast, setToast] = useState('');

  const sourceSeq = useRef(0);
  const feedSeq = useRef(0);
  const toastTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  const flash = useCallback((text: string) => {
    setToast(text);
    if (toastTimer.current) clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToast(current => (current === text ? '' : current)), 1800);
  }, []);

  useEffect(() => () => { if (toastTimer.current) clearTimeout(toastTimer.current); }, []);

  const loadCounts = useCallback(async () => {
    try {
      const o = await safeNativeCallAsync(() => OpenLeafNativeModule.getOverview());
      setCounts(o?.sources ?? {});
      setCountsError(false);
    } catch {
      setCountsError(true);
    }
  }, []);

  const kind = channel === 'WEB' ? null : CHANNEL_KIND[channel];

  const loadSources = useCallback(async () => {
    if (!kind) {
      setSources([]);
      setSourcesError('');
      return;
    }
    const mine = ++sourceSeq.current;
    setSources(null);
    setSourcesError('');
    try {
      const rows = await OpenLeafNativeModule.listExploreSources(kind);
      if (mine !== sourceSeq.current) return;
      setSources(rows.filter(row => row.engine !== 'venera-index'));
    } catch (e) {
      if (mine === sourceSeq.current) {
        setSources([]);
        setSourcesError(errorText(e));
      }
    }
  }, [kind]);

  useEffect(() => {
    void loadCounts();
    const sub = AppState.addEventListener('change', s => {
      if (s === 'active') {
        void loadCounts();
        void loadSources();
      }
    });
    return () => sub.remove();
  }, [loadCounts, loadSources]);

  useEffect(() => {
    void loadSources();
  }, [loadSources]);

  const source = useMemo(
    () => sources?.find(row => row.id === sourceId) ?? sources?.[0] ?? null,
    [sources, sourceId],
  );

  useEffect(() => {
    if (source && source.id !== sourceId) setSourceId(source.id);
  }, [source, sourceId]);

  const sourceHidden = source ? !!hiddenSources[source.id] : false;
  const parts = sourceParts && sourceParts.id === source?.id ? sourceParts.rows : null;

  /** 切换来源时加载该源自带的分类/榜单标签。 */
  useEffect(() => {
    // 切源时先作废旧请求，不能把上个来源的分区编号用于新来源。
    feedSeq.current++;
    setBusy('');
    setSourceParts(null);
    setPartIndex(0);
    setItems([]);
    setPage(1);
    setMaxPage(1);
    setFeedError('');
    if (!source || sourceHidden) return;
    let live = true;
    void (async () => {
      try {
        const rows = await OpenLeafNativeModule.listExploreParts(source.id);
        if (!live) return;
        setSourceParts({id: source.id, rows});
        setPartIndex(rows[0]?.index ?? 0);
      } catch (e) {
        if (live) {
          setSourceParts({id: source.id, rows: []});
          setFeedError(errorText(e));
        }
      }
    })();
    return () => { live = false; };
  }, [source?.id, sourceHidden]);

  const activePart = useMemo(
    () => parts?.find(row => row.index === partIndex) ?? parts?.[0] ?? null,
    [parts, partIndex],
  );

  /** 加载当前分类的指定页（支持 {{page}} / {page} 分页）。 */
  const loadFeed = useCallback(async (targetPart: ExplorePart, wantedPage: number) => {
    if (!source) return;
    const mine = ++feedSeq.current;
    setBusy(`正在加载「${targetPart.title}」第 ${wantedPage} 页…`);
    setFeedError('');
    try {
      const data = await OpenLeafNativeModule.loadExplorePart(source.id, targetPart.index, wantedPage);
      if (mine !== feedSeq.current) return;
      const rows: Item[] = (data?.items ?? []).map(item => ({
        ...item,
        sourceId: source.id,
        sourceName: source.name,
        engine: source.engine,
        partTitle: targetPart.title,
      }));
      setItems(rows);
      setPage(wantedPage);
      setMaxPage(Math.max(wantedPage, data?.maxPage ?? 1));
    } catch (e) {
      if (mine === feedSeq.current) {
        setFeedError(errorText(e));
        setItems([]);
      }
    } finally {
      if (mine === feedSeq.current) setBusy('');
    }
  }, [source]);

  useEffect(() => {
    if (!source || !activePart || sourceHidden) return;
    void loadFeed(activePart, 1);
  }, [source?.id, activePart?.index, sourceHidden, loadFeed]);

  const meta = CHANNELS.find(c => c.id === channel) ?? CHANNELS[0];
  const countOf = (c: (typeof CHANNELS)[number]): number | null =>
    c.source ? (counts ? counts[c.source] ?? 0 : null) : null;
  const count = countOf(meta);
  const hasSources = (sources?.length ?? 0) > 0;
  const unconfigured = meta.id !== 'WEB' && meta.id !== 'OPDS' && sources !== null && !hasSources && (count === 0 || count === null);

  const manageAction = () => {
    if (channel === 'COMIC') {
      setManageOpen(true);
      return;
    }
    if (meta.id !== 'WEB') CHANNEL_NATIVE[meta.id].open();
  };

  const openItem = (item: Item) => {
    if (item.engine === 'legado' || item.engine === 'venera' || channel === 'COMIC') {
      setDetail({sourceId: item.sourceId, engine: item.engine, item});
      return;
    }
    if (channel === 'AUDIO' || channel === 'VIDEO') {
      openNativeScreen('mediaSources', {
        action: 'openItem', kind: channel === 'AUDIO' ? 'music' : 'video',
        sourceId: item.sourceId, itemId: item.id, title: item.title,
      });
      return;
    }
    openNativeScreen('legado', {query: item.title});
  };

  const recordSearch = (term: string) => {
    const clean = term.trim();
    if (!clean) return;
    setSearchHistory(prev => [clean, ...prev.filter(x => x !== clean)].slice(0, 12));
  };

  const toggleSourceVisibility = (id: string, name: string) => {
    setHiddenSources(prev => {
      const nextHidden = !prev[id];
      flash(nextHidden ? `已隐藏「${name}」预览` : `已恢复「${name}」预览`);
      return {...prev, [id]: nextHidden};
    });
  };

  const scopeLabel = meta.id === 'WEB'
    ? '网页直达'
    : source?.name ?? (sources && sources.length > 1 ? `全部 ${sources.length} 源` : '全部');

  const coverAspect = aspectForChannel(channel);
  const gridCols = gridColumnsForChannel(channel);

  return (
    <View style={[styles.root, {backgroundColor: p.paper}]}>
      <ScrollView ref={scrollRef} contentContainerStyle={styles.scroll} keyboardShouldPersistTaps="handled">
        {/* 1. 顶部暖纸编辑风标题栏（对标 Hentai-Park PageHeader：左侧衬线大标题 + 右侧轻量工具按钮） */}
        <View style={styles.topBar}>
          <Text accessibilityRole="header" style={[styles.brandTitle, {color: p.ink, fontFamily: FONTS.serif}]}>
            探索
          </Text>
          <View style={styles.topActions}>
            {meta.id !== 'WEB' ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="管理来源"
                onPress={manageAction}
                style={({pressed}) => [styles.topToolBtn, pressed ? styles.pressed : null]}
              >
                <Icon name="SlidersHorizontal" size={16} color={p.ink2} />
                <Text style={[styles.topToolText, {color: p.ink2}]}>源管理</Text>
              </Pressable>
            ) : null}
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="刷新探索内容"
              onPress={() => {
                void loadCounts();
                if (activePart && !sourceHidden) void loadFeed(activePart, page);
                else void loadSources();
                flash('正在刷新');
              }}
              style={({pressed}) => [styles.topToolBtn, pressed ? styles.pressed : null]}
            >
              <Icon name="RefreshCw" size={16} color={p.ink2} />
              <Text style={[styles.topToolText, {color: p.ink2}]}>刷新</Text>
            </Pressable>
          </View>
        </View>

        {/* 2. 双筛选胶囊下拉（对标 Hentai-Park「内容范围 / 媒体类型」并排下拉卡） */}
        <View style={styles.filterRow}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="选择来源范围"
            onPress={() => {
              if (meta.id === 'WEB') {
                setChannelPickerOpen(true);
              } else if (hasSources) {
                setSourcePickerOpen(true);
              } else {
                manageAction();
              }
            }}
            style={({pressed}) => [
              styles.filterCard,
              {backgroundColor: p.card, borderColor: p.line},
              pressed ? styles.pressed : null,
            ]}
          >
            <Text style={[styles.filterLabel, {color: p.muted}]}>来源范围</Text>
            <Text style={[styles.filterValue, {color: p.ink}]} numberOfLines={1}>
              {scopeLabel}
            </Text>
            <Icon name="ChevronDown" size={15} color={p.ink2} />
          </Pressable>

          <Pressable
            accessibilityRole="button"
            accessibilityLabel="选择媒体类型"
            onPress={() => setChannelPickerOpen(true)}
            style={({pressed}) => [
              styles.filterCard,
              {backgroundColor: p.card, borderColor: p.line},
              pressed ? styles.pressed : null,
            ]}
          >
            <Text style={[styles.filterLabel, {color: p.muted}]}>媒体类型</Text>
            <Text style={[styles.filterValue, {color: p.ink}]} numberOfLines={1}>
              {meta.label}
            </Text>
            <Icon name="ChevronDown" size={15} color={p.ink2} />
          </Pressable>
        </View>

        {/* 3. 通栏胶囊搜索框 + 聚合搜索范围摘要（对标 Hentai-Park ParkSearchField） */}
        <View style={styles.searchSection}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="打开聚合搜索"
            onPress={() => setSearchOpen(true)}
            style={({pressed}) => [
              styles.searchPill,
              {backgroundColor: p.card, borderColor: p.line},
              pressed ? styles.pressed : null,
            ]}
          >
            <Icon name="Search" size={17} color={p.muted} />
            <Text style={[styles.searchPlaceholder, {color: p.muted}]} numberOfLines={1}>
              搜索作品、作者，或粘贴网页链接
            </Text>
          </Pressable>
          <Text style={[styles.searchScopeHint, {color: p.muted}]} numberOfLines={1}>
            {buildSearchSummary(scopeLabel, meta.label)}
          </Text>
        </View>

        {recentBooks.length ? (
          <View style={styles.recentSection}>
            <View style={styles.sectionHeadRow}>
              <Text style={[styles.sectionHeading, {color: p.ink, fontFamily: FONTS.serif}]}>最近阅读</Text>
              <Icon name="Clock" size={16} color={p.muted} />
            </View>
            <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.recentStrip}>
              {recentBooks.map(book => (
                <Pressable
                  key={book.id}
                  accessibilityRole="button"
                  accessibilityLabel={`继续阅读 ${book.title}，已读 ${Math.round(book.progress * 100)}%`}
                  onPress={() => safeNativeCall(() => OpenLeafNativeModule.openReader(book.id), undefined)}
                  style={({pressed}) => [styles.recentBook, pressed ? styles.pressed : null]}
                >
                  <BookCover
                    id={book.id}
                    title={book.title}
                    author={book.author}
                    format={book.format}
                    coverPath={book.coverPath}
                    size="md"
                    showFormat={false}
                    progress={book.progress}
                    progressColor={p.cloth}
                  />
                  <Text style={[styles.recentBookTitle, {color: p.ink}]} numberOfLines={2}>{book.title}</Text>
                  <Text style={[styles.recentBookProgress, {color: p.muted}]}>{Math.round(book.progress * 100)}%</Text>
                </Pressable>
              ))}
            </ScrollView>
          </View>
        ) : null}

        {/* 4. 「全部频道」横向方圆磁贴行（对标 Hentai-Park「全部站点」+ 查看全部 >） */}
        <View style={styles.sectionHeadRow}>
          <Text style={[styles.sectionHeading, {color: p.ink, fontFamily: FONTS.serif}]}>全部频道</Text>
          <Pressable
            accessibilityRole="button"
            onPress={() => setChannelPickerOpen(true)}
            style={({pressed}) => [styles.sectionLinkBtn, pressed ? styles.pressed : null]}
          >
            <Text style={[styles.sectionLinkText, {color: p.seal}]}>查看全部</Text>
            <Icon name="ChevronRight" size={15} color={p.seal} />
          </Pressable>
        </View>

        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.tileStrip}>
          {CHANNELS.map(c => {
            const on = c.id === channel;
            const n = countOf(c);
            return (
              <Pressable
                key={c.id}
                accessibilityRole="tab"
                accessibilityState={{selected: on}}
                onPress={() => {
                  setChannel(c.id);
                  setSourceId('');
                }}
                style={({pressed}) => [
                  styles.channelTile,
                  SHADOW.card,
                  on
                    ? {backgroundColor: p.card, borderColor: p.seal}
                    : {backgroundColor: p.card, borderColor: p.line},
                  pressed ? styles.pressed : null,
                ]}
              >
                <View style={[styles.tileIconWrap, on ? {backgroundColor: p.warmSoft} : null]}>
                  <Icon name={c.icon} size={20} color={on ? p.seal : p.ink2} />
                </View>
                <Text style={[styles.tileLabel, {color: on ? p.ink : p.ink2, fontWeight: on ? '600' : '500'}]}>
                  {c.label}
                </Text>
                {n !== null && n > 0 ? (
                  <Text style={[styles.tileCount, {color: on ? p.seal : p.muted}]}>{n}</Text>
                ) : null}
              </Pressable>
            );
          })}
        </ScrollView>

        {countsError ? (
          <View style={styles.padded}>
            <Notice tone="warn">来源数量读取失败，点击右上角「源管理」仍可查看。</Notice>
          </View>
        ) : null}

        {/* 5. 当前频道域内容区（对标 Hentai-Park 域头 + 分隔线 + 来源书架） */}
        <View style={styles.domainHeadRow}>
          <Text style={[styles.domainTitle, {color: p.ink, fontFamily: FONTS.serif}]}>{meta.label}</Text>
          <View style={styles.domainActions}>
            {hasSources ? (
              <>
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel="切换展示来源"
                  onPress={() => setSourcePickerOpen(true)}
                  style={({pressed}) => [styles.domainIconBtn, pressed ? styles.pressed : null]}
                >
                  <Icon name="SlidersHorizontal" size={17} color={p.ink2} />
                </Pressable>
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={layoutMode === 'grid' ? '切换为列表视图' : '切换为网格视图'}
                  onPress={() => setLayoutMode(m => (m === 'grid' ? 'list' : 'grid'))}
                  style={({pressed}) => [styles.domainIconBtn, pressed ? styles.pressed : null]}
                >
                  <Icon name={layoutMode === 'grid' ? 'List' : 'LayoutGrid'} size={17} color={p.ink2} />
                </Pressable>
              </>
            ) : null}
            {meta.id !== 'WEB' ? (
              <Pressable
                accessibilityRole="button"
                onPress={manageAction}
                style={({pressed}) => [styles.sectionLinkBtn, pressed ? styles.pressed : null]}
              >
                <Text style={[styles.sectionLinkText, {color: p.seal}]}>进入域</Text>
                <Icon name="ChevronRight" size={15} color={p.seal} />
              </Pressable>
            ) : null}
          </View>
        </View>
        <View style={[styles.hairline, {backgroundColor: p.line}]} />

        {meta.id === 'WEB' ? (
          <View style={[styles.card, {backgroundColor: p.card, borderColor: p.line}]}>
            <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>网页阅读器</Text>
            <Text style={[styles.cardNote, {color: p.ink2}]}>输入公开网页地址，用内置阅读视图打开正文。</Text>
            <View style={[styles.inputBox, {backgroundColor: p.paper2, borderColor: p.line}]}>
              <TextInput
                value={webUrl}
                onChangeText={setWebUrl}
                placeholder="https://example.org/article"
                placeholderTextColor={p.muted}
                autoCapitalize="none"
                autoCorrect={false}
                keyboardType="url"
                style={[styles.input, {color: p.ink}]}
              />
            </View>
            <Pressable
              accessibilityRole="button"
              onPress={() => openNativeScreen('web', webUrl.trim() ? {url: webUrl.trim()} : undefined)}
              style={[styles.solidBtn, {backgroundColor: p.seal}]}
            >
              <Icon name="Globe" size={15} color="#FFFFFF" />
              <Text style={[styles.solidBtnText, {color: '#FFFFFF'}]}>打开网页阅读</Text>
            </Pressable>
          </View>
        ) : meta.id === 'OPDS' ? (
          <View style={[styles.empty, {backgroundColor: p.card, borderColor: p.line}]}>
            <View style={[styles.emptyTile, {backgroundColor: p.warmSoft}]}>
              <Icon name="Rss" size={24} color={p.seal} />
            </View>
            <Text style={[styles.emptyTitle, {color: p.ink, fontFamily: FONTS.serif}]}>OPDS 在线书库目录</Text>
            <Text style={[styles.emptyText, {color: p.ink2}]}>
              {count ? `已配置 ${count} 个 OPDS 目录，进入原生目录页即可浏览分类与下载书籍。` : '添加支持 OPDS 协议的公开书库或自建 Calibre-Web 地址。'}
            </Text>
            <Pressable accessibilityRole="button" onPress={CHANNEL_NATIVE.OPDS.open} style={[styles.solidBtn, {backgroundColor: p.seal}]}>
              <Icon name="Rss" size={15} color="#FFFFFF" />
              <Text style={[styles.solidBtnText, {color: '#FFFFFF'}]}>打开 OPDS 目录</Text>
            </Pressable>
          </View>
        ) : (
          <>
            {/* 多源快捷切换条（当配置 >= 2 个来源时直接横滑切换） */}
            {sources && sources.length > 1 ? (
              <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.srcStrip}>
                {sources.map(row => {
                  const on = row.id === source?.id;
                  const tone = sourceBadgeTone(row.id || row.name);
                  return (
                    <Pressable
                      key={row.id}
                      accessibilityRole="tab"
                      accessibilityState={{selected: on}}
                      onPress={() => {
                        setSourceId(row.id);
                        flash(`已切换来源：${row.name}`);
                      }}
                      style={({pressed}) => [
                        styles.srcPill,
                        on
                          ? {backgroundColor: p.warmSoft, borderColor: p.seal}
                          : {backgroundColor: p.card, borderColor: p.line},
                        pressed ? styles.pressed : null,
                      ]}
                    >
                      <View style={[styles.miniMark, {backgroundColor: tone.bg}]}>
                        <Text style={[styles.miniMarkText, {color: tone.fg}]}>{sourceMonogram(row.name)}</Text>
                      </View>
                      <Text style={[styles.srcPillText, {color: on ? p.seal : p.ink2, fontWeight: on ? '600' : '500'}]} numberOfLines={1}>
                        {row.name}
                      </Text>
                    </Pressable>
                  );
                })}
              </ScrollView>
            ) : null}

            {/* 当前来源书架头（借鉴分组来源卡片：方形首字母徽章 + 站点名 + 显隐 + 进入） */}
            {source ? (
              <View style={styles.shelfHeader}>
                <SiteMark id={source.id} name={source.name} />
                <View style={styles.flex}>
                  <Text style={[styles.shelfSourceName, {color: p.ink}]} numberOfLines={1}>
                    {source.name}
                  </Text>
                  <Text style={[styles.shelfEngine, {color: p.muted}]} numberOfLines={1}>
                    {source.engine}
                  </Text>
                </View>
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={sourceHidden ? '显示该来源预览并自动加载' : '隐藏该来源预览并停止自动加载'}
                  onPress={() => toggleSourceVisibility(source.id, source.name)}
                  style={({pressed}) => [styles.domainIconBtn, pressed ? styles.pressed : null]}
                >
                  <Icon name={sourceHidden ? 'EyeOff' : 'Eye'} size={18} color={sourceHidden ? p.muted : p.ink2} />
                </Pressable>
                <Pressable
                  accessibilityRole="button"
                  onPress={() => setSearchOpen(true)}
                  style={({pressed}) => [styles.enterBtn, pressed ? styles.pressed : null]}
                >
                  <Text style={[styles.enterBtnText, {color: p.seal}]}>进入</Text>
                </Pressable>
              </View>
            ) : null}

            {/* 空态：当前频道尚未导入任何外置源 */}
            {unconfigured ? (
              <View style={[styles.empty, {backgroundColor: p.card, borderColor: p.line}]}>
                <View style={[styles.emptyTile, {backgroundColor: p.warmSoft}]}>
                  <Icon name="Server" size={24} color={p.seal} />
                </View>
                <Text style={[styles.emptyTitle, {color: p.ink, fontFamily: FONTS.serif}]}>
                  「{meta.label}」频道尚未导入来源
                </Text>
                <Text style={[styles.emptyText, {color: p.ink2}]}>
                  本应用仅提供外置源解析壳，不捆绑第三方内容。导入支持{' '}
                  {channel === 'BOOK' ? 'Legado JSON（含 exploreUrl / ruleExplore / ruleSearch）' : channel === 'COMIC' ? 'Venera 脚本或 OpenLeaf 媒体 JSON 源包' : 'OpenLeaf 媒体 JSON 源包（支持 explore 分类与 search）'}
                  {' '}后，即可自动生成分类标签与封面书架。
                </Text>
                <View style={styles.emptyActions}>
                  <Pressable accessibilityRole="button" onPress={manageAction} style={[styles.solidBtn, {backgroundColor: p.seal}]}>
                    <Icon name="Settings2" size={15} color="#FFFFFF" />
                    <Text style={[styles.solidBtnText, {color: '#FFFFFF'}]}>导入/配置来源</Text>
                  </Pressable>
                  <Pressable accessibilityRole="button" onPress={() => openNativeScreen('extensionPack')} style={[styles.outlineBtn, {backgroundColor: p.paper, borderColor: p.line2}]}>
                    <Icon name="Puzzle" size={15} color={p.ink2} />
                    <Text style={[styles.outlineBtnText, {color: p.ink}]}>本地文本工具</Text>
                  </Pressable>
                </View>
                <Text style={[styles.cardNote, {color: p.muted}]}>本地文本工具仅检查你选择的文档。</Text>
              </View>
            ) : null}

            {sources === null ? <Text style={[styles.hint, {color: p.muted}]}>正在读取已配置来源…</Text> : null}
            {sourcesError ? (
              <View style={styles.padded}>
                <Notice tone="warn">来源读取失败：{sourcesError}</Notice>
              </View>
            ) : null}

            {source && sourceHidden ? (
              <View style={[styles.collapsedCard, {backgroundColor: p.card, borderColor: p.line}]}>
                <Icon name="EyeOff" size={16} color={p.muted} />
                <Text style={[styles.collapsedText, {color: p.muted}]}>
                  已暂停「{source.name}」的首页预览与自动加载
                </Text>
                <Pressable onPress={() => toggleSourceVisibility(source.id, source.name)}>
                  <Text style={[styles.enterBtnText, {color: p.seal}]}>展开</Text>
                </Pressable>
              </View>
            ) : null}

            {/* 源自带的分类 / 榜单标签栏（SelectionChip 陶土选中态） */}
            {source && !sourceHidden && parts && parts.length > 0 ? (
              <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.partTabs}>
                {parts.map(part => {
                  const on = part.index === activePart?.index;
                  return (
                    <Pressable
                      key={`${source.id}:${part.index}`}
                      accessibilityRole="tab"
                      accessibilityState={{selected: on}}
                      onPress={() => {
                        setPartIndex(part.index);
                        scrollRef.current?.scrollTo({y: 0, animated: true});
                      }}
                      style={({pressed}) => [
                        styles.partChip,
                        on
                          ? {backgroundColor: p.warmSoft, borderColor: p.seal}
                          : {backgroundColor: p.paper2, borderColor: 'transparent'},
                        pressed ? styles.pressed : null,
                      ]}
                    >
                      <Text style={[styles.partChipText, {color: on ? p.seal : p.ink2, fontWeight: on ? '600' : '500'}]}>
                        {part.title}
                      </Text>
                    </Pressable>
                  );
                })}
              </ScrollView>
            ) : null}

            {source && !sourceHidden && parts === null ? (
              <Text style={[styles.hint, {color: p.muted}]}>正在读取来源分类标签…</Text>
            ) : null}

            {/* 源存在但没有 exploreUrl / explore 分区：清晰提示并引导直接关键词搜索 */}
            {source && !sourceHidden && parts && parts.length === 0 ? (
              <View style={[styles.empty, {backgroundColor: p.card, borderColor: p.line}]}>
                <View style={[styles.emptyTile, {backgroundColor: p.warmSoft}]}>
                  <Icon name="Search" size={24} color={p.seal} />
                </View>
                <Text style={[styles.emptyTitle, {color: p.ink, fontFamily: FONTS.serif}]}>
                  「{source.name}」未配置分类发现
                </Text>
                <Text style={[styles.emptyText, {color: p.ink2}]}>
                  该来源未声明发现分类（exploreUrl / explore），可直接使用关键词搜索，或在源配置中补充分类规则。
                </Text>
                <View style={styles.emptyActions}>
                  <Pressable accessibilityRole="button" onPress={() => setSearchOpen(true)} style={[styles.solidBtn, {backgroundColor: p.seal}]}>
                    <Icon name="Search" size={15} color="#FFFFFF" />
                    <Text style={[styles.solidBtnText, {color: '#FFFFFF'}]}>搜索「{source.name}」</Text>
                  </Pressable>
                </View>
              </View>
            ) : null}

            {feedError ? (
              <View style={styles.padded}>
                <Notice tone="warn">加载失败：{feedError}</Notice>
              </View>
            ) : null}
            {busy ? (
              <View style={styles.padded}>
                <Notice tone="info">{busy}</Notice>
              </View>
            ) : null}

            {/* 分类内容流：默认 3 列竖版封面网格（视频为 2 列 16:9），可切换列表视图 + {{page}} 分页条 */}
            {source && !sourceHidden && activePart ? (
              <View style={styles.feedWrap}>
                {items.length > 0 ? (
                  layoutMode === 'grid' ? (
                    <View style={styles.coverGrid}>
                      {items.map(item => (
                        <CoverGridCard
                          key={`${item.sourceId}:${item.id}:${item.title}`}
                          item={item}
                          columns={gridCols}
                          aspectRatio={coverAspect}
                          fallbackIcon={meta.icon}
                          onPress={openItem}
                        />
                      ))}
                    </View>
                  ) : (
                    items.map(item => (
                      <FeedItem
                        key={`${item.sourceId}:${item.id}:${item.title}`}
                        item={item}
                        fallbackIcon={meta.icon}
                        onPress={openItem}
                      />
                    ))
                  )
                ) : !busy && !feedError ? (
                  <Text style={[styles.hint, {color: p.muted}]}>该分类当前页暂无返回内容。</Text>
                ) : null}

                {(items.length > 0 || page > 1) && (page > 1 || maxPage > 1) ? (
                  <View style={styles.pager}>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="上一页"
                      disabled={page <= 1 || !!busy}
                      onPress={() => {
                        void loadFeed(activePart, page - 1);
                        scrollRef.current?.scrollTo({y: 0, animated: true});
                      }}
                      style={({pressed}) => [
                        styles.pagerBtn,
                        {backgroundColor: p.card, borderColor: p.line},
                        page <= 1 || !!busy ? styles.disabled : null,
                        pressed ? styles.pressed : null,
                      ]}
                    >
                      <Text style={[styles.pagerBtnText, {color: p.ink}]}>‹ 上一页</Text>
                    </Pressable>
                    <View style={[styles.pagerCenter, {backgroundColor: p.paper2}]}>
                      <Text style={[styles.pagerCenterText, {color: p.ink}]}>第 {page} 页</Text>
                    </View>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="下一页"
                      disabled={page >= maxPage || !!busy}
                      onPress={() => {
                        void loadFeed(activePart, page + 1);
                        scrollRef.current?.scrollTo({y: 0, animated: true});
                      }}
                      style={({pressed}) => [
                        styles.pagerBtn,
                        {backgroundColor: p.seal, borderColor: p.seal},
                        page >= maxPage || !!busy ? styles.disabled : null,
                        pressed ? styles.pressed : null,
                      ]}
                    >
                      <Text style={[styles.pagerBtnText, {color: '#FFFFFF'}]}>下一页 ›</Text>
                    </Pressable>
                  </View>
                ) : null}
              </View>
            ) : null}
          </>
        )}
      </ScrollView>

      {toast ? (
        <View pointerEvents="none" style={styles.toastWrap}>
          <Text style={styles.toastText}>{toast}</Text>
        </View>
      ) : null}

      {/* 媒体类型选择弹层 */}
      {channelPickerOpen ? (
        <ExploreSheet title="选择媒体类型" subtitle="切换探索频道与对应的外置源" close={() => setChannelPickerOpen(false)}>
          {CHANNELS.map(c => {
            const on = c.id === channel;
            const n = countOf(c);
            return (
              <Pressable
                key={c.id}
                accessibilityRole="button"
                onPress={() => {
                  setChannel(c.id);
                  setSourceId('');
                  setChannelPickerOpen(false);
                }}
                style={[
                  styles.sheetCard,
                  {backgroundColor: on ? p.warmSoft : p.card, borderColor: on ? p.seal : p.line},
                ]}
              >
                <View style={styles.rowBetween}>
                  <View style={styles.sheetIconTitle}>
                    <Icon name={c.icon} size={18} color={on ? p.seal : p.ink2} />
                    <Text style={[styles.sourceTitle, {color: on ? p.seal : p.ink}]}>{c.label}</Text>
                  </View>
                  {n !== null ? <Text style={[styles.cardNote, {color: on ? p.seal : p.muted}]}>{n} 个源</Text> : null}
                </View>
              </Pressable>
            );
          })}
        </ExploreSheet>
      ) : null}

      {/* 来源切换弹窗 */}
      {sourcePickerOpen ? (
        <ExploreSheet title={`切换${meta.label}来源`} subtitle={`共 ${sources?.length ?? 0} 个可用来源`} close={() => setSourcePickerOpen(false)}>
          {(sources ?? []).map(row => {
            const on = row.id === source?.id;
            return (
              <Pressable
                key={row.id}
                accessibilityRole="button"
                onPress={() => {
                  setSourceId(row.id);
                  setSourcePickerOpen(false);
                  flash(`已切换来源：${row.name}`);
                }}
                style={[styles.sheetCard, {backgroundColor: on ? p.warmSoft : p.card, borderColor: on ? p.seal : p.line}]}
              >
                <View style={styles.rowBetween}>
                  <View style={styles.sheetIconTitle}>
                    <SiteMark id={row.id} name={row.name} />
                    <Text style={[styles.sourceTitle, {color: on ? p.seal : p.ink}]}>{row.name}</Text>
                  </View>
                  {on ? <Icon name="Check" size={16} color={p.seal} /> : null}
                </View>
                <Text style={[styles.cardNote, {color: p.muted}]} numberOfLines={1}>
                  引擎：{row.engine}{row.url ? ` · ${row.url}` : ''}
                </Text>
              </Pressable>
            );
          })}
          <ExploreButton label="管理/导入更多来源" press={() => { setSourcePickerOpen(false); manageAction(); }} />
        </ExploreSheet>
      ) : null}

      {searchOpen ? (
        <SearchOverlay
          sources={sources ?? []}
          initialSourceId={source?.id ?? ''}
          channelLabel={meta.label}
          columns={gridCols}
          aspectRatio={coverAspect}
          fallbackIcon={meta.icon}
          history={searchHistory}
          onRecordHistory={recordSearch}
          onClearHistory={() => setSearchHistory([])}
          onClose={() => setSearchOpen(false)}
          onManage={() => { setSearchOpen(false); manageAction(); }}
          onOpen={item => { setSearchOpen(false); openItem(item); }}
        />
      ) : null}

      {manageOpen ? (
        <ComicSourceManager
          list={sources ?? []}
          selectedId={source?.id}
          close={() => setManageOpen(false)}
          refresh={loadSources}
          select={id => { setSourceId(id); setManageOpen(false); }}
        />
      ) : null}

      {detail ? (
        <WorkDetail
          sourceId={detail.sourceId}
          engine={detail.engine}
          item={detail.item}
          fallbackIcon={meta.icon}
          close={() => setDetail(null)}
        />
      ) : null}
    </View>
  );
}

/** 对标 Hentai-Park SiteMark / SourceAvatar：方形圆角站点首字母徽章。 */
function SiteMark({id, name}: {id: string; name: string}): React.JSX.Element {
  const tone = sourceBadgeTone(id || name);
  return (
    <View style={[styles.siteMark, {backgroundColor: tone.bg}]}>
      <Text style={[styles.siteMarkText, {color: tone.fg}]}>{sourceMonogram(name)}</Text>
    </View>
  );
}

/**
 * 真实 HTTPS 封面优先展示；无封面或加载失败时遵循 Hentai-Park DESIGN.md，
 * 展示语义内容图标（书本/图片/耳机/影片）而非破图占位。
 */
function Cover({
  item,
  width,
  height,
  aspectRatio,
  fallbackIcon = 'BookOpen',
}: {
  item: ExploreResult;
  width?: number;
  height?: number;
  aspectRatio?: number;
  fallbackIcon?: IconName;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [failed, setFailed] = useState(false);
  const remote = item.cover && /^https:\/\//i.test(item.cover) ? item.cover : null;
  const frameStyle = aspectRatio ? {width: '100%' as const, aspectRatio} : {width, height};
  if (remote && !failed) {
    return (
      <Image
        source={{uri: remote}}
        style={[styles.cover, frameStyle, {borderColor: p.line}]}
        resizeMode="cover"
        onError={() => setFailed(true)}
      />
    );
  }
  return (
    <View style={[styles.cover, styles.coverFallback, frameStyle, {backgroundColor: p.paper2, borderColor: p.line}]}>
      <Icon name={fallbackIcon} size={24} color={p.muted} />
      <Text style={[styles.coverFallbackTitle, {color: p.ink2, fontFamily: FONTS.serif}]} numberOfLines={2}>
        {item.title || '未命名'}
      </Text>
    </View>
  );
}

/** 对标 Hentai-Park 3 列封面卡片：圆角封面 + 2 行衬线标题 + 1 行弱化元信息。 */
function CoverGridCard({
  item,
  columns,
  aspectRatio,
  fallbackIcon,
  onPress,
}: {
  item: Item;
  columns: number;
  aspectRatio: number;
  fallbackIcon: IconName;
  onPress: (item: Item) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const widthPct = columns === 2 ? '48.2%' : '31.4%';
  const metaText = [...new Set([item.sourceName, item.author || item.subtitle, item.partTitle].filter(Boolean))].join(' · ');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${item.title}，${item.sourceName}`}
      onPress={() => onPress(item)}
      style={({pressed}) => [styles.gridCard, {width: widthPct}, pressed ? styles.pressed : null]}
    >
      <Cover item={item} aspectRatio={aspectRatio} fallbackIcon={fallbackIcon} />
      <Text style={[styles.gridTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={2}>
        {item.title}
      </Text>
      <Text style={[styles.gridMeta, {color: p.muted}]} numberOfLines={1}>
        {metaText}
      </Text>
    </Pressable>
  );
}

function FeedItem({
  item,
  fallbackIcon = 'BookOpen',
  onPress,
}: {
  item: Item;
  fallbackIcon?: IconName;
  onPress: (item: Item) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${item.title}，${item.sourceName}`}
      onPress={() => onPress(item)}
      style={({pressed}) => [styles.feedItem, {borderBottomColor: p.line}, pressed ? styles.pressed : null]}
    >
      <Cover item={item} width={76} height={104} fallbackIcon={fallbackIcon} />
      <View style={[styles.flex, styles.feedBody]}>
        <Text style={[styles.feedTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={1}>{item.title}</Text>
        <Text style={[styles.feedAuthor, {color: p.ink2}]} numberOfLines={1}>
          {item.author || item.subtitle ? `作者：${item.author || item.subtitle}` : item.sourceName}
        </Text>
        <Text style={[styles.feedDesc, {color: p.muted}]} numberOfLines={2}>
          {item.description || (fallbackIcon === 'Headphones' || fallbackIcon === 'Film'
            ? '打开作品后，轻点播放' : '点击查看详情、目录或加入书架')}
        </Text>
        <View style={styles.tags}>
          <View style={[styles.tag, {backgroundColor: p.paper2}]}>
            <Text style={[styles.tagText, {color: p.ink2}]}>{item.sourceName}</Text>
          </View>
          {item.partTitle ? (
            <View style={[styles.tag, {backgroundColor: p.warmSoft}]}>
              <Text style={[styles.tagText, {color: p.seal}]}>{item.partTitle}</Text>
            </View>
          ) : null}
        </View>
      </View>
    </Pressable>
  );
}

/** 独立搜索页：链接直达网页阅读 + 搜索历史 + 多源芯片切换 + 聚合搜索 + 排序。 */
function SearchOverlay({
  sources,
  initialSourceId,
  columns,
  aspectRatio,
  channelLabel,
  fallbackIcon,
  history,
  onRecordHistory,
  onClearHistory,
  onClose,
  onManage,
  onOpen,
}: {
  sources: ExploreSource[];
  initialSourceId: string;
  columns: number;
  aspectRatio: number;
  channelLabel: string;
  fallbackIcon: IconName;
  history: string[];
  onRecordHistory: (term: string) => void;
  onClearHistory: () => void;
  onClose: () => void;
  onManage: () => void;
  onOpen: (item: Item) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [query, setQuery] = useState('');
  const [lastQuery, setLastQuery] = useState('');
  const [checked, setChecked] = useState<Set<string>>(() => new Set(initialSourceId ? [initialSourceId] : []));
  const [active, setActive] = useState(initialSourceId || sources[0]?.id || '');
  const [agg, setAgg] = useState(sources.length > 1);
  const [sort, setSort] = useState<SortKey>('default');
  const [sections, setSections] = useState<SearchSection[]>([]);
  const [search] = useState(() => createExploreSearch(
    (id, text, page, requestId) => OpenLeafNativeModule.searchExploreSource(id, text, page, requestId),
    requestId => OpenLeafNativeModule.cancelExploreSearch(requestId), setSections,
  ));
  useEffect(() => search.cancel, [search]);
  const busy = sections.some(s => s.pending);
  const [filterId, setFilterId] = useState('');
  const [covers, setCovers] = useState(false);
  const rows = useMemo(() => {
    const items = sections.flatMap(s => !filterId || filterId === s.id ? s.items : []);
    return sort === 'az' ? items.sort((a, b) => a.title.localeCompare(b.title, 'zh')) : items;
  }, [sections, sort, filterId]);
  const [error, setError] = useState('');
  const ran = !!lastQuery;

  const directUrl = useMemo(() => parseDirectUrl(query), [query]);
  const sourceOf = (id: string) => sources.find(row => row.id === id);

  const run = (text: string, ids: string[]) => {
    const targets = ids.map(sourceOf).filter((src): src is ExploreSource => !!src);
    setFilterId('');
    setError(targets.length ? '' : '所选来源不可用，请重新选择来源');
    search.start(text, targets);
  };

  const changeQuery = (value: string) => {
    setQuery(value);
    setError('');
    if (value.trim() !== lastQuery) {
      search.cancel();
      setLastQuery('');
      setSections([]);
    }
  };

  const scope = agg ? (checked.size ? [...checked] : sources.map(row => row.id)) : [active];

  const submit = (override?: string) => {
    const text = (override ?? query).trim();
    if (!text) {
      setError('先输入作品名、作者、关键词，或粘贴网页链接');
      return;
    }
    const pastedUrl = parseDirectUrl(text);
    if (pastedUrl) {
      onClose();
      openNativeScreen('web', {url: pastedUrl});
      return;
    }
    if (!sources.length) {
      setError(`当前「${channelLabel}」频道还没有可用来源，请先导入来源。`);
      return;
    }
    if (override !== undefined) setQuery(text);
    onRecordHistory(text);
    setLastQuery(text);
    run(text, scope);
  };

  useEffect(() => {
    if (lastQuery) run(lastQuery, scope);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [agg, checked, active]);

  const toggleChip = (id: string) => {
    if (agg) {
      setChecked(prev => {
        const next = new Set(prev);
        if (next.has(id)) next.delete(id); else next.add(id);
        if (!next.size) next.add(id);
        return next;
      });
    } else {
      setChecked(new Set([id]));
      setActive(id);
    }
  };

  return (
    <Modal visible animationType="slide" onRequestClose={onClose}>
      <View style={[styles.root, {backgroundColor: p.paper}]}>
        <View style={[styles.searchHead, {borderBottomColor: p.line}]}>
          <Pressable accessibilityRole="button" accessibilityLabel="返回探索" onPress={onClose} style={styles.backBtn}>
            <Icon name="ChevronLeft" size={22} color={p.ink} />
          </Pressable>
          <View style={[styles.searchInputWrap, {backgroundColor: p.card, borderColor: p.line}]}>
            <Icon name="Search" size={16} color={p.muted} />
            <TextInput
              value={query}
              onChangeText={changeQuery}
              placeholder="搜索作品、作者，或粘贴链接…"
              placeholderTextColor={p.muted}
              returnKeyType="search"
              autoFocus
              onSubmitEditing={() => submit()}
              style={[styles.searchInput, {color: p.ink}]}
            />
            {query ? (
              <Pressable accessibilityRole="button" accessibilityLabel="清空关键词" hitSlop={8} onPress={() => changeQuery('')}>
                <Icon name="X" size={15} color={p.muted} />
              </Pressable>
            ) : null}
          </View>
          <Pressable accessibilityRole="button" onPress={() => submit()} style={[styles.searchGo, {backgroundColor: p.seal}]}>
            <Text style={[styles.searchGoText, {color: '#FFFFFF'}]}>{directUrl ? '打开' : '搜索'}</Text>
          </Pressable>
        </View>

        <ScrollView contentContainerStyle={styles.searchBody} keyboardShouldPersistTaps="handled">
          {directUrl ? (
            <Pressable
              accessibilityRole="button"
              onPress={() => {
                onClose();
                openNativeScreen('web', {url: directUrl});
              }}
              style={[styles.directLinkBanner, {backgroundColor: p.warmSoft, borderColor: p.seal}]}
            >
              <Icon name="Link" size={16} color={p.seal} />
              <View style={styles.flex}>
                <Text style={[styles.directLinkTitle, {color: p.seal}]}>检测到网页链接，用内置阅读器打开</Text>
                <Text style={[styles.cardNote, {color: p.ink2}]} numberOfLines={1}>{directUrl}</Text>
              </View>
              <Icon name="ChevronRight" size={16} color={p.seal} />
            </Pressable>
          ) : null}

          {/* 搜索历史 */}
          {!ran && history.length > 0 ? (
            <View style={styles.historyBlock}>
              <View style={styles.rowBetween}>
                <Text style={[styles.searchLabel, {color: p.ink}]}>搜索历史</Text>
                <Pressable accessibilityRole="button" onPress={onClearHistory}>
                  <Text style={[styles.clearText, {color: p.muted}]}>清空</Text>
                </Pressable>
              </View>
              <View style={styles.chipWrap}>
                {history.map(term => (
                  <Pressable
                    key={term}
                    accessibilityRole="button"
                    onPress={() => submit(term)}
                    style={[styles.histChip, {backgroundColor: p.card, borderColor: p.line}]}
                  >
                    <Icon name="Clock" size={12} color={p.muted} />
                    <Text style={[styles.histChipText, {color: p.ink2}]}>{term}</Text>
                  </Pressable>
                ))}
              </View>
            </View>
          ) : null}

          {/* 来源切换芯片 + 聚合搜索 */}
          <View style={styles.rowBetween}>
            <Text style={[styles.searchLabel, {color: p.ink}]}>搜索来源（{channelLabel}）</Text>
            <Pressable accessibilityRole="button" onPress={onManage}>
              <Text style={[styles.clearText, {color: p.seal}]}>管理来源</Text>
            </Pressable>
          </View>
          <View style={styles.chipWrap}>
            {sources.map(row => {
              const on = scope.includes(row.id);
              return (
                <Pressable
                  key={row.id}
                  accessibilityRole="button"
                  accessibilityState={{selected: on}}
                  onPress={() => toggleChip(row.id)}
                  style={[
                    styles.srcSelectChip,
                    on ? {backgroundColor: p.warmSoft, borderColor: p.seal} : {backgroundColor: p.card, borderColor: p.line},
                  ]}
                >
                  <Text style={[styles.srcSelectChipText, {color: on ? p.seal : p.ink2}]}>{row.name}</Text>
                </Pressable>
              );
            })}
          </View>

          <View style={styles.searchMetaRow}>
            <Pressable
              accessibilityRole="checkbox"
              accessibilityState={{checked: agg}}
              onPress={() => setAgg(v => !v)}
              style={styles.aggRow}
            >
              <Icon name={agg ? 'CheckSquare' : 'Square'} size={16} color={agg ? p.seal : p.muted} />
              <Text style={[styles.aggText, {color: p.ink}]}>聚合搜索</Text>
            </Pressable>
            <View style={styles.sortRow}>
              {SORTS.map(s => {
                const on = sort === s.id;
                return (
                  <Pressable
                    key={s.id}
                    accessibilityRole="button"
                    onPress={() => setSort(s.id)}
                    style={[styles.sortBtn, on ? {backgroundColor: p.paper2} : null]}
                  >
                    <Text style={[styles.sortText, {color: on ? p.ink : p.muted}]}>{s.label}</Text>
                  </Pressable>
                );
              })}
            </View>
          </View>

          {sections.length ? (
            <View style={{gap: 8}}>
              <View style={styles.rowBetween}>
                <Text accessibilityLiveRegion="polite" style={[styles.flex, styles.searchLabel, {color: p.ink}]}>
                  当前显示 {rows.length} 条 · 已完成 {sections.filter(s => !s.pending).length}/{sections.length} 个来源
                </Text>
                <Pressable accessibilityRole="button" accessibilityLabel={covers ? '切换到列表' : '切换到封面'}
                  onPress={() => setCovers(v => !v)} style={{padding: 10}}>
                  <Icon name={covers ? 'List' : 'LayoutGrid'} size={18} color={p.ink2} />
                </Pressable>
              </View>
              {sections.length > 1 && (filterId || sections.some(s => s.items.length)) ? (
                <View style={styles.chipWrap}>
                  {['', ...sections.filter(s => s.items.length || s.id === filterId).map(s => s.id)].map(id => (
                    <Pressable key={id} accessibilityRole="button" accessibilityState={{selected: filterId === id}}
                      onPress={() => setFilterId(id)} style={[styles.srcSelectChip, filterId === id
                        ? {backgroundColor: p.warmSoft, borderColor: p.seal} : {backgroundColor: p.card, borderColor: p.line}]}>
                      <Text style={[styles.srcSelectChipText, {color: filterId === id ? p.seal : p.ink2}]}>{id ? sourceOf(id)?.name ?? id : '全部结果'}</Text>
                    </Pressable>
                  ))}
                </View>
              ) : null}
              {sections.filter(s => !filterId || filterId === s.id).map(s => (
                <View key={s.id} style={styles.actionRow}>
                  <Text style={[styles.flex, {color: s.failure ? p.seal : p.ink2}]}>
                    {sourceOf(s.id)?.name ?? s.id}{s.page ? ` · 第 ${s.page} 页` : ''} · {s.queued ? '等待中' : s.pending ? '搜索中…' : s.failure || (s.exhausted ? '没有新结果' : `${s.items.length} 条`)}
                  </Text>
                  {s.failure ? <ExploreButton label={`重试第 ${s.requestedPage} 页`} press={() => search.page(s, s.requestedPage)} /> : (
                    <>
                      {s.page > 1 ? <ExploreButton label="上一页" disabled={s.pending} press={() => search.page(s, s.page - 1)} /> : null}
                      {s.next !== 'no' ? <ExploreButton label={s.next === 'unknown' ? '试下一页' : '下一页'} disabled={s.pending} press={() => search.page(s, s.page + 1)} /> : null}
                    </>
                  )}
                </View>
              ))}
            </View>
          ) : null}
          {error ? <Notice tone="warn">{error}</Notice> : null}
          {ran && !busy && rows.length === 0 && !error && !sections.some(s => (!filterId || s.id === filterId) && (s.failure || s.next === 'yes')) ? (
            <Text style={[styles.hint, {color: p.muted}]}>没有匹配的结果，可切换来源或尝试其他关键词。</Text>
          ) : null}
          {covers ? (
            <View style={styles.coverGrid}>
              {rows.map(item => (
                <CoverGridCard key={`${item.sourceId}:${item.id}:${item.title}`} item={item}
                  columns={columns} aspectRatio={aspectRatio} fallbackIcon={fallbackIcon} onPress={onOpen} />
              ))}
            </View>
          ) : rows.map(item => (
            <FeedItem key={`${item.sourceId}:${item.id}:${item.title}`} item={item} fallbackIcon={fallbackIcon} onPress={onOpen} />
          ))}
        </ScrollView>
      </View>
    </Modal>
  );
}

function ExploreButton({label, press, filled = false, disabled = false}: {
  label: string; press: () => void; filled?: boolean; disabled?: boolean;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{disabled}}
      disabled={disabled}
      onPress={press}
      style={[
        styles.exploreButton,
        {backgroundColor: filled ? p.seal : p.paper, borderColor: filled ? p.seal : p.line2, opacity: disabled ? 0.55 : 1},
      ]}
    >
      <Text style={[styles.smallBtnText, {color: filled ? '#FFFFFF' : p.ink}]}>{label}</Text>
    </Pressable>
  );
}

function ExploreSheet({title, subtitle, close, children, contentKey, blocked = false}: {
  title: string; subtitle?: string; close: () => void; children: React.ReactNode; contentKey?: string; blocked?: boolean;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Modal transparent visible animationType="slide" onRequestClose={close}>
      <View style={styles.sheetBackdrop}>
        <View accessibilityViewIsModal style={[styles.sheet, {backgroundColor: p.paper, borderColor: p.line}]}>
          <View style={[styles.sheetHead, {borderBottomColor: p.line}]}>
            <View style={styles.flex}>
              <Text accessibilityRole="header" style={[styles.editorial, {color: p.ink}]} numberOfLines={1}>{title}</Text>
              {subtitle ? <Text style={[styles.cardNote, {color: p.muted}]}>{subtitle}</Text> : null}
            </View>
            <ExploreButton label="关闭" press={close} disabled={blocked} />
          </View>
          <ScrollView key={contentKey} keyboardShouldPersistTaps="handled" contentContainerStyle={styles.sheetBody}>
            {children}
          </ScrollView>
        </View>
      </View>
    </Modal>
  );
}

function ComicSourceManager({list, selectedId, refresh, select, close}: {
  list: ExploreSource[]; selectedId?: string; refresh: () => Promise<void>;
  select: (id: string) => void; close: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const [url, setUrl] = useState('');
  const [catalog, setCatalog] = useState<{origin: string; entries: VeneraIndexEntry[]} | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const lock = useRef(false);
  const run = async (work: () => Promise<void>) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError('');
    try { await work(); }
    catch (e) { setError(errorText(e)); }
    finally { lock.current = false; setBusy(false); }
  };
  const readIndex = (value: string) => {
    const address = value.trim();
    const origin = httpsOrigin(address);
    if (!origin) { setError('请输入不含账号或片段的 HTTPS 地址。'); return; }
    void run(async () => {
      setCatalog(null);
      const entries = await OpenLeafNativeModule.loadVeneraIndex(address);
      setCatalog({origin, entries});
    });
  };
  const confirmScript = (value: string, name?: string) => {
    const address = value.trim();
    const origin = httpsOrigin(address);
    if (!origin) { setError('脚本必须使用不含账号或片段的 HTTPS 地址。'); return; }
    if (lock.current) return;
    Alert.alert('信任并安装第三方脚本？', `${name ? `${name}\n` : ''}来源：${origin}\n${address}\n\n这是第三方可执行代码。仅在信任提供者时安装。`, [
      {text: '取消', style: 'cancel'},
      {
        text: '同意并安装',
        onPress: () => void run(async () => {
          const installed = await OpenLeafNativeModule.installVeneraSource(address);
          await refresh();
          select(installed.id);
        }),
      },
    ]);
  };
  const confirmRemoval = (source: ExploreSource) =>
    Alert.alert('移除来源？', `移除「${source.name}」不会删除已加入书库的章节。`, [
      {text: '取消', style: 'cancel'},
      {
        text: '移除',
        style: 'destructive',
        onPress: () => void run(async () => {
          await OpenLeafNativeModule.removeVeneraSource(source.id);
          await refresh();
        }),
      },
    ]);

  return (
    <ExploreSheet title="管理漫画来源" subtitle="支持 Venera 脚本与 OpenLeaf JSON 源包" close={close} blocked={busy}>
      {list.map(s => (
        <View key={s.id} style={[styles.sheetCard, {backgroundColor: p.card, borderColor: s.id === selectedId ? p.seal : p.line}]}>
          <View style={styles.sheetIconTitle}>
            <SiteMark id={s.id} name={s.name} />
            <View style={styles.flex}>
              <Text style={[styles.sourceTitle, {color: p.ink}]}>{s.name}</Text>
              <Text style={[styles.cardNote, {color: p.muted}]}>{s.engine}</Text>
            </View>
          </View>
          <View style={styles.actionRow}>
            <ExploreButton filled={s.id === selectedId} label={s.id === selectedId ? '当前使用' : '切换'} disabled={busy} press={() => select(s.id)} />
            {s.engine === 'venera' ? <ExploreButton label="移除" disabled={busy} press={() => confirmRemoval(s)} /> : null}
          </View>
        </View>
      ))}
      <View style={[styles.sheetCard, {backgroundColor: p.card, borderColor: p.line}]}>
        <Text style={[styles.sourceTitle, {color: p.ink}]}>添加 Venera 源目录或脚本</Text>
        <View style={[styles.inputBox, {backgroundColor: p.paper2, borderColor: p.line}]}>
          <TextInput
            value={url}
            onChangeText={setUrl}
            placeholder="https://.../index.json 或 .js"
            placeholderTextColor={p.muted}
            autoCapitalize="none"
            autoCorrect={false}
            style={[styles.input, {color: p.ink}]}
          />
        </View>
        <View style={styles.actionRow}>
          <ExploreButton filled label="读取源目录" disabled={busy || !url.trim()} press={() => readIndex(url)} />
          <ExploreButton label="安装单个 JS" disabled={busy || !url.trim()} press={() => confirmScript(url)} />
        </View>
      </View>
      {busy ? <Notice tone="info">正在处理来源…</Notice> : null}
      {error ? <Notice tone="warn">来源操作失败：{error}</Notice> : null}
      {catalog ? (
        <>
          <Text style={[styles.cardNote, {color: p.muted}]}>{catalog.origin} · 目录共 {catalog.entries.length} 项</Text>
          {catalog.entries.map((entry, index) => (
            <View key={`${entry.key}:${index}`} style={[styles.sheetCard, {backgroundColor: p.card, borderColor: p.line}]}>
              <Text style={[styles.sourceTitle, {color: p.ink}]}>{entry.name}</Text>
              <ExploreButton label="安装来源" disabled={busy || !httpsOrigin(entry.url)} press={() => confirmScript(entry.url, entry.name)} />
            </View>
          ))}
        </>
      ) : null}
      <ExploreButton label="管理原生 OpenLeaf 媒体 JSON 源包" disabled={busy} press={() => { close(); CHANNEL_NATIVE.COMIC.open(); }} />
    </ExploreSheet>
  );
}

/** 统一作品详情与加入书架弹窗：支持 Legado 在线书籍整本加入书架，也支持漫画分章预览与缓存。 */
function WorkDetail({sourceId, engine, item, fallbackIcon, close}: {
  sourceId: string; engine: string; item: Item; fallbackIcon: IconName; close: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const isBook = engine === 'legado';
  const [data, setData] = useState<ExploreComic | null>(null);
  const [detailError, setDetailError] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState('');
  const [preview, setPreview] = useState<{uri: string; title: string} | null>(null);
  const [previewError, setPreviewError] = useState(false);
  const [savedBookId, setSavedBookId] = useState('');
  const [saved, setSaved] = useState<Record<string, string>>({});
  const [attempt, retry] = useState(0);
  const [chapterPage, setChapterPage] = useState(0);
  const pageSize = 40;
  const lock = useRef(false);

  useEffect(() => {
    let live = true;
    setDetailError('');
    setData(null);
    void (async () => {
      try {
        const res = await OpenLeafNativeModule.getExploreComic(sourceId, item.id);
        if (live) setData(res);
      } catch (e) {
        if (live) setDetailError(errorText(e));
      }
    })();
    return () => { live = false; };
  }, [sourceId, item.id, attempt]);

  const addBookToShelf = async () => {
    if (lock.current) return;
    lock.current = true;
    setBusy('正在抓取目录并加入书架…');
    setError('');
    try {
      const shelfId = await OpenLeafNativeModule.saveExploreChapter(sourceId, item.id, '');
      if (!shelfId) throw new Error('未返回书架记录。');
      setSavedBookId(shelfId);
    } catch (e) {
      setError(errorText(e));
    } finally {
      lock.current = false;
      setBusy('');
    }
  };

  const chapterAction = async (chapter: {id: string; title: string}, save: boolean) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(`${save ? '正在缓存' : '正在加载预览'}：${chapter.title}`);
    setError('');
    try {
      if (save) {
        const shelfId = await OpenLeafNativeModule.saveExploreChapter(sourceId, item.id, chapter.id);
        if (!shelfId) throw new Error('未返回入库记录。');
        setSaved(current => ({...current, [chapter.id]: shelfId}));
      } else {
        setPreview(null);
        setPreviewError(false);
        const uri = await OpenLeafNativeModule.previewExploreChapter(sourceId, item.id, chapter.id);
        if (!/^file:\/\/\//.test(uri)) throw new Error('预览没有返回本机图片。');
        setPreview({uri, title: chapter.title});
      }
    } catch (e) {
      setError(`${chapter.title}：${errorText(e)}`);
    } finally {
      lock.current = false;
      setBusy('');
    }
  };

  const handleClose = () => {
    if (lock.current) return;
    if (preview) setPreview(null);
    else close();
  };

  const chapterCount = data?.chapters.length ?? 0;

  return (
    <ExploreSheet
      title={preview?.title ?? data?.title ?? item.title}
      subtitle={preview ? '章节预览 · 第一页' : isBook ? `${item.sourceName} · 在线书籍` : `${item.sourceName} · 漫画详情`}
      blocked={!!busy}
      close={handleClose}
      contentKey={preview?.uri ?? `directory-${chapterPage}`}
    >
      {preview ? (
        <>
          {previewError ? <Notice tone="warn">无法显示预览图片，请返回后重试。</Notice> : null}
          <Image
            key={preview.uri}
            accessibilityLabel={`${preview.title} 第一页`}
            source={{uri: preview.uri}}
            style={[styles.preview, {backgroundColor: p.paper2}]}
            resizeMode="contain"
            onError={() => setPreviewError(true)}
          />
          <ExploreButton label="返回章节目录" press={() => setPreview(null)} />
        </>
      ) : (
        <>
          <View style={styles.detailHero}>
            <Cover item={{...item, cover: data?.cover || item.cover}} width={82} height={112} fallbackIcon={fallbackIcon} />
            <View style={styles.flex}>
              <Text style={[styles.detailTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={3}>
                {data?.title || item.title}
              </Text>
              {item.author || item.subtitle ? (
                <Text style={[styles.cardNote, {color: p.ink2}]}>作者：{item.author || item.subtitle}</Text>
              ) : null}
              <Text style={[styles.cardNote, {color: p.muted}]}>
                来源：{item.sourceName}{chapterCount ? ` · 共 ${chapterCount} 章` : ''}
              </Text>
              {isBook ? (
                <View style={styles.detailBookBtn}>
                  {savedBookId ? (
                    <ExploreButton
                      filled
                      label="已加入书架 · 立即阅读"
                      disabled={!!busy}
                      press={() => { OpenLeafNativeModule.openReader(savedBookId); close(); }}
                    />
                  ) : (
                    <ExploreButton
                      filled
                      label="加入书架（在线可读）"
                      disabled={!!busy || !data}
                      press={() => void addBookToShelf()}
                    />
                  )}
                </View>
              ) : null}
            </View>
          </View>

          {!data && !detailError ? <Notice tone="info">正在读取作品详情和目录…</Notice> : null}
          {detailError ? (
            <>
              <Notice tone="warn">读取详情失败：{detailError}</Notice>
              <ExploreButton label="重试详情" press={() => retry(n => n + 1)} />
            </>
          ) : null}
          {data?.description ? (
            <View style={[styles.sheetCard, {backgroundColor: p.card, borderColor: p.line}]}>
              <Text style={[styles.cardNote, {color: p.ink2}]}>{data.description}</Text>
            </View>
          ) : null}
          {busy ? <Notice tone="info">{busy}</Notice> : null}
          {error ? <Notice tone="warn">操作失败：{error}</Notice> : null}

          {data ? <Text style={[styles.editorial, {color: p.ink}]}>目录 · {chapterCount} 章</Text> : null}
          {data?.chapters.length === 0 ? <Notice tone="info">来源没有返回可用章节。</Notice> : null}
          {chapterCount > pageSize ? (
            <View style={styles.actionRow}>
              <ExploreButton label="上一组" disabled={!!busy || chapterPage === 0} press={() => setChapterPage(n => Math.max(0, n - 1))} />
              <ExploreButton label="下一组" disabled={!!busy || (chapterPage + 1) * pageSize >= chapterCount} press={() => setChapterPage(n => Math.min(Math.ceil(chapterCount / pageSize) - 1, n + 1))} />
              <Text style={[styles.cardNote, {color: p.muted}]}>{chapterPage + 1}/{Math.ceil(chapterCount / pageSize)} 组</Text>
            </View>
          ) : null}
          {data?.chapters.slice(chapterPage * pageSize, (chapterPage + 1) * pageSize).map((chapter, index) => (
            <View key={`${chapter.id}:${index}`} style={[styles.sheetCard, {backgroundColor: p.card, borderColor: p.line}]}>
              <Text style={[styles.sourceTitle, {color: p.ink}]} numberOfLines={2}>{chapter.title}</Text>
              {!isBook ? (
                <View style={styles.actionRow}>
                  <ExploreButton label="预览第一页" disabled={!!busy} press={() => void chapterAction(chapter, false)} />
                  {Object.prototype.hasOwnProperty.call(saved, chapter.id) ? (
                    <ExploreButton
                      label="已入库 · 阅读"
                      disabled={!!busy}
                      press={() => { OpenLeafNativeModule.openReader(saved[chapter.id]); close(); }}
                    />
                  ) : (
                    <ExploreButton filled label="加入书库" disabled={!!busy} press={() => void chapterAction(chapter, true)} />
                  )}
                </View>
              ) : null}
            </View>
          ))}
        </>
      )}
    </ExploreSheet>
  );
}

const styles = StyleSheet.create({
  root: {flex: 1},
  scroll: {paddingBottom: 96},
  flex: {flex: 1},
  padded: {paddingHorizontal: 16, marginBottom: 8},
  pressed: {opacity: 0.78},
  disabled: {opacity: 0.45},
  rowBetween: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8},

  /* 1. 顶部编辑风标题栏 */
  topBar: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingTop: 14,
    paddingBottom: 12,
  },
  brandTitle: {fontSize: 28, fontWeight: '600', letterSpacing: 0.2},
  topActions: {flexDirection: 'row', alignItems: 'center', gap: 14},
  topToolBtn: {flexDirection: 'row', alignItems: 'center', gap: 5, paddingVertical: 6, paddingHorizontal: 4},
  topToolText: {fontSize: 13, fontWeight: '500'},

  /* 2. 双筛选胶囊下拉 */
  filterRow: {flexDirection: 'row', gap: 10, paddingHorizontal: 16, marginBottom: 12},
  filterCard: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    height: 44,
    paddingHorizontal: 14,
    borderRadius: 14,
    borderWidth: 1,
  },
  filterLabel: {fontSize: 13, fontWeight: '400'},
  filterValue: {flex: 1, fontSize: 14, fontWeight: '600'},

  /* 3. 通栏胶囊搜索框 */
  searchSection: {paddingHorizontal: 16, marginBottom: 20},
  searchPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    height: 46,
    paddingHorizontal: 16,
    borderRadius: 999,
    borderWidth: 1,
  },
  searchPlaceholder: {flex: 1, fontSize: 14},
  searchScopeHint: {fontSize: 12, marginTop: 7, paddingHorizontal: 4},
  recentSection: {marginBottom: 4},
  recentStrip: {flexDirection: 'row', gap: 14, paddingHorizontal: 16, paddingBottom: 18},
  recentBook: {width: 80, gap: 5},
  recentBookTitle: {fontSize: 12, lineHeight: 16, fontWeight: '500'},
  recentBookProgress: {fontSize: 11, fontVariant: ['tabular-nums']},

  /* 4. 「全部频道」横向方圆磁贴 */
  sectionHeadRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    marginBottom: 12,
  },
  sectionHeading: {fontSize: 22, fontWeight: '600'},
  sectionLinkBtn: {flexDirection: 'row', alignItems: 'center', gap: 2, paddingVertical: 4},
  sectionLinkText: {fontSize: 14, fontWeight: '500'},
  tileStrip: {flexDirection: 'row', gap: 10, paddingHorizontal: 16, paddingBottom: 18},
  channelTile: {
    width: 72,
    height: 82,
    borderRadius: 16,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 5,
    paddingHorizontal: 4,
  },
  tileIconWrap: {
    width: 34,
    height: 34,
    borderRadius: 10,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileLabel: {fontSize: 13},
  tileCount: {position: 'absolute', top: 6, right: 8, fontSize: 10, fontWeight: '600', fontVariant: ['tabular-nums']},

  /* 5. 当前频道域头 & 来源书架头 */
  domainHeadRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingTop: 4,
    paddingBottom: 10,
  },
  domainTitle: {fontSize: 21, fontWeight: '600'},
  domainActions: {flexDirection: 'row', alignItems: 'center', gap: 10},
  domainIconBtn: {width: 36, height: 36, borderRadius: 999, alignItems: 'center', justifyContent: 'center'},
  hairline: {height: StyleSheet.hairlineWidth, marginHorizontal: 16, marginBottom: 10},

  srcStrip: {flexDirection: 'row', gap: 8, paddingHorizontal: 16, paddingBottom: 10},
  srcPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 999,
    borderWidth: 1,
    maxWidth: 160,
  },
  srcPillText: {fontSize: 13},
  miniMark: {width: 18, height: 18, borderRadius: 5, alignItems: 'center', justifyContent: 'center'},
  miniMarkText: {fontSize: 9, fontWeight: '600'},

  shelfHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 16,
    paddingVertical: 6,
    marginBottom: 6,
  },
  siteMark: {width: 28, height: 28, borderRadius: 8, alignItems: 'center', justifyContent: 'center'},
  siteMarkText: {fontSize: 11, fontWeight: '600', letterSpacing: 0.3},
  shelfSourceName: {fontSize: 15, fontWeight: '600'},
  shelfEngine: {fontSize: 11, marginTop: 1},
  enterBtn: {paddingHorizontal: 8, paddingVertical: 6},
  enterBtnText: {fontSize: 14, fontWeight: '500'},

  collapsedCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    marginHorizontal: 16,
    marginBottom: 14,
    paddingHorizontal: 14,
    paddingVertical: 12,
    borderRadius: 14,
    borderWidth: 1,
  },
  collapsedText: {flex: 1, fontSize: 13},

  partTabs: {flexDirection: 'row', gap: 8, paddingHorizontal: 16, paddingBottom: 12},
  partChip: {paddingHorizontal: 14, paddingVertical: 7, borderRadius: 999, borderWidth: 1},
  partChipText: {fontSize: 13},

  /* 6. 3 列封面网格 + 详情列表 */
  feedWrap: {paddingHorizontal: 16},
  coverGrid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'space-between',
    rowGap: 16,
    paddingTop: 2,
  },
  gridCard: {gap: 5},
  gridTitle: {fontSize: 13, lineHeight: 18, fontWeight: '500', marginTop: 2},
  gridMeta: {fontSize: 11, lineHeight: 15},

  feedItem: {flexDirection: 'row', gap: 12, paddingVertical: 12, borderBottomWidth: StyleSheet.hairlineWidth},
  feedBody: {justifyContent: 'space-between', gap: 4},
  feedTitle: {fontSize: 16, fontWeight: '600'},
  feedAuthor: {fontSize: 12},
  feedDesc: {fontSize: 12, lineHeight: 18},
  tags: {flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2},
  tag: {paddingHorizontal: 8, paddingVertical: 2, borderRadius: 6},
  tagText: {fontSize: 11, fontWeight: '500'},

  cover: {borderRadius: 10, overflow: 'hidden', borderWidth: StyleSheet.hairlineWidth},
  coverFallback: {alignItems: 'center', justifyContent: 'center', padding: 8, gap: 6},
  coverFallbackTitle: {fontSize: 11, textAlign: 'center', lineHeight: 15},

  pager: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 10, paddingTop: 18},
  pagerBtn: {flex: 1, height: 40, borderRadius: 999, borderWidth: 1, alignItems: 'center', justifyContent: 'center'},
  pagerBtnText: {fontSize: 13, fontWeight: '600'},
  pagerCenter: {paddingHorizontal: 14, height: 40, borderRadius: 999, alignItems: 'center', justifyContent: 'center'},
  pagerCenterText: {fontSize: 13, fontWeight: '600', fontVariant: ['tabular-nums']},

  empty: {marginHorizontal: 16, marginTop: 6, borderRadius: 16, borderWidth: 1, padding: 20, alignItems: 'center', gap: 10},
  emptyTile: {width: 52, height: 52, borderRadius: 14, alignItems: 'center', justifyContent: 'center'},
  emptyTitle: {fontSize: 18, fontWeight: '600', textAlign: 'center'},
  emptyText: {fontSize: 13, lineHeight: 20, textAlign: 'center'},
  emptyActions: {flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center', gap: 10, marginTop: 4},

  card: {marginHorizontal: 16, borderRadius: 16, borderWidth: 1, padding: 16, gap: 10},
  sectionTitle: {fontSize: 18, fontWeight: '600'},
  cardNote: {fontSize: 12, lineHeight: 18},
  inputBox: {borderRadius: 12, borderWidth: 1, paddingHorizontal: 12, minHeight: 42, justifyContent: 'center'},
  input: {fontSize: 14, paddingVertical: 8},
  solidBtn: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 6, paddingHorizontal: 16, height: 40, borderRadius: 999},
  solidBtnText: {fontSize: 13, fontWeight: '600'},
  outlineBtn: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 6, paddingHorizontal: 14, height: 40, borderRadius: 999, borderWidth: 1},
  outlineBtnText: {fontSize: 13, fontWeight: '600'},
  hint: {fontSize: 13, textAlign: 'center', paddingVertical: 18},

  searchHead: {flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 12, paddingVertical: 10, borderBottomWidth: StyleSheet.hairlineWidth},
  backBtn: {width: 36, height: 36, alignItems: 'center', justifyContent: 'center'},
  searchInputWrap: {flex: 1, flexDirection: 'row', alignItems: 'center', gap: 6, height: 40, borderRadius: 999, borderWidth: 1, paddingHorizontal: 12},
  searchInput: {flex: 1, fontSize: 14, paddingVertical: 0},
  searchGo: {height: 40, paddingHorizontal: 16, borderRadius: 999, alignItems: 'center', justifyContent: 'center'},
  searchGoText: {fontSize: 13, fontWeight: '600'},
  searchBody: {padding: 16, gap: 12, paddingBottom: 48},
  directLinkBanner: {flexDirection: 'row', alignItems: 'center', gap: 10, padding: 12, borderRadius: 14, borderWidth: 1},
  directLinkTitle: {fontSize: 13, fontWeight: '600'},
  historyBlock: {gap: 8},
  searchLabel: {fontSize: 14, fontWeight: '600'},
  clearText: {fontSize: 12, fontWeight: '600'},
  chipWrap: {flexDirection: 'row', flexWrap: 'wrap', gap: 8},
  histChip: {flexDirection: 'row', alignItems: 'center', gap: 5, paddingHorizontal: 12, paddingVertical: 6, borderRadius: 999, borderWidth: 1},
  histChipText: {fontSize: 12},
  srcSelectChip: {paddingHorizontal: 12, paddingVertical: 6, borderRadius: 999, borderWidth: 1},
  srcSelectChipText: {fontSize: 12, fontWeight: '600'},
  searchMetaRow: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingVertical: 4},
  aggRow: {flexDirection: 'row', alignItems: 'center', gap: 6},
  aggText: {fontSize: 13, fontWeight: '600'},
  sortRow: {flexDirection: 'row', gap: 4},
  sortBtn: {paddingHorizontal: 10, paddingVertical: 5, borderRadius: 999},
  sortText: {fontSize: 12, fontWeight: '600'},

  toastWrap: {position: 'absolute', left: 24, right: 24, bottom: 86, alignItems: 'center'},
  toastText: {backgroundColor: 'rgba(28, 30, 27, 0.88)', color: '#F7F5F0', fontSize: 13, paddingHorizontal: 14, paddingVertical: 8, borderRadius: 999, overflow: 'hidden'},

  sheetBackdrop: {flex: 1, backgroundColor: 'rgba(0,0,0,0.38)', justifyContent: 'flex-end'},
  sheet: {maxHeight: '86%', borderTopLeftRadius: 24, borderTopRightRadius: 24, borderWidth: 1, overflow: 'hidden'},
  sheetHead: {flexDirection: 'row', alignItems: 'center', gap: 10, padding: 16, borderBottomWidth: StyleSheet.hairlineWidth},
  editorial: {fontSize: 18, fontWeight: '600', fontFamily: FONTS.serif},
  sheetBody: {padding: 16, gap: 10, paddingBottom: 32},
  sheetCard: {borderRadius: 16, borderWidth: 1, padding: 14, gap: 8},
  sheetIconTitle: {flexDirection: 'row', alignItems: 'center', gap: 10, flex: 1},
  sourceTitle: {fontSize: 15, fontWeight: '600'},
  actionRow: {flexDirection: 'row', alignItems: 'center', gap: 8, flexWrap: 'wrap'},
  exploreButton: {paddingHorizontal: 14, height: 36, borderRadius: 999, borderWidth: 1, alignItems: 'center', justifyContent: 'center'},
  smallBtnText: {fontSize: 12, fontWeight: '600'},
  detailHero: {flexDirection: 'row', gap: 12, alignItems: 'flex-start'},
  detailTitle: {fontSize: 18, fontWeight: '600', marginBottom: 4},
  detailBookBtn: {marginTop: 8, alignSelf: 'flex-start'},
  preview: {width: '100%', height: 420, borderRadius: 12},
});
