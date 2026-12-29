import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {AppState, Pressable, ScrollView, StyleSheet, Text, TextInput, View} from 'react-native';
import OpenLeafNativeModule, {type Overview} from '../specs/OpenLeafNativeModule';
import {FONTS, PALETTES, THEME_LABELS, THEME_NAMES, type ThemeName, safeNativeCall, useSettings} from '../theme';
import {openNativeScreen} from '../native';
import Icon, {type IconName} from '../components/Icon';
import {
  ActionRow,
  Button,
  CapabilityNote,
  Group,
  Notice,
  PageHeader,
  StepperRow,
  SubPage,
  ToggleRow,
} from '../components/Chrome';

type Sub = 'display' | 'web' | 'about';

type Entry = {
  key: string;
  icon: IconName;
  tone: 'accent' | 'warm';
  title: string;
  detail: string;
  keywords: string;
  /** 原生白名单入口；与 sub 二选一。 */
  screen?: Parameters<typeof openNativeScreen>[0];
  params?: Parameters<typeof openNativeScreen>[1];
  sub?: Sub;
};

/** 素笺「我的」分组；每个原生项都对应 openNative 白名单分支，子页项在 RN 内展开。 */
const GROUPS: {title: string; entries: Entry[]}[] = [
  {
    title: '阅读积累',
    entries: [
      {key: 'stats', icon: 'BarChart3', tone: 'accent', title: '阅读统计', detail: '时长、趋势与阅读记录', keywords: '统计 时长 记录 热力图 连续', screen: 'stats'},
      {key: 'ideas', icon: 'MessageSquareQuote', tone: 'warm', title: '想法与批注', detail: '书摘、随记、思维导图与导出', keywords: '笔记 批注 书摘 想法 导出 markdown', screen: 'ideas'},
      {key: 'tts', icon: 'Headphones', tone: 'accent', title: '听书与朗读', detail: '系统 TTS、倍速与定时停止', keywords: '朗读 听书 tts 语音 定时', screen: 'tts'},
    ],
  },
  {
    title: '阅读偏好与扩展',
    entries: [
      {key: 'display', icon: 'Eye', tone: 'accent', title: '阅读与显示', detail: '主题、字体排版、翻页、亮度与动效', keywords: '主题 外观 夜间 字号 行距 衬线 单手 动效 显示 排版 设置 字体 段距 页边距 字距 翻页 简繁 亮度 阅读器', sub: 'display'},
      {key: 'extensionPack', icon: 'Puzzle', tone: 'warm', title: '扩展包', detail: '安装与管理本机扩展包', keywords: '扩展 插件 扩展包', screen: 'extensionPack'},
    ],
  },
  {
    title: '文件任务与数据',
    entries: [
      {key: 'localFiles', icon: 'FolderCog', tone: 'accent', title: '本地文件管理', detail: '浏览、打开与管理本机文件', keywords: '文件 本地 管理', screen: 'localFiles'},
      {key: 'textCleaner', icon: 'Wand2', tone: 'warm', title: '文本清洁', detail: '移除固定广告并检查疑似乱码', keywords: '文本 清洁 广告 乱码 TXT Markdown', screen: 'textCleaner'},
      {key: 'folderImport', icon: 'FolderInput', tone: 'accent', title: '导入本机书籍', detail: '选择目录批量导入', keywords: '导入 目录 扫描 文件夹', screen: 'folderImport'},
      {key: 'storage', icon: 'HardDrive', tone: 'warm', title: '存储空间分析', detail: '找出大文件、清理缓存', keywords: '空间 大文件 清理 存储 缓存', screen: 'folderImport', params: {storageAnalysis: true}},
      {key: 'organize', icon: 'FolderTree', tone: 'accent', title: '分组管理', detail: '新建、重命名、删除分组', keywords: '分组 文件夹 整理', screen: 'organize', params: {action: 'create'}},
      {key: 'jobs', icon: 'ListChecks', tone: 'accent', title: '任务中心', detail: '导入、下载与缓存的后台进度', keywords: '任务 下载 后台 进度', screen: 'jobs'},
      {key: 'backup', icon: 'DatabaseBackup', tone: 'warm', title: '备份与恢复', detail: '整库打包导出与恢复', keywords: '备份 恢复 导出 迁移', screen: 'backup'},
    ],
  },
  {
    title: '来源',
    entries: [
      {key: 'legado', icon: 'Server', tone: 'accent', title: '书源管理', detail: 'Legado 书源导入、测试与搜索', keywords: '书源 legado 网文 搜索', screen: 'legado'},
      {key: 'catalog', icon: 'Library', tone: 'accent', title: 'OPDS 书目', detail: '订阅与浏览 OPDS 目录', keywords: 'opds 目录 订阅 书目', screen: 'catalog'},
      {key: 'mediaSources', icon: 'Film', tone: 'warm', title: '媒体来源', detail: '漫画、音乐、视频在线来源', keywords: '漫画 音乐 视频 来源 在线', screen: 'mediaSources'},
      {key: 'web', icon: 'Globe', tone: 'accent', title: '网页浏览', detail: '打开 HTTPS 网页并可存为书籍', keywords: '网页 浏览 网址 https', sub: 'web'},
    ],
  },
  {
    title: '关于',
    entries: [
      {key: 'about', icon: 'Info', tone: 'accent', title: '关于与许可', detail: '版本、许可与数据说明', keywords: '关于 版本 许可 agpl', sub: 'about'},
    ],
  },
];

const ALL_ENTRIES = GROUPS.flatMap(g => g.entries);

function splitBytes(n?: number): [string, string] {
  if (typeof n !== 'number' || !Number.isFinite(n) || n < 0) return ['—', ''];
  if (n < 1024) return [String(Math.round(n)), 'B'];
  const kb = n / 1024;
  const kbLabel = kb.toFixed(1);
  if (Number(kbLabel) < 1024) return [kbLabel, 'KB'];
  const mb = kb / 1024;
  const mbLabel = mb.toFixed(1);
  return Number(mbLabel) >= 1024 ? [(mb / 1024).toFixed(1), 'GB'] : [mbLabel, 'MB'];
}
function formatBytes(n?: number): string {
  const [value, unit] = splitBytes(n);
  return unit ? `${value} ${unit}` : value;
}
function readingTime(sec?: number): [string, string] {
  if (typeof sec !== 'number' || !Number.isFinite(sec) || sec < 0) return ['—', ''];
  if (sec < 60) return [String(Math.floor(sec)), '秒'];
  if (sec < 3600) return [String(Math.floor(sec / 60)), '分钟'];
  return [(sec / 3600).toFixed(1), '小时'];
}

export default function MineScreen(): React.JSX.Element {
  const {palette: p, settings, setSetting, setTheme} = useSettings();
  const [query, setQuery] = useState('');
  const [sub, setSub] = useState<Sub | null>(null);
  const [url, setUrl] = useState('');
  const [urlError, setUrlError] = useState('');
  const [overview, setOverview] = useState<Overview | null>(null);
  const [clearingCache, setClearingCache] = useState(false);
  const [cacheFeedback, setCacheFeedback] = useState('');

  const requestId = useRef(0);
  const refreshOverview = useCallback(() => {
    const id = ++requestId.current;
    Promise.resolve()
      .then(() => OpenLeafNativeModule.getOverview())
      .then(o => { if (id === requestId.current) setOverview(o); })
      .catch(() => { if (id === requestId.current) setOverview(null); });
  }, []);

  useEffect(() => {
    if (sub) return;
    refreshOverview();
    const subscription = AppState.addEventListener('change', state => {
      if (state === 'active') refreshOverview();
    });
    return () => { requestId.current++; subscription.remove(); };
  }, [sub, refreshOverview]);
  const [duration, unit] = readingTime(overview?.readSeconds);

  const clearEvictableCache = async () => {
    if (clearingCache) return;
    setClearingCache(true);
    setCacheFeedback('');
    try {
      const res = await OpenLeafNativeModule.clearCache();
      if (res.freedBytes > 0) {
        setCacheFeedback(`已清理 ${formatBytes(res.freedBytes)} 可重建缓存（删除 ${res.deletedFiles} 个文件），书库与阅读进度未受影响。`);
      } else {
        setCacheFeedback('当前暂无可清理的可重建缓存。');
      }
      refreshOverview();
    } catch {
      setCacheFeedback('缓存清理失败，请稍后重试。');
    } finally {
      setClearingCache(false);
    }
  };

  const hits = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return [];
    return ALL_ENTRIES.filter(e => `${e.title} ${e.detail} ${e.keywords}`.toLowerCase().includes(q));
  }, [query]);

  const src = overview?.sources;
  const bookSources = src ? (src.books ?? 0) : undefined;
  const mediaSourceCount = src ? (src.comics ?? 0) + (src.music ?? 0) + (src.video ?? 0) : undefined;
  const values: Record<string, string | undefined> = {
    stats: overview ? `${duration} ${unit}`.trim() : undefined,
    ideas: overview ? `${overview.ideas} 条` : undefined,
    display: THEME_LABELS[settings.theme],
    localFiles: overview ? formatBytes(overview.libraryBytes) : undefined,
    storage: overview ? formatBytes(overview.cacheBytes) : undefined,
    legado: typeof bookSources === 'number' ? `${bookSources} 个` : undefined,
    catalog: src ? `${src.opds ?? 0} 个` : undefined,
    mediaSources: typeof mediaSourceCount === 'number' ? `${mediaSourceCount} 个` : undefined,
  };

  const open = (e: Entry) => {
    if (e.sub) setSub(e.sub);
    else if (e.screen) openNativeScreen(e.screen, e.params);
  };
  const openWeb = () => {
    const value = url.trim();
    if (!/^https:\/\/\S+$/i.test(value)) {
      setUrlError('请输入以 https:// 开头的网址。');
      return;
    }
    setUrlError('');
    openNativeScreen('web', {url: value});
  };

  const row = (e: Entry, last: boolean) => (
    <Pressable
      key={e.key}
      accessibilityRole="button"
      accessibilityLabel={e.title}
      onPress={() => open(e)}
      style={({pressed}) => [
        styles.row,
        {backgroundColor: pressed ? p.rail : 'transparent', borderBottomColor: p.line, borderBottomWidth: last ? 0 : StyleSheet.hairlineWidth},
      ]}>
      <View style={[styles.rowIcon, {backgroundColor: e.tone === 'warm' ? p.warmSoft : p.accentSoft}]}>
        <Icon name={e.icon} size={18} color={e.tone === 'warm' ? p.seal : p.cloth} />
      </View>
      <View style={styles.flex}>
        <Text style={[styles.rowTitle, {color: p.ink}]} numberOfLines={1}>{e.title}</Text>
        <Text style={[styles.rowDetail, {color: p.ink2}]} numberOfLines={1}>{e.detail}</Text>
      </View>
      {values[e.key] ? <Text style={[styles.rowValue, {color: p.muted}]}>{values[e.key]}</Text> : null}
      <Icon name="ChevronRight" size={18} color={p.muted} />
    </Pressable>
  );

  if (sub === 'display') {
    return (
      <SubPage title="阅读与显示" onBack={() => setSub(null)}>
        <Text style={[styles.groupLabel, {color: p.ink2}]}>界面主题 · 阅读器纸色按亮度对应</Text>
        <View style={styles.themes}>
          {THEME_NAMES.map((name: ThemeName) => {
            const t = PALETTES[name];
            const on = settings.theme === name;
            return (
              <Pressable
                key={name}
                accessibilityRole="radio"
                accessibilityLabel={THEME_LABELS[name]}
                accessibilityState={{selected: on}}
                onPress={() => setTheme(name)}
                style={[styles.themeCard, {backgroundColor: t.paper, borderColor: on ? p.cloth : p.line, borderWidth: on ? 2 : 1}]}>
                <View style={[styles.themeSwatch, {backgroundColor: t.card, borderColor: t.line}]}>
                  <View style={[styles.themeLine, {backgroundColor: t.ink, width: '70%'}]} />
                  <View style={[styles.themeLine, {backgroundColor: t.ink2, width: '50%'}]} />
                  <View style={[styles.themeDot, {backgroundColor: t.cloth}]} />
                </View>
                <Text style={[styles.themeLabel, {color: t.ink}]}>{THEME_LABELS[name]}</Text>
              </Pressable>
            );
          })}
        </View>

        <Text style={[styles.groupLabel, {color: p.ink2}]}>阅读偏好 · 与原生阅读器共用，改动即时保存</Text>
        <Group>
          <StepperRow
            label="正文字号"
            value={settings.textScale}
            min={0.7}
            max={2}
            step={0.1}
            format={v => `${Math.round(v * 20)}`}
            onChange={v => setSetting('textScale', v)}
          />
          <StepperRow
            label="行距"
            value={settings.lineHeight}
            min={1}
            max={2}
            step={0.25}
            format={v => v.toFixed(2)}
            onChange={v => setSetting('lineHeight', v)}
          />
          <ToggleRow label="衬线正文" detail="使用内置宋体风格字体；自选字体不会被覆盖" value={settings.serifBody} onChange={v => setSetting('serifBody', v)} />
          <ToggleRow label="单手握持" detail="常用操作靠近拇指区" value={settings.grip} onChange={v => setSetting('grip', v)} />
          <ToggleRow label="界面动效" detail="关闭后减少过渡动画" value={settings.motion} onChange={v => setSetting('motion', v)} />
          <ActionRow icon="Settings" title="排版、翻页与亮度" detail="段距、页边距、字距、简繁及完整阅读设置" onPress={() => openNativeScreen('settings')} />
        </Group>
      </SubPage>
    );
  }

  if (sub === 'web') {
    return (
      <SubPage title="网页浏览" onBack={() => setSub(null)}>
        <View style={styles.pad}>
          <Text style={[styles.label, {color: p.ink2}]}>HTTPS 网址</Text>
          <View style={[styles.input, {backgroundColor: p.card, borderColor: p.line}]}>
            <TextInput
              value={url}
              onChangeText={setUrl}
              autoCapitalize="none"
              autoCorrect={false}
              keyboardType="url"
              placeholder="https://"
              placeholderTextColor={p.muted}
              style={[styles.inputText, {color: p.ink}]}
            />
          </View>
          {urlError ? <Text style={[styles.err, {color: p.danger}]}>{urlError}</Text> : null}
          <Button label="在原生网页页打开" onPress={openWeb} />
        </View>
        <CapabilityNote>出于安全，仅允许 HTTPS；网页在应用内原生浏览页打开，可保存为书籍。</CapabilityNote>
      </SubPage>
    );
  }

  if (sub === 'about') {
    return (
      <SubPage title="关于青简" onBack={() => setSub(null)}>
        <View style={styles.pad}>
          <Text style={[styles.aboutTitle, {color: p.ink, fontFamily: FONTS.serif}]}>青简 OpenLeaf {safeNativeCall(() => OpenLeafNativeModule.appVersion(), '—')}</Text>
          <Text style={[styles.aboutText, {color: p.ink2}]}>
            本地优先的阅读与媒体应用。外围界面以 React Native 实现（素笺设计语言），阅读器、播放器、导入与备份由原生页面承担，数据只存在本机。
          </Text>
          <Text style={[styles.aboutText, {color: p.ink2}]}>以 AGPL-3.0 许可发布。</Text>
        </View>
      </SubPage>
    );
  }

  const [cacheNum, cacheUnit] = splitBytes(overview?.cacheBytes);
  const stats: {icon: IconName; label: string; value: string; unit: string; screen: Parameters<typeof openNativeScreen>[0]; params?: Parameters<typeof openNativeScreen>[1]}[] = [
    {icon: 'Clock', label: '累计阅读', value: duration, unit, screen: 'stats'},
    {icon: 'MessageSquareQuote', label: '想法批注', value: overview ? String(overview.ideas) : '—', unit: '条', screen: 'ideas'},
    {icon: 'HardDrive', label: '缓存占用', value: cacheNum, unit: cacheUnit, screen: 'folderImport', params: {storageAnalysis: true}},
  ];

  return (
    <ScrollView style={styles.root} contentContainerStyle={styles.scroll} keyboardShouldPersistTaps="handled">
      <PageHeader title="我的" subtitle="阅读记录、文件与来源、偏好设置" />

      <View style={[styles.search, {backgroundColor: p.card, borderColor: p.line}]}>
        <Icon name="Search" size={18} color={p.muted} />
        <TextInput
          value={query}
          onChangeText={setQuery}
          placeholder="搜索功能：如 统计、批注、扩展、缓存、备份…"
          placeholderTextColor={p.muted}
          style={[styles.searchInput, {color: p.ink}]}
        />
        {query ? (
          <Pressable accessibilityRole="button" accessibilityLabel="清除" onPress={() => setQuery('')} hitSlop={8}>
            <Icon name="X" size={16} color={p.muted} />
          </Pressable>
        ) : null}
      </View>

      {query.trim() ? (
        <>
          <Text style={[styles.groupLabel, {color: p.ink2}]}>找到 {hits.length} 项</Text>
          {hits.length ? (
            <View style={[styles.card, {backgroundColor: p.card, borderColor: p.line}]}>
              {hits.map((e, i) => row(e, i === hits.length - 1))}
            </View>
          ) : (
            <Notice tone="warn">没有匹配的功能，换个关键词试试。</Notice>
          )}
        </>
      ) : (
        <>
          {overview?.degraded ? (
            <Notice tone="warn">
              {overview.degradationMessage || '部分本机统计读取失败，当前数值可能不完整，不影响本地书籍与阅读进度。'}
            </Notice>
          ) : null}

          {cacheFeedback ? <Notice>{cacheFeedback}</Notice> : null}

          <View style={styles.stats}>
            {stats.map(s => (
              <Pressable
                key={s.label}
                accessibilityRole="button"
                accessibilityLabel={`${s.label} ${s.value} ${s.unit}`}
                onPress={() => openNativeScreen(s.screen, s.params)}
                style={({pressed}) => [styles.stat, {backgroundColor: pressed ? p.rail : p.card, borderColor: p.line}]}>
                <View style={styles.statHead}>
                  <Icon name={s.icon} size={14} color={p.muted} />
                  <Text style={[styles.statLabel, {color: p.muted}]} numberOfLines={1}>{s.label}</Text>
                </View>
                <Text style={styles.statValueLine} numberOfLines={1}>
                  <Text style={[styles.statValue, {color: p.ink, fontFamily: FONTS.serif}]}>{s.value}</Text>
                  {s.unit ? <Text style={[styles.statUnit, {color: p.ink2}]}> {s.unit}</Text> : null}
                </Text>
              </Pressable>
            ))}
          </View>

          <View style={styles.cacheBar}>
            <Button
              label={clearingCache ? '正在清理可重建缓存…' : `清理可重建缓存${typeof overview?.evictableCacheBytes === 'number' ? `（${formatBytes(overview.evictableCacheBytes)}）` : ''}`}
              onPress={clearEvictableCache}
            />
          </View>

          {GROUPS.map(g => (
            <View key={g.title}>
              <Text style={[styles.groupLabel, {color: p.ink2}]}>{g.title}</Text>
              <View style={[styles.card, {backgroundColor: p.card, borderColor: p.line}]}>
                {g.entries.map((e, i) => row(e, i === g.entries.length - 1))}
              </View>
            </View>
          ))}
        </>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  root: {flex: 1},
  scroll: {paddingBottom: 24},
  flex: {flex: 1, minWidth: 0},
  pad: {padding: 16, gap: 10},
  search: {flexDirection: 'row', alignItems: 'center', gap: 10, marginHorizontal: 16, minHeight: 48, paddingHorizontal: 14, borderWidth: 1, borderRadius: 16},
  searchInput: {flex: 1, fontSize: 14, paddingVertical: 10},
  stats: {flexDirection: 'row', gap: 10, paddingHorizontal: 16, marginTop: 14},
  cacheBar: {paddingHorizontal: 16, marginTop: 10},
  stat: {flex: 1, padding: 12, borderWidth: 1, borderRadius: 16, gap: 8},
  statHead: {flexDirection: 'row', alignItems: 'center', gap: 5},
  statLabel: {fontSize: 12, flexShrink: 1},
  statValueLine: {},
  statValue: {fontSize: 22, fontWeight: '700', fontVariant: ['tabular-nums']},
  statUnit: {fontSize: 12},
  groupLabel: {fontSize: 13, fontWeight: '700', paddingHorizontal: 20, marginTop: 20, marginBottom: 8},
  card: {marginHorizontal: 16, borderWidth: 1, borderRadius: 16, overflow: 'hidden'},
  row: {flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 60, paddingHorizontal: 14, paddingVertical: 11},
  rowIcon: {width: 36, height: 36, borderRadius: 10, alignItems: 'center', justifyContent: 'center'},
  rowTitle: {fontSize: 14, fontWeight: '600'},
  rowDetail: {fontSize: 12, marginTop: 2},
  rowValue: {fontSize: 12, fontVariant: ['tabular-nums']},
  themes: {flexDirection: 'row', gap: 8, paddingHorizontal: 16},
  themeCard: {flex: 1, borderRadius: 14, padding: 8, alignItems: 'center', gap: 6},
  themeSwatch: {width: '100%', height: 46, borderRadius: 8, borderWidth: 1, padding: 6, gap: 4},
  themeLine: {height: 3, borderRadius: 2},
  themeDot: {position: 'absolute', right: 6, bottom: 6, width: 10, height: 10, borderRadius: 5},
  themeLabel: {fontSize: 12, fontWeight: '600'},
  label: {fontSize: 12, fontWeight: '600'},
  input: {borderWidth: 1, borderRadius: 12, paddingHorizontal: 12},
  inputText: {fontSize: 14, paddingVertical: 10},
  err: {fontSize: 12},
  aboutTitle: {fontSize: 20, fontWeight: '700'},
  aboutText: {fontSize: 13, lineHeight: 21},
});
