/**
 * Pure Explore-page helpers inspired by Hentai-Park's Discovery / HomeShelves / AggregateSearch
 * design guidelines (zero React Native runtime imports so Node unit tests run directly).
 */

import type {ExploreResult, ExploreSearchPage, ExploreSource} from './specs/OpenLeafNativeModule';

export type ExploreChannelId = 'BOOK' | 'COMIC' | 'AUDIO' | 'VIDEO' | 'OPDS' | 'WEB';
export type ExploreItem = ExploreResult & {sourceId: string; sourceName: string; engine: string; partTitle: string};

export type ExploreBadgeTone = {
  bg: string;
  fg: string;
};

/**
 * Deterministic muted-warm brand palette for source avatars (SourceAvatar / SiteMark),
 * maintaining >= 4.5:1 text contrast on each badge background.
 */
const BADGE_TONES: ExploreBadgeTone[] = [
  {bg: '#B84B39', fg: '#FFFFFF'}, // terracotta red (like EH badge)
  {bg: '#2E6B5E', fg: '#FFFFFF'}, // deep sage
  {bg: '#4A5B82', fg: '#FFFFFF'}, // slate indigo
  {bg: '#8C5E34', fg: '#FFFFFF'}, // warm umber
  {bg: '#6C4F7A', fg: '#FFFFFF'}, // muted plum
  {bg: '#3B6A78', fg: '#FFFFFF'}, // deep teal
  {bg: '#7A4D58', fg: '#FFFFFF'}, // dusty rosewood
  {bg: '#556B3D', fg: '#FFFFFF'}, // moss olive
];

export function stableHash(value: string): number {
  let h = 0;
  for (let i = 0; i < value.length; i++) {
    h = (h * 31 + value.charCodeAt(i)) | 0;
  }
  return Math.abs(h);
}

/**
 * Returns a deterministic high-contrast badge tone for a source ID or name.
 */
export function sourceBadgeTone(key: string): ExploreBadgeTone {
  const clean = (key || '').trim();
  if (!clean) return BADGE_TONES[0];
  return BADGE_TONES[stableHash(clean) % BADGE_TONES.length];
}

/**
 * Builds a compact 1–2 character monogram for a source badge (e.g. "E-Hentai" -> "EH",
 * "起点中文" -> "起", "Bika" -> "BI").
 */
export function sourceMonogram(name: string): string {
  const trimmed = (name || '').trim();
  if (!trimmed) return '源';
  const asciiWords = trimmed
    .replace(/[^A-Za-z0-9\s_-]+/g, ' ')
    .split(/[\s_-]+/)
    .filter(Boolean);
  if (asciiWords.length >= 2 && /^[A-Za-z0-9]/.test(trimmed)) {
    return (asciiWords[0][0] + asciiWords[1][0]).toUpperCase();
  }
  if (/^[A-Za-z0-9]{2,}/.test(trimmed)) {
    return trimmed.slice(0, 2).toUpperCase();
  }
  return Array.from(trimmed)[0] ?? '源';
}

/**
 * Detects whether a search input is a pasted direct HTTP(S) link so the Explore search bar
 * can offer a one-tap jump to the built-in Web Reader (inspired by Hentai-Park's link paste).
 */
export function parseDirectUrl(input: string): string | null {
  const trimmed = (input || '').trim();
  if (!trimmed || trimmed.length > 4096 || /\s/.test(trimmed)) return null;
  if (!/^https?:\/\/[^/\s?#]+/i.test(trimmed)) return null;
  return trimmed;
}

/**
 * Returns the recommended cover aspect ratio (width / height) per media channel:
 * - VIDEO: 16:9 widescreen
 * - AUDIO: 1:1 album square
 * - BOOK / COMIC / OPDS / WEB: 0.70 portrait cover
 */
export function aspectForChannel(channel: ExploreChannelId): number {
  if (channel === 'VIDEO') return 16 / 9;
  if (channel === 'AUDIO') return 1;
  return 0.7;
}

/**
 * Returns the recommended grid column count per media channel on phone screens.
 */
export function gridColumnsForChannel(channel: ExploreChannelId): number {
  return channel === 'VIDEO' ? 2 : 3;
}

/** 封面网格的页边距与列间距（dp），与探索页 feedWrap 的水平内边距保持一致。 */
export const GRID_PAGE_PADDING = 20;
export const GRID_GAP = 10;

/**
 * 按屏宽反算单个封面卡片的宽度（dp），避免写死百分比导致换字号或宽屏时列宽错位。
 * 借鉴 Hentai-Park Discovery 的 tileWidth 算法：可用宽度减去页边距与列间距后均分。
 * 向下取整留出亚像素余量：Yoga 内部用 32 位浮点布局，卡片宽度贴着容器边界时
 * 1e-5 级的溢出就足以让 flexWrap 把最后一张卡甩到下一行。
 * 非正数屏宽或列数时返回 0，由调用方回退到百分比宽度。
 */
export function gridTileWidth(screenWidth: number, columns: number): number {
  if (!Number.isFinite(screenWidth) || !Number.isFinite(columns) || screenWidth <= 0 || columns < 1) return 0;
  const available = screenWidth - GRID_PAGE_PADDING * 2 - GRID_GAP * (columns - 1);
  return available > 0 ? Math.floor(available / columns) : 0;
}

/**
 * Formats the live scope summary displayed beneath the capsule search bar.
 */
export function buildSearchSummary(scopeLabel: string, channelLabel: string): string {
  const scope = (scopeLabel || '').trim() || '全部来源';
  const ch = (channelLabel || '').trim() || '全部类型';
  return `聚合搜索：${scope}、${ch}`;
}

export function dedupeByKey<T extends {id?: string; title?: string}>(rows: T[]): T[] {
  const seen = new Set<string>();
  return rows.filter(row => {
    const id = row.id?.trim();
    const title = id ? '' : row.title?.trim().toLowerCase();
    if (!id && !title) return false;
    const key = id ? `id:${id}` : `title:${title}`;
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

export type SearchSection = {
  id: string;
  items: ExploreItem[];
  page: number;
  next: ExploreSearchPage['next'];
  requestedPage: number;
  queued: boolean;
  pending: boolean;
  failure: string;
  exhausted: boolean;
  probeIds?: ReadonlySet<string>;
};

function searchFailure(error: unknown): string {
  if ((error as {code?: string} | null)?.code === 'EXPLORE_BUSY') return '本机任务较多，请稍后重试';
  return (error instanceof Error ? error.message : String(error ?? '')) || '搜索失败';
}

function acceptPage(section: SearchSection, source: ExploreSource, response: ExploreSearchPage): SearchSection {
  if (response.page !== section.requestedPage) throw new Error('来源返回的页码不匹配，请重试');
  // Compare the source IDs before any title fallback, matching Android pagination.
  const previous = section.probeIds;
  const ids = previous || response.next === 'unknown' ? new Set(response.items.map(row => row.id)) : undefined;
  if (previous && ids && response.page > section.page) {
    if (!ids.size || (previous.size === ids.size && response.items.every(row => previous.has(row.id)))) {
      return {...section, pending: false, next: 'no', exhausted: true, probeIds: undefined};
    }
  }
  const items = dedupeByKey(response.items).map(item => ({...item, sourceId: source.id, sourceName: source.name,
    engine: source.engine, partTitle: '搜索结果'}));
  return {...section, items, pending: false, page: response.page, next: response.next, exhausted: false,
    probeIds: response.next === 'unknown' ? ids : undefined};
}

let requestSequence = 0;

/** 一个弹窗共用两个请求位。只有当前查询的成功响应能替换该来源已显示的页。 */
export function createExploreSearch(
  request: (id: string, text: string, page: number, requestId: string) => Promise<ExploreSearchPage>,
  abort: (requestId: string) => void,
  publish: (sections: SearchSection[]) => void,
) {
  let sections: SearchSection[] = [];
  let sources = new Map<string, ExploreSource>();
  let text = '';
  let generation = 0;
  const running = new Set<string>();
  const waiting: SearchSection[] = [];

  function cancel() {
    generation++;
    waiting.length = 0;
    sections = [];
    for (const id of running) abort(id);
  }

  function replace(next: SearchSection) {
    sections = sections.map(s => s.id === next.id ? next : s);
    publish(sections);
  }

  async function load(section: SearchSection) {
    const ticket = generation;
    const source = sources.get(section.id)!;
    const active = {...section, queued: false};
    const requestId = `search-${++requestSequence}`;
    running.add(requestId);
    replace(active);
    try {
      const response = await request(active.id, text, active.requestedPage, requestId);
      if (ticket === generation) replace(acceptPage(active, source, response));
    } catch (error) {
      if (ticket === generation) replace({...active, pending: false, failure: searchFailure(error)});
    } finally {
      running.delete(requestId);
      drain();
    }
  }

  function drain() {
    while (running.size < 2 && waiting.length) void load(waiting.shift()!);
  }

  function start(query: string, targets: ExploreSource[]) {
    cancel();
    text = query;
    sources = new Map(targets.map(src => [src.id, src]));
    sections = Array.from(sources.keys(), id => ({id, items: [], page: 0, next: 'no', requestedPage: 1,
      queued: true, pending: true, failure: '', exhausted: false}));
    publish(sections);
    waiting.push(...sections);
    drain();
  }

  function page(section: SearchSection, wanted: number) {
    // Reject duplicate taps, including stale button handlers from the previous render.
    if (section.pending || !sections.includes(section) || wanted < 1 || wanted > 1000) return;
    const retry = section.failure && wanted === section.requestedPage;
    if (!retry && wanted !== section.page - 1 && !(wanted === section.page + 1 && section.next !== 'no')) return;
    const queued = {...section, requestedPage: wanted, queued: true, pending: true, failure: ''};
    replace(queued);
    waiting.push(queued);
    drain();
  }

  return {start, page, cancel};
}
