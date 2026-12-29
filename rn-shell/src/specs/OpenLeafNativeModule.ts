import type {TurboModule} from 'react-native';
import {TurboModuleRegistry} from 'react-native';

/** 书架条目：字段严格来自原生 BookStore / BookMetadataStore / 进度真源。 */
export type ShelfBook = {
  id: string;
  title: string;
  author: string;
  format: string;
  progress: number;
  coverPath?: string;
};

/** 书库全量条目：在 ShelfBook 之上补充收藏/标签/文件夹/时间，用于 RN 端排序、筛选与批量操作。 */
export type LibraryBook = ShelfBook & {
  favorite: boolean;
  added: number;
  opened: number;
  tags: string[];
  folderIds: string[];
};

export type LibraryFolder = {
  id: string;
  parentId: string | null;
  name: string;
  bookCount: number;
};

export type Library = {books: LibraryBook[]; folders: LibraryFolder[]};

/** 跨页播放条数据：朗读来自 TtsPlaybackService 实时快照；音频只有持久化续播点。 */
export type Playback = {
  tts: {
    active: boolean;
    playing: boolean;
    title: string;
    chapter: string;
    sentence: string;
    sleep: string;
    /** 定时停止是否开启（sleep 文案在关闭时也非空）。 */
    sleepOn: boolean;
    speedIndex: number;
  };
  audio: {resumable: boolean; title: string; positionMs: number; uri?: string};
};

export type TtsCommand = 'toggle' | 'stop' | 'nextSentence' | 'prevSentence' | 'nextChapter' | 'prevChapter';

export type OpenLeafSettings = {
  theme: 'paper' | 'night' | 'cloth' | 'sepia';
  textScale: number;
  lineHeight: number;
  serifBody: boolean;
  grip: boolean;
  motion: boolean;
};

/**
 * 原生功能页白名单。每个值对应 OpenLeafNativeModule.openNative 的一个显式分支；
 * 不传任意类名，带参入口通过 params JSON 透传（bookId/url/action/kind/query/chapter/text）。
 */
export type NativeScreen =
  | 'shelf' | 'bookDetail' | 'bookSearch' | 'deleteBook' | 'textEditor'
  | 'textCleaner'
  | 'folderImport' | 'organize' | 'localFiles' | 'backup'
  | 'ideas' | 'stats' | 'jobs' | 'settings'
  | 'mediaSources' | 'legado' | 'catalog' | 'web' | 'extensionPack'
  | 'tts' | 'localMusic' | 'audioPlayer' | 'video' | 'downloadedVideos' | 'videoFolders';

export type NativeParams = {
  bookId?: string;
  url?: string;
  action?: string;
  kind?: string;
  sourceId?: string;
  itemId?: string;
  title?: string;
  query?: string;
  chapter?: number;
  text?: string;
  storageAnalysis?: boolean;
  startMode?: 'pickFiles' | 'pickFolder' | 'config';
  bookIds?: string[];
};

export type MusicTrack = {uri: string; title: string; artist: string; album: string; durationMs: number; sizeBytes: number; coverPath?: string};
export type CacheCleanupResult = {
  evictableBytes: number;
  protectedBytes: number;
  freedBytes: number;
  deletedFiles: number;
  skippedEntries: number;
  failedDeletes: number;
};
export type Overview = {
  readSeconds: number;
  todaySeconds: number;
  streakDays: number;
  ideas: number;
  libraryBytes: number;
  cacheBytes: number;
  evictableCacheBytes?: number;
  musicBytes: number;
  tracks: MusicTrack[];
  sources: {comics?: number; music?: number; video?: number; books?: number; opds?: number};
  degraded?: boolean;
  degradationMessage?: string;
  degradedFields?: string[];
};

export type ExploreSource = {id: string; name: string; engine: string; url?: string};
export type VeneraIndexEntry = {name: string; key: string; url: string};
/** 可选展示字段只在来源真正返回时才存在，缺省即表示来源没有提供。 */
export type ExploreResult = {
  id: string;
  title: string;
  subtitle?: string;
  cover?: string;
  author?: string;
  description?: string;
  words?: string;
  tags?: string[];
};
export type ExploreComic = {title: string; description?: string; cover?: string; chapters: {id: string; title: string}[]};
/** 来源自带的分区（Venera explore 字段）。 */
export type ExplorePart = {index: number; title: string; type: string};
export type ExplorePage = {items: ExploreResult[]; maxPage: number};
export type ExploreSearchPage = {items: ExploreResult[]; page: number; next: 'yes' | 'no' | 'unknown'};

/**
 * Android interop 按实参数量匹配方法，缺省值须显式传 undefined。
 * 同步控制方法返回桥接层是否受理，实际播放、页面和持久化状态以原生回读为准。
 * 书库与设置事件由 DeviceEventEmitter 分发。
 */
export interface Spec extends TurboModule {
  appVersion(): string;
  setShellBackground(color: string): void;
  listExploreSources(kind: string): Promise<ExploreSource[]>;
  loadVeneraIndex(url: string): Promise<VeneraIndexEntry[]>;
  shelfLayout(): string;
  saveShelfLayout(layout: string): void;
  installVeneraSource(url: string): Promise<{id: string; name: string; engine: string}>;
  searchExploreSource(sourceId: string, query: string, page: number, requestId: string): Promise<ExploreSearchPage>;
  cancelExploreSearch(requestId: string): void;
  listExploreParts(sourceId: string): Promise<ExplorePart[]>;
  loadExplorePart(sourceId: string, index: number, page: number): Promise<ExplorePage>;
  getExploreComic(sourceId: string, id: string): Promise<ExploreComic>;
  previewExploreChapter(sourceId: string, workId: string, chapterId: string): Promise<string>;
  saveExploreChapter(sourceId: string, workId: string, chapterId: string): Promise<string>;
  removeVeneraSource(id: string): Promise<void>;
  getShelf(query: string): Promise<ShelfBook[]>;
  getBookDetail(id: string): Promise<ShelfBook | null>;
  getLibrary(): Promise<Library>;
  setFavorite(id: string, favorite: boolean): Promise<boolean>;
  addTag(id: string, name: string): Promise<string[]>;
  removeTag(id: string, name: string): Promise<string[]>;
  createFolder(name: string): Promise<string>;
  createChildFolder(parentId: string, name: string): Promise<string>;
  renameFolder(folderId: string, name: string): Promise<boolean>;
  deleteFolder(folderId: string): Promise<boolean>;
  /** 三个集合互斥且覆盖去重后的输入；仅失败项可以由用户再次确认。 */
  deleteBooks(ids: string[]): Promise<{removedIds: string[]; missingIds: string[]; failedIds: string[]}>;
  importPastedText(title: string, content: string): Promise<string>;
  organizeBooks(ids: string[], folderId: string, move: boolean): Promise<number>;
  unfileBooks(ids: string[]): Promise<number>;
  unfileFromFolder(ids: string[], folderId: string): Promise<number>;
  getPlayback(): Playback;
  getOverview(): Promise<Overview>;
  clearCache(): Promise<CacheCleanupResult>;
  playLocalMusic(uris: string[], index: number): boolean;
  ttsCommand(command: TtsCommand): boolean;
  setTtsSpeed(index: number): boolean;
  setTtsSleep(minutes: number): boolean;
  playBookTts(id: string): boolean;
  importBook(contentUri: string, title: string | undefined): Promise<string>;
  importSourceComic(params: {
    sourceId: string;
    bookId: string;
    chapterId: string;
  }): Promise<string>;
  openReader(id: string): boolean;
  openNative(screen: NativeScreen, params: string | undefined): boolean;
  getSettings(): OpenLeafSettings;
  setSettings(settings: Partial<OpenLeafSettings>): boolean;
}

export default TurboModuleRegistry.getEnforcing<Spec>('OpenLeafNativeModule');
