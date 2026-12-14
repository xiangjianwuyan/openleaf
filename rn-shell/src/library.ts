import React, {createContext, useCallback, useContext, useEffect, useRef, useState} from 'react';
import {AppState, DeviceEventEmitter} from 'react-native';
import OpenLeafNativeModule, {type Library, type LibraryBook, type Playback} from './specs/OpenLeafNativeModule';
import {safeNativeCall} from './theme';
import {withLibraryDeadline} from './libraryDeadline';

/**
 * 书库数据：一次 getLibrary 取全量（书 + 收藏/标签/文件夹/时间 + 文件夹表），
 * 排序/筛选在 RN 内完成；任何写操作完成后统一 reload，避免本地状态与原生库分叉。
 * 从原生页返回（AppState active）时自动刷新。
 */
export function useLibrary(): {
  library: Library;
  loading: boolean;
  error: string;
  reload: () => Promise<void>;
} {
  const [library, setLibrary] = useState<Library>({books: [], folders: []});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const alive = useRef(true);
  const seq = useRef(0);

  const reload = useCallback(async () => {
    const mine = ++seq.current;
    setLoading(true);
    setError('');
    try {
      const next = await withLibraryDeadline(OpenLeafNativeModule.getLibrary());
      // 只采纳最新一次请求：AppState 刷新与写后刷新可能乱序完成。
      if (!alive.current || mine !== seq.current) return;
      setLibrary({books: next?.books ?? [], folders: next?.folders ?? []});
      setError('');
    } catch (e) {
      if (alive.current && mine === seq.current) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (alive.current && mine === seq.current) setLoading(false);
    }
  }, []);

  useEffect(() => {
    alive.current = true;
    reload();
    const sub = AppState.addEventListener('change', s => {
      if (s === 'active') reload();
    });
    // A picker import can finish after the launcher is already active.
    const changes = DeviceEventEmitter.addListener('OpenLeafLibraryChanged', reload);
    return () => {
      alive.current = false;
      sub.remove();
      changes.remove();
    };
  }, [reload]);

  return {library, loading, error, reload};
}

export type ReadStatus = 'reading' | 'unread' | 'done';
/** 书库与「我的」共用的阅读状态口径：打开过或有进度即「在读」，进度 ≥99.5% 为「读完」。 */
export function readStatus(b: LibraryBook): ReadStatus {
  if (b.progress >= 0.995) return 'done';
  if (b.progress > 0 || b.opened > 0) return 'reading';
  return 'unread';
}

export type SortKey = 'lastRead' | 'addedAt' | 'title' | 'progress';
export const SORT_LABELS: Record<SortKey, string> = {
  lastRead: '最近阅读', addedAt: '最近加入', title: '书名', progress: '阅读进度',
};

export function sortBooks(books: LibraryBook[], key: SortKey): LibraryBook[] {
  const list = [...books];
  switch (key) {
    case 'lastRead':
      return list.sort((a, b) => (b.opened || 0) - (a.opened || 0) || (b.added || 0) - (a.added || 0));
    case 'addedAt':
      return list.sort((a, b) => (b.added || 0) - (a.added || 0));
    case 'title':
      return list.sort((a, b) => a.title.localeCompare(b.title, 'zh-Hans-CN'));
    case 'progress':
      return list.sort((a, b) => (b.progress || 0) - (a.progress || 0));
  }
}

const EMPTY_PLAYBACK: Playback = {
  tts: {active: false, playing: false, title: '', chapter: '', sentence: '', sleep: '', sleepOn: false, speedIndex: 1},
  audio: {resumable: false, title: '', positionMs: 0},
};

type PlaybackState = {playback: Playback; refresh: (delayMs?: number) => void};
const PlaybackContext = createContext<PlaybackState>({playback: EMPTY_PLAYBACK, refresh: () => {}});

/**
 * 全应用唯一的播放状态轮询（迷你条与媒体页共享）：前台每 1.5s 读一次原生快照
 * （同步、内存读取，无 IO），后台暂停；延迟刷新的定时器在卸载时统一清理。
 */
export function PlaybackProvider({children}: {children: React.ReactNode}) {
  const [playback, setPlayback] = useState<Playback>(EMPTY_PLAYBACK);
  const pending = useRef<ReturnType<typeof setTimeout> | null>(null);
  const read = useCallback(() => {
    setPlayback(safeNativeCall<Playback>(() => OpenLeafNativeModule.getPlayback(), EMPTY_PLAYBACK) ?? EMPTY_PLAYBACK);
  }, []);
  const refresh = useCallback((delayMs?: number) => {
    if (pending.current) clearTimeout(pending.current);
    pending.current = null;
    if (!delayMs) { read(); return; }
    pending.current = setTimeout(() => { pending.current = null; read(); }, delayMs);
  }, [read]);
  useEffect(() => {
    read();
    let timer: ReturnType<typeof setInterval> | null = setInterval(read, 1500);
    const sub = AppState.addEventListener('change', s => {
      if (s === 'active') {
        read();
        if (!timer) timer = setInterval(read, 1500);
      } else if (timer) {
        clearInterval(timer);
        timer = null;
      }
    });
    return () => {
      if (timer) clearInterval(timer);
      if (pending.current) clearTimeout(pending.current);
      sub.remove();
    };
  }, [read]);
  return React.createElement(PlaybackContext.Provider, {value: {playback, refresh}}, children);
}

export function usePlayback(): PlaybackState {
  return useContext(PlaybackContext);
}

export function relativeTime(ms: number): string {
  if (!ms) return '未读';
  const diff = Date.now() - ms;
  const m = Math.floor(diff / 60000);
  if (m < 1) return '刚刚';
  if (m < 60) return `${m} 分钟前`;
  const h = Math.floor(m / 60);
  if (h < 24) return `${h} 小时前`;
  const d = Math.floor(h / 24);
  if (d < 30) return `${d} 天前`;
  const dt = new Date(ms);
  return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
}

export function formatMs(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000));
  const mm = Math.floor(s / 60);
  const ss = s % 60;
  return `${mm}:${String(ss).padStart(2, '0')}`;
}
