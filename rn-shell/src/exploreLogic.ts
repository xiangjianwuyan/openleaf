/**
 * Pure Explore-page helpers inspired by Hentai-Park's Discovery / HomeShelves / AggregateSearch
 * design guidelines (zero React Native runtime imports so Node unit tests run directly).
 */

export type ExploreChannelId = 'BOOK' | 'COMIC' | 'AUDIO' | 'VIDEO' | 'OPDS' | 'WEB';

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
    const key = `${row.id || row.title || ''}`.trim().toLowerCase();
    if (!key || seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}
