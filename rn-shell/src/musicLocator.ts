import type {MusicTrack} from './specs/OpenLeafNativeModule';

export type MusicGroup = 'track' | 'artist' | 'album' | 'folder';

export interface MusicLocatorState {
  group: MusicGroup;
  groupKey: string | null;
  query: string;
}

/** 从 SAF / file Uri 提取父目录名，作为「文件夹」分组键；与原生 LocalMusicTrack.folderName 同语义。 */
function folderOf(uri: string): string {
  if (!uri) return '根目录';
  const decoded = uri.replace(/%2F/gi, '/').replace(/%3A/gi, ':');
  const slash = decoded.lastIndexOf('/');
  if (slash <= 0) return '根目录';
  const prev = decoded.lastIndexOf('/', slash - 1);
  const colon = decoded.lastIndexOf(':', slash - 1);
  const start = Math.max(prev, colon);
  const folder = decoded.slice(start + 1, slash).trim();
  return !folder || folder === 'document' || folder === 'tree' ? '根目录' : folder;
}

function groupKeyOf(track: MusicTrack, group: MusicGroup): string {
  if (group === 'artist') return track.artist || '未知歌手';
  if (group === 'album') return track.album || '未知专辑';
  if (group === 'folder') return folderOf(track.uri);
  return '';
}

/** 分组摘要、曲目行和定位共用同一批搜索结果，分组下钻只收窄曲目行。 */
export function musicLibraryView(tracks: MusicTrack[], {group, groupKey, query}: MusicLocatorState) {
  const q = query.trim().toLowerCase();
  const matches = !q ? tracks : tracks.filter(t =>
    [t.title, t.artist, t.album].some(v => (v || '').toLowerCase().includes(q)) || folderOf(t.uri).toLowerCase().includes(q),
  );
  const rows = groupKey === null ? matches : matches.filter(t => groupKeyOf(t, group) === groupKey);
  const counts = new Map<string, number>();
  if (group !== 'track' && groupKey === null) {
    for (const t of matches) {
      const key = groupKeyOf(t, group);
      counts.set(key, (counts.get(key) || 0) + 1);
    }
  }
  const groupOptions = [...counts.entries()].sort((a, b) => a[0].localeCompare(b[0], 'zh-Hans-CN'));
  return {matches, rows, groupOptions};
}

/** 同一音源的 CUE 分轨也必须按完整 URI 区分。 */
export function resolveMusicLocatorState(
  state: MusicLocatorState,
  matches: readonly MusicTrack[],
  targetUri: string,
): MusicLocatorState {
  const target = matches.find(track => track.uri === targetUri);
  if (target && (state.group === 'track' || groupKeyOf(target, state.group) === state.groupKey)) return state;
  return {group: 'track', groupKey: null, query: target ? state.query : ''};
}
