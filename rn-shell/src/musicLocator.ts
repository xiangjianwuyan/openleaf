export type MusicGroup = 'track' | 'artist' | 'album' | 'folder';

export interface MusicLocatorState {
  group: MusicGroup;
  groupKey: string | null;
  query: string;
}

interface MusicList {
  matches: readonly {uri: string}[];
  rows: readonly {uri: string}[];
}

/** Return a list state in which the exact media URI has a renderable row. */
export function resolveMusicLocatorState(
  state: MusicLocatorState,
  {matches, rows}: MusicList,
  targetUri: string,
): MusicLocatorState {
  const isTarget = (track: {uri: string}) => track.uri === targetUri;
  const rowView = state.group === 'track' || state.groupKey !== null;
  if (rowView && rows.some(isTarget)) return state;
  return {
    group: 'track',
    groupKey: null,
    query: matches.some(isTarget) ? state.query : '',
  };
}
