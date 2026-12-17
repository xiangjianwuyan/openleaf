import React, {useEffect, useMemo, useRef, useState} from 'react';
import {AppState, Image, Keyboard, Pressable, ScrollView, type ScrollViewInstance, StyleSheet, Text, TextInput, ToastAndroid, View, type ViewInstance} from 'react-native';
import OpenLeafNativeModule, {type LibraryBook, type MusicTrack, type Overview} from '../specs/OpenLeafNativeModule';
import {FONTS, safeNativeCall, useSettings} from '../theme';
import {openNativeScreen} from '../native';
import {formatMs, sortBooks, useLibrary, usePlayback} from '../library';
import BookCover from '../components/BookCover';
import Icon, {type IconName} from '../components/Icon';
import {ActionRow, Chip, Group, PageHeader, Sheet} from '../components/Chrome';
import {musicLibraryView, resolveMusicLocatorState, type MusicGroup} from '../musicLocator';

/** 与 TtsPlaybackService.RATES 一一对应。 */
const SPEEDS = ['0.75x', '1.0x', '1.25x', '1.5x', '2.0x'];
const SLEEPS: {label: string; minutes: number}[] = [
  {label: '关闭', minutes: 0},
  {label: '15 分', minutes: 15},
  {label: '30 分', minutes: 30},
  {label: '60 分', minutes: 60},
  {label: '本章结束', minutes: -1},
];

const MEDIA_TABS = [
  {id: 'audio', label: '音频', icon: 'Headphones'},
  {id: 'video', label: '视频', icon: 'Film'},
  {id: 'tts', label: '听书', icon: 'BookOpen'},
] as const satisfies readonly {id: string; label: string; icon: IconName}[];
type MediaTab = (typeof MEDIA_TABS)[number]['id'];

/** 音乐库分组与排序，对齐图2「歌曲 / 歌手 / 专辑 / 文件夹」结构。 */
const MUSIC_GROUPS = [
  {id: 'track', label: '歌曲'},
  {id: 'artist', label: '歌手'},
  {id: 'album', label: '专辑'},
  {id: 'folder', label: '文件夹'},
] as const;
const MUSIC_SORTS = ['title', 'artist', 'album', 'duration'] as const;
type MusicSort = (typeof MUSIC_SORTS)[number];

function sortTracks(tracks: MusicTrack[], sort: MusicSort): MusicTrack[] {
  const copy = [...tracks];
  const text = (a: string, b: string) => (a || '').localeCompare(b || '', 'zh-Hans-CN');
  if (sort === 'artist') return copy.sort((a, b) => text(a.artist, b.artist) || text(a.title, b.title));
  if (sort === 'album') return copy.sort((a, b) => text(a.album, b.album) || text(a.title, b.title));
  if (sort === 'duration') return copy.sort((a, b) => a.durationMs - b.durationMs);
  return copy.sort((a, b) => text(a.title, b.title));
}

function formatBytes(n: number): string {
  if (!n || n < 0) return '0 MB';
  const mb = n / (1024 * 1024);
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
  return `${mb.toFixed(1)} MB`;
}

export default function MediaScreen(): React.JSX.Element {
  const {palette: p} = useSettings();
  const {library} = useLibrary();
  const {playback, refresh} = usePlayback();
  const [sleepPick, setSleepPick] = useState<number | null>(null);
  const [speedOpen, setSpeedOpen] = useState(false);
  const [overview, setOverview] = useState<Overview | null>(null);
  const [overviewFailed, setOverviewFailed] = useState(false);
  const [tab, setTab] = useState<MediaTab>('audio');
  const [queueUris, setQueueUris] = useState<string[]>([]);
  const [musicGroup, setMusicGroup] = useState<MusicGroup>('track');
  const [groupKey, setGroupKey] = useState<string | null>(null);
  const [musicSort, setMusicSort] = useState<MusicSort>('title');
  const [musicQuery, setMusicQuery] = useState('');
  const [focus, setFocus] = useState<{uri: string} | null>(null);
  const scrollRef = useRef<ScrollViewInstance>(null);
  const libraryRows = useRef(new Map<string, ViewInstance>());
  const contentRef = useRef<ViewInstance>(null);
  const {tts, audio} = playback;
  const activeSleep = tts.sleepOn ? sleepPick : 0;

  useEffect(() => {
    let request = 0;
    const loadOverview = async () => {
      const id = ++request;
      try {
        const data = await OpenLeafNativeModule.getOverview();
        if (id !== request) return;
        setOverview(data);
        setOverviewFailed(false);
      } catch {
        if (id === request) setOverviewFailed(true);
      }
    };
    void loadOverview();
    const sub = AppState.addEventListener('change', state => {
      if (state === 'active') void loadOverview();
    });
    return () => { ++request; sub.remove(); };
  }, []);

  const tracks = overview?.tracks ?? [];
  const tracksBytes = overview?.musicBytes || tracks.reduce((s, t) => s + (t.sizeBytes || 0), 0);

  const {matches, rows, groupOptions} = useMemo(
    () => musicLibraryView(tracks, {group: musicGroup, groupKey, query: musicQuery}),
    [tracks, musicGroup, groupKey, musicQuery],
  );
  const groupedTracks = useMemo(() => sortTracks(rows, musicSort), [rows, musicSort]);

  useEffect(() => {
    if (!focus || tab !== 'audio') return;
    let active = true;
    let frame = 0;
    let attempts = 0;
    const retry = () => {
      if (active && ++attempts < 5) frame = requestAnimationFrame(measure);
    };
    const measure = () => {
      const target = libraryRows.current.get(focus.uri);
      const content = contentRef.current;
      if (!target || !content) return retry();
      target.measureLayout(content, (_x, y, _width, height) => {
        if (!height) return retry();
        if (active) scrollRef.current?.scrollTo({y: Math.max(0, y - 96), animated: true});
      }, retry);
    };
    frame = requestAnimationFrame(measure);
    const timer = setTimeout(() => setFocus(null), 2500);
    return () => { active = false; cancelAnimationFrame(frame); clearTimeout(timer); };
  }, [focus, tab]);

  const locateInLibrary = () => {
    const uri = safeNativeCall(() => OpenLeafNativeModule.getPlayback(), playback)?.audio?.uri;
    if (!uri || !tracksByUri.has(uri)) {
      ToastAndroid.show(overview ? '当前曲目不在本地资料库中' : '曲库尚未加载，请稍后重试', ToastAndroid.SHORT);
      return;
    }
    Keyboard.dismiss();
    const next = resolveMusicLocatorState(
      {group: musicGroup, groupKey, query: musicQuery},
      matches,
      uri,
    );
    if (next.group !== musicGroup) setMusicGroup(next.group);
    if (next.groupKey !== groupKey) setGroupKey(next.groupKey);
    if (next.query !== musicQuery) setMusicQuery(next.query);
    setFocus({uri});
  };

  const readable = useMemo(
    () => sortBooks(library.books.filter(b => ['txt', 'md', 'markdown', 'epub'].includes((b.format || '').toLowerCase())), 'lastRead').slice(0, 6),
    [library.books],
  );
  const tcmd = (c: Parameters<typeof OpenLeafNativeModule.ttsCommand>[0]) => {
    safeNativeCall<void>(() => OpenLeafNativeModule.ttsCommand(c), undefined);
    refresh(250);
  };
  const setSpeed = (i: number) => { safeNativeCall<void>(() => OpenLeafNativeModule.setTtsSpeed(i), undefined); refresh(250); };
  const setSleep = (m: number) => { setSleepPick(m); safeNativeCall<void>(() => OpenLeafNativeModule.setTtsSleep(m), undefined); refresh(250); };
  const speak = (b: LibraryBook) => { safeNativeCall<void>(() => OpenLeafNativeModule.playBookTts(b.id), undefined); refresh(600); };
  const tracksByUri = new Map(tracks.map(track => [track.uri, track]));
  const queue = queueUris.flatMap(uri => {
    const track = tracksByUri.get(uri);
    return track ? [track] : [];
  });
  const playTrack = React.useCallback((uris: string[], i: number) => {
    safeNativeCall<void>(() => OpenLeafNativeModule.playLocalMusic(uris, i), undefined);
    refresh(800);
  }, [refresh]);
  const playLibraryTrack = React.useCallback((index: number) => {
    playTrack(groupedTracks.map(track => track.uri), index);
  }, [groupedTracks, playTrack]);
  const isTts = tab === 'tts';

  const speedLabel = SPEEDS[tts.speedIndex] ?? SPEEDS[1];

  const renderPlayer = () => {
    if (!(isTts ? tts.active : audio.resumable)) {
      return (
        <View style={[styles.card, styles.emptyCard, {backgroundColor: p.card, borderColor: p.line}]}>
          <Icon name={isTts ? 'Headphones' : 'Music'} size={26} color={p.muted} />
          <Text style={[styles.emptyText, {color: p.ink2}]}>
            {isTts ? '还没有朗读会话。选择下方的书开始朗读。' : '暂无续播记录。添加音频，或从本地资料库开始播放。'}
          </Text>
          <MiniBtn icon={isTts ? 'Headphones' : 'ListMusic'} label={isTts ? '打开朗读页' : '打开播放器'}
            onPress={() => openNativeScreen(isTts ? 'tts' : 'audioPlayer')} />
        </View>
      );
    }
    const title = isTts ? tts.title || '朗读' : tracksByUri.get(audio.uri || '')?.title || audio.title || '上次播放的音频';
    const eyebrow = isTts
      ? `${tts.playing ? '正在朗读' : '朗读已暂停'} · ${tts.chapter || '当前章节'}`
      : `可从上次位置续播 · ${formatMs(audio.positionMs)}`;
    const sub = isTts ? tts.sentence || '…' : '本机音频 · 打开播放器继续';
    const playing = isTts && tts.playing;
    return (
      <View style={[styles.card, styles.player, {backgroundColor: p.card, borderColor: p.line}]}>
        <View style={styles.playerHead}>
          <View style={[styles.cover, {backgroundColor: p.cloth}]}>
            <Text style={[styles.coverText, {color: p.onAccent, fontFamily: FONTS.serif}]} numberOfLines={2}>
              {title.slice(0, 4)}
            </Text>
          </View>
          <View style={styles.flex}>
            <Text style={[styles.eyebrow, {color: p.seal}]} numberOfLines={1}>{eyebrow}</Text>
            <Text style={[styles.playerTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={1}>{title}</Text>
            <Text style={[styles.playerSub, {color: p.ink2}]} numberOfLines={2}>{sub}</Text>
          </View>
        </View>

        {!isTts && audio.positionMs > 0 ? (
          <View style={styles.progressRow}>
            <Icon name="Clock" size={13} color={p.muted} />
            <Text style={[styles.time, {color: p.ink2}]}>上次停在 {formatMs(audio.positionMs)}（总时长由播放器提供）</Text>
          </View>
        ) : null}

        <View style={[styles.controls, {borderTopColor: p.line}]}>
          {isTts ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="语速"
              onPress={() => setSpeedOpen(true)}
              style={[styles.speedBtn, {borderColor: p.line2, backgroundColor: p.card}]}>
              <Text style={[styles.speedText, {color: p.ink}]}>{speedLabel}</Text>
            </Pressable>
          ) : (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="定位当前播放的歌曲"
              onPress={locateInLibrary}
              style={[styles.speedBtn, {borderColor: p.line2, backgroundColor: p.card}]}>
              <Text style={[styles.speedText, {color: p.cloth}]}>定位在播</Text>
            </Pressable>
          )}
          <View style={styles.ctlGroup}>
            {isTts ? (
              <CtlIcon name="SkipBack" a11y="上一句" onPress={() => tcmd('prevSentence')} onLong={() => tcmd('prevChapter')} />
            ) : null}
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={isTts ? (playing ? '暂停' : '播放') : '续播'}
              onPress={() => (isTts ? tcmd('toggle') : openNativeScreen('audioPlayer'))}
              style={({pressed}) => [styles.mainBtn, {backgroundColor: pressed ? p.cloth2 : p.cloth}]}>
              <Icon name={playing ? 'Pause' : 'Play'} size={16} color={p.onAccent} />
              <Text style={[styles.mainBtnText, {color: p.onAccent}]}>{playing ? '暂停' : isTts ? '播放' : '续播'}</Text>
            </Pressable>
            {isTts ? (
              <CtlIcon name="SkipForward" a11y="下一句" onPress={() => tcmd('nextSentence')} onLong={() => tcmd('nextChapter')} />
            ) : null}
          </View>
        </View>

        {isTts ? (
          <>
            <View style={styles.chapterRow}>
              <MiniBtn icon="ArrowUp" label="上一章" onPress={() => tcmd('prevChapter')} />
              <MiniBtn icon="ArrowDown" label="下一章" onPress={() => tcmd('nextChapter')} />
              <MiniBtn icon="Headphones" label="朗读页" onPress={() => openNativeScreen('tts')} />
              <MiniBtn icon="Square" label="停止" danger onPress={() => tcmd('stop')} />
            </View>
            <View style={styles.sleepHead}>
              <Icon name="Timer" size={14} color={p.ink2} />
              <Text style={[styles.sleepLabel, {color: p.ink2}]}>定时停止{tts.sleepOn ? ` · ${tts.sleep}` : ''}</Text>
            </View>
            <View style={styles.chipRow}>
              {SLEEPS.map(s => <Chip key={s.label} label={s.label} active={activeSleep === s.minutes} onPress={() => setSleep(s.minutes)} />)}
            </View>
          </>
        ) : null}

        {isTts && audio.resumable ? (
          <View style={[styles.recent, {borderTopColor: p.line}]}>
            <Text style={[styles.recentLabel, {color: p.muted}]}>近期记录：</Text>
            <Pressable
              accessibilityRole="button"
              onPress={() => openNativeScreen('audioPlayer')}
              style={[styles.recentPill, {borderColor: p.line, backgroundColor: p.paper}]}>
              <Icon name="Play" size={12} color={p.cloth} />
              <Text style={[styles.recentTitle, {color: p.ink}]} numberOfLines={1}>{audio.title || '上次播放的音频'}</Text>
              <Text style={[styles.recentTime, {color: p.muted}]}>{formatMs(audio.positionMs)}</Text>
            </Pressable>
          </View>
        ) : null}
      </View>
    );
  };

  return (
    <View style={styles.root}>
      <ScrollView ref={scrollRef} style={styles.root} contentContainerStyle={styles.scroll} keyboardShouldPersistTaps="handled">
        <View ref={contentRef} collapsable={false} style={styles.pageContent}>
        <PageHeader
          title="媒体"
          subtitle={tab === 'video' ? '本机视频与离线下载' : isTts ? '系统朗读' :
            audio.resumable ? `上次播放 · ${formatMs(audio.positionMs)}` : '本机音乐与有声书'}
          action={tab === 'audio' ? {label: '添加音频', icon: 'Plus', onPress: () => openNativeScreen('audioPlayer')} : undefined}
        />
        <View style={[styles.tabRail, {backgroundColor: p.paper2, borderColor: p.line}]}>
          {MEDIA_TABS.map(item => {
            const selected = item.id === tab;
            return (
              <Pressable accessibilityRole="tab" accessibilityState={{selected}} key={item.id}
                onPress={() => setTab(item.id)} style={[styles.tab, selected && {backgroundColor: p.card}]}>
                <Icon name={item.icon} size={16} color={selected ? p.cloth : p.ink2} />
                <Text style={[styles.tabLabel, {color: selected ? p.ink : p.ink2}]}>{item.label}</Text>
                {item.id === 'tts' && tts.playing ? <View style={[styles.dot, {backgroundColor: p.cloth}]} /> : null}
              </Pressable>
            );
          })}
        </View>

        {tab === 'audio' ? <>
        {audio.resumable ? <>
        <View style={[styles.sectionHead, styles.firstSection]}>
          <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>最近播放</Text>
        </View>
        {renderPlayer()}
        </> : null}
        {!tracks.length && !audio.resumable ? (
          <View style={styles.audioEmpty}>
            <View style={[styles.card, styles.audioWelcome, {backgroundColor: p.card, borderColor: p.line}]}>
              <View style={styles.audioWelcomeHead}>
                <View style={[styles.audioIconTile, {backgroundColor: p.accentSoft}]}>
                  <Icon name="Music" size={22} color={p.cloth} />
                </View>
                <View style={styles.flex}>
                  <Text style={[styles.audioWelcomeTitle, {color: p.ink, fontFamily: FONTS.serif}]}>从本地曲库开始</Text>
                  <Text style={[styles.audioWelcomeDetail, {color: p.ink2}]}>
                    {overviewFailed ? '暂时无法读取曲库，请打开本地音乐库重试。' :
                      overview ? '导入音乐与有声书，播放后会显示在这里。' : '正在读取曲库…'}
                  </Text>
                </View>
              </View>
              <Pressable accessibilityRole="button" accessibilityLabel="打开本地音乐库"
                onPress={() => openNativeScreen('localMusic')}
                style={({pressed}) => [styles.audioWelcomeAction, {backgroundColor: pressed ? p.cloth2 : p.cloth}]}>
                <Icon name="Plus" size={16} color={p.onAccent} />
                <Text style={[styles.audioWelcomeActionText, {color: p.onAccent}]}>打开本地音乐库</Text>
              </Pressable>
            </View>
            <Group>
              <ActionRow icon="Headphones" title={tts.active ? tts.title || '当前朗读' : '从书库开始朗读'}
                detail={tts.active ? tts.chapter || '正在朗读' : '选择一本书开始听书'}
                onPress={() => setTab('tts')} />
            </Group>
          </View>
        ) : <>
        <View style={styles.sectionHead}>
          <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>
            本地音频资料库 <Text style={[styles.sectionCount, {color: p.muted}]}>({tracks.length})</Text>
          </Text>
          <MiniBtn icon="Music" label="管理曲库" onPress={() => openNativeScreen('localMusic')} />
        </View>

        {tracks.length ? (
          <>
            {/* 分组胶囊：歌曲 / 歌手 / 专辑 / 文件夹，对齐图2 */}
            <View style={[styles.groupRail, {backgroundColor: p.paper2, borderColor: p.line}]}>
              {MUSIC_GROUPS.map(g => {
                const selected = g.id === musicGroup;
                return (
                  <Pressable accessibilityRole="tab" accessibilityState={{selected}} key={g.id}
                    onPress={() => { setMusicGroup(g.id); setGroupKey(null); }}
                    style={[styles.groupTab, selected && {backgroundColor: p.card}]}>
                    <Text style={[styles.groupTabLabel, {color: selected ? p.cloth : p.ink2}]}>{g.label}</Text>
                  </Pressable>
                );
              })}
            </View>

            {/* 搜索 + 排序 + 分组下钻返回 */}
            <View style={styles.musicTools}>
              <View style={[styles.searchBox, {backgroundColor: p.paper2, borderColor: p.line}]}>
                <Icon name="Search" size={14} color={p.muted} />
                <TextInput accessibilityLabel="搜索歌曲、歌手或专辑" value={musicQuery} onChangeText={setMusicQuery}
                  placeholder={`搜索 ${tracks.length} 首...`} placeholderTextColor={p.muted}
                  returnKeyType="search" style={[styles.searchInput, {color: p.ink}]} />
                {musicQuery ? (
                  <Pressable accessibilityRole="button" accessibilityLabel="清除搜索" onPress={() => setMusicQuery('')}>
                    <Icon name="X" size={13} color={p.muted} />
                  </Pressable>
                ) : null}
              </View>
              <Pressable accessibilityRole="button" accessibilityLabel="切换排序"
                onPress={() => setMusicSort(s => MUSIC_SORTS[(MUSIC_SORTS.indexOf(s) + 1) % MUSIC_SORTS.length])}
                style={[styles.sortBtn, {backgroundColor: p.card, borderColor: p.line2}]}>
                <Icon name="ArrowUpDown" size={14} color={p.cloth} />
              </Pressable>
            </View>
            <Text style={[styles.sortHint, {color: p.muted}]}>
              {groupKey !== null ? `${groupKey} · ` : ''}{groupedTracks.length} 首 · 排序：{MUSIC_SORTS.indexOf(musicSort) === 0 ? '曲名' : musicSort === 'artist' ? '歌手' : musicSort === 'album' ? '专辑' : '时长'}
            </Text>

            {groupOptions.length ? (
              <View style={[styles.card, styles.list, {backgroundColor: p.card, borderColor: p.line}]}>
                {groupOptions.map(([name, count], i) => (
                  <Pressable accessibilityRole="button" accessibilityLabel={`打开分组 ${name}`} key={name}
                    onPress={() => setGroupKey(name)}
                    style={[styles.trackRow, styles.groupRow, {borderTopColor: p.line, borderTopWidth: i ? StyleSheet.hairlineWidth : 0}]}>
                    <View style={[styles.trackBtn, {backgroundColor: p.accentSoft}]}><Icon name="Folder" size={16} color={p.cloth} /></View>
                    <View style={styles.flex}>
                      <Text style={[styles.trackTitle, {color: p.ink}]} numberOfLines={1}>{name}</Text>
                      <Text style={[styles.trackSub, {color: p.muted}]}>{count} 首</Text>
                    </View>
                    <Icon name="ChevronRight" size={16} color={p.muted} />
                  </Pressable>
                ))}
              </View>
            ) : groupedTracks.length ? (
              <View style={[styles.card, styles.list, {backgroundColor: p.card, borderColor: p.line}]}>
                {groupedTracks.map((track, index) => (
                  <LibraryTrackRow key={track.uri} track={track} index={index}
                    focused={focus?.uri === track.uri} queued={queueUris.includes(track.uri)}
                    libraryRows={libraryRows} onPlay={playLibraryTrack} setQueueUris={setQueueUris} />
                ))}
              </View>
            ) : (
              <View style={[styles.card, styles.emptyCard, {backgroundColor: p.card, borderColor: p.line}]}>
                <Icon name="Search" size={22} color={p.muted} />
                <Text style={[styles.emptyText, {color: p.ink2}]}>没有匹配的歌曲</Text>
              </View>
            )}
          </>
        ) : (
          <Pressable
            accessibilityRole="button"
            onPress={() => openNativeScreen('localMusic')}
            style={[styles.card, styles.emptyCard, {backgroundColor: p.card, borderColor: p.line}]}>
            <Icon name="Music" size={22} color={p.muted} />
            <Text style={[styles.emptyText, {color: p.ink2}]}>{overviewFailed ? '暂时无法读取本地音乐库' : overview ? '本地音乐库为空，去导入' : '正在读取本地音乐库…'}</Text>
            <Text style={[styles.link, {color: p.cloth}]}>打开本地音乐库</Text>
          </Pressable>
        )}

        {tracks.length || queue.length ? <>
        <View style={styles.sectionHead}>
          <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>播放队列 <Text style={[styles.sectionCount, {color: p.muted}]}>({queue.length})</Text></Text>
          {queue.length ? <MiniBtn icon="Square" label="清空待播" onPress={() => setQueueUris([])} /> : null}
        </View>
        {queue.length ? (
          <View style={[styles.card, styles.list, {backgroundColor: p.card, borderColor: p.line}]}>
            {queue.map((track, index) => {
              return (
                <View key={track.uri}
                  style={[styles.trackRow, {borderTopColor: p.line, borderTopWidth: index ? StyleSheet.hairlineWidth : 0}]}>
                  <Pressable accessibilityRole="button" accessibilityLabel={`从 ${track.title || '未命名'} 开始播放队列`}
                    style={[styles.flex, styles.trackMain]} onPress={() => playTrack(queue.map(item => item.uri), index)}>
                    {track.coverPath ? (
                      <Image source={{uri: `file://${track.coverPath}`}} style={styles.trackCover} resizeMode="cover" />
                    ) : (
                      <View style={[styles.trackCover, styles.trackCoverFallback, {backgroundColor: p.accentSoft}]}>
                        <Icon name="Music" size={16} color={p.cloth} />
                      </View>
                    )}
                    <View style={styles.flex}>
                      <Text style={[styles.trackTitle, {color: p.ink}]} numberOfLines={1}>{track.title || '未命名'}</Text>
                      <Text style={[styles.trackSub, {color: p.muted}]} numberOfLines={1}>{track.artist || '未知艺术家'}</Text>
                    </View>
                  </Pressable>
                  <MiniBtn icon="X" label="移出" onPress={() => setQueueUris(list => list.filter(uri => uri !== track.uri))} />
                </View>
              );
            })}
          </View>
        ) : (
          <View style={[styles.card, styles.emptyCard, {backgroundColor: p.card, borderColor: p.line}]}>
            <Icon name="ListMusic" size={22} color={p.muted} />
            <Text style={[styles.emptyText, {color: p.ink2}]}>队列为空。在资料库点「＋ 队列」，再从这里开始播放。</Text>
          </View>
        )}
        </> : null}
        </>}
        </> : null}

        {tab === 'video' ? (
          <View style={styles.videoEmpty}>
            <View style={[styles.videoSourcePanel, {backgroundColor: p.card, borderColor: p.line}]}>
              <View style={styles.videoSourceHeading}>
                <Text style={[styles.videoSourceTitle, {color: p.ink, fontFamily: FONTS.serif}]}>视频来源</Text>
                <Text style={[styles.videoSourceSubtitle, {color: p.ink2}]}>按视频所在位置打开</Text>
              </View>
              <View style={styles.videoSourceGrid}>
                <Pressable accessibilityRole="button" accessibilityLabel="浏览设备文件夹中的视频"
                  accessibilityHint="打开你已授权访问的目录"
                  onPress={() => openNativeScreen('videoFolders')}
                  style={({pressed}) => [styles.videoSourceCard,
                    {backgroundColor: pressed ? p.rail : p.paper2, borderColor: p.line}]}>
                  <Icon name="Folder" size={20} color={p.cloth} />
                  <Text style={[styles.videoSourceLabel, {color: p.ink}]}>设备文件夹</Text>
                  <Text style={[styles.videoSourceDetail, {color: p.ink2}]}>浏览已授权目录</Text>
                </Pressable>
                <Pressable accessibilityRole="button" accessibilityLabel="打开离线下载视频"
                  accessibilityHint="浏览应用保存的视频和续播记录"
                  onPress={() => openNativeScreen('downloadedVideos')}
                  style={({pressed}) => [styles.videoSourceCard,
                    {backgroundColor: pressed ? p.rail : p.paper2, borderColor: p.line}]}>
                  <Icon name="Download" size={20} color={p.cloth} />
                  <Text style={[styles.videoSourceLabel, {color: p.ink}]}>离线下载</Text>
                  <Text style={[styles.videoSourceDetail, {color: p.ink2}]}>已保存的视频与续播</Text>
                </Pressable>
              </View>
              <Pressable accessibilityRole="button" accessibilityLabel="选择单个视频"
                accessibilityHint="从设备选择一个视频文件播放"
                onPress={() => openNativeScreen('video')}
                style={({pressed}) => [styles.videoPickAction, {backgroundColor: pressed ? p.cloth2 : p.cloth}]}>
                <Icon name="Film" size={17} color={p.onAccent} />
                <Text style={[styles.videoPickActionText, {color: p.onAccent}]}>选择单个视频</Text>
              </Pressable>
            </View>
          </View>
        ) : null}

        {isTts ? <>
        {renderPlayer()}
        {readable.length ? (
          <>
            <View style={styles.sectionHead}>
              <Text style={[styles.sectionTitle, {color: p.ink, fontFamily: FONTS.serif}]}>朗读一本书</Text>
              <Text style={[styles.sectionNote, {color: p.muted}]}>从上次章节开始</Text>
            </View>
            <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.hscroll}>
              {readable.map(b => (
                <Pressable key={b.id} accessibilityRole="button" accessibilityLabel={`朗读 ${b.title}`} onPress={() => speak(b)} style={styles.hItem}>
                  <BookCover id={b.id} title={b.title} author={b.author} format={b.format} coverPath={b.coverPath} size="md" />
                  <Text style={[styles.hTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={1}>{b.title}</Text>
                  <View style={styles.hSubRow}>
                    <Icon name="Headphones" size={11} color={p.cloth} />
                    <Text style={[styles.hSub, {color: p.cloth}]}>朗读</Text>
                  </View>
                </Pressable>
              ))}
            </ScrollView>
          </>
        ) : (
          <View style={[styles.card, styles.noBooks, {backgroundColor: p.paper2, borderColor: p.line}]}>
            <Text style={[styles.emptyText, {color: p.ink2}]}>书库暂无可朗读的 TXT、Markdown 或 EPUB。</Text>
            <MiniBtn icon="BookOpen" label="打开书库" onPress={() => openNativeScreen('shelf')} />
          </View>
        )}
        </> : null}

        </View>
      </ScrollView>

      <Sheet visible={speedOpen} onClose={() => setSpeedOpen(false)} title="朗读语速">
        <View style={styles.speedList}>
          {SPEEDS.map((s, i) => (
            <Chip key={s} label={s} active={tts.speedIndex === i} onPress={() => { setSpeed(i); setSpeedOpen(false); }} />
          ))}
        </View>
      </Sheet>
    </View>
  );
}

// 播放进度定时刷新，定位时仅更新高亮有变化的曲目行。
const LibraryTrackRow = React.memo(function LibraryTrackRow({
  track: t, index: i, focused, queued, libraryRows, onPlay, setQueueUris,
}: {
  track: MusicTrack;
  index: number;
  focused: boolean;
  queued: boolean;
  libraryRows: React.RefObject<Map<string, ViewInstance>>;
  onPlay: (index: number) => void;
  setQueueUris: React.Dispatch<React.SetStateAction<string[]>>;
}) {
  const {palette: p} = useSettings();
  const registerRow = React.useCallback((node: ViewInstance | null) => {
    if (node) libraryRows.current.set(t.uri, node);
    else libraryRows.current.delete(t.uri);
  }, [libraryRows, t.uri]);
  return (
    <View
      collapsable={false}
      ref={registerRow}
      style={[styles.trackRow, focused && styles.focusedRow,
        {borderTopColor: p.line, borderTopWidth: i ? StyleSheet.hairlineWidth : 0,
          backgroundColor: focused ? p.accentSoft : p.card, borderLeftColor: focused ? p.cloth : 'transparent'}]}>
      <Pressable accessibilityRole="button" accessibilityLabel={`播放 ${t.title || '未命名'}`}
        onPress={() => onPlay(i)} style={[styles.flex, styles.trackMain]}>
        {t.coverPath ? (
          <Image source={{uri: `file://${t.coverPath}`}} style={styles.trackCover} resizeMode="cover" />
        ) : (
          <View style={[styles.trackCover, styles.trackCoverFallback, {backgroundColor: p.cloth}]}>
            <Icon name="Music" size={16} color={p.onAccent} />
          </View>
        )}
        <View style={styles.flex}>
          <Text style={[styles.trackTitle, {color: focused ? p.cloth : p.ink}]} numberOfLines={1}>{t.title || '未命名'}</Text>
          <Text style={[styles.trackSub, {color: p.ink2}]} numberOfLines={1}>
            {[t.artist || '未知艺术家', t.album && t.album !== '未知专辑' ? t.album : null,
              t.durationMs > 0 ? formatMs(t.durationMs) : '—'].filter(Boolean).join(' · ')}
          </Text>
        </View>
      </Pressable>
      <Pressable accessibilityRole="button" accessibilityLabel={`${queued ? '移出队列' : '加入队列'}：${t.title || '未命名'}`}
        accessibilityState={{selected: queued}}
        onPress={() => setQueueUris(list => list.includes(t.uri) ? list.filter(uri => uri !== t.uri) : [...list, t.uri])}
        style={[styles.queueButton, {backgroundColor: queued ? p.accentSoft : p.paper2}]}>
        <Text style={[styles.miniText, {color: p.cloth}]}>{queued ? '已排队' : '＋队列'}</Text>
      </Pressable>
    </View>
  );
});

function CtlIcon({name, a11y, onPress, onLong}: {name: IconName; a11y: string; onPress: () => void; onLong?: () => void}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={a11y}
      onPress={onPress}
      onLongPress={onLong}
      hitSlop={6}
      style={({pressed}) => [styles.ctl, {backgroundColor: pressed ? p.paper2 : 'transparent'}]}>
      <Icon name={name} size={18} color={p.ink} />
    </Pressable>
  );
}

function MiniBtn({icon, label, onPress, danger}: {icon: IconName; label: string; onPress: () => void; danger?: boolean}): React.JSX.Element {
  const {palette: p} = useSettings();
  const fg = danger ? p.danger : p.ink2;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({pressed}) => [styles.mini, {borderColor: p.line, backgroundColor: pressed ? p.rail : p.card}]}>
      <Icon name={icon} size={13} color={fg} />
      <Text style={[styles.miniText, {color: fg}]}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  root: {flex: 1},
  flex: {flex: 1, minWidth: 0},
  scroll: {flexGrow: 1, paddingBottom: 24},
  pageContent: {flexGrow: 1},
  card: {marginHorizontal: 16, borderWidth: 1, borderRadius: 16},
  audioEmpty: {flex: 1, justifyContent: 'center', gap: 12},
  audioWelcome: {padding: 16, gap: 14},
  audioWelcomeHead: {flexDirection: 'row', alignItems: 'flex-start', gap: 12},
  audioIconTile: {width: 44, height: 44, borderRadius: 14, alignItems: 'center', justifyContent: 'center'},
  audioWelcomeTitle: {fontSize: 16, fontWeight: '700'},
  audioWelcomeDetail: {fontSize: 12, lineHeight: 18, marginTop: 4},
  audioWelcomeAction: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 7, minHeight: 42, borderRadius: 11},
  audioWelcomeActionText: {fontSize: 13, fontWeight: '600'},
  videoEmpty: {flex: 1, justifyContent: 'center'},
  videoSourcePanel: {marginHorizontal: 16, padding: 14, gap: 12, borderWidth: 1, borderRadius: 16},
  videoSourceHeading: {gap: 3},
  videoSourceTitle: {fontSize: 17, fontWeight: '700'},
  videoSourceSubtitle: {fontSize: 12, lineHeight: 18},
  videoSourceGrid: {flexDirection: 'row', gap: 10},
  videoSourceCard: {flex: 1, minHeight: 104, padding: 12, gap: 6, borderWidth: 1, borderRadius: 12},
  videoSourceLabel: {fontSize: 13, fontWeight: '600'},
  videoSourceDetail: {fontSize: 11, lineHeight: 16},
  videoPickAction: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 7, minHeight: 44, borderRadius: 11},
  videoPickActionText: {fontSize: 13, fontWeight: '600'},
  player: {padding: 16},
  emptyCard: {padding: 22, alignItems: 'center', gap: 10},
  emptyText: {fontSize: 13, lineHeight: 20, textAlign: 'center'},
  tabRail: {flexDirection: 'row', alignSelf: 'flex-start', marginHorizontal: 16, marginBottom: 18, padding: 4, gap: 2, borderWidth: 1, borderRadius: 16},
  tab: {flexDirection: 'row', alignItems: 'center', justifyContent: 'center', minHeight: 38, paddingHorizontal: 12, gap: 6, borderRadius: 12},
  tabLabel: {fontSize: 14, fontWeight: '600'},
  dot: {width: 6, height: 6, borderRadius: 3},
  firstSection: {marginTop: 0},
  trackMain: {flexDirection: 'row', alignItems: 'center', gap: 10, minHeight: 44},
  queueButton: {paddingHorizontal: 9, minHeight: 38, justifyContent: 'center', borderRadius: 10},
  noBooks: {alignItems: 'center', gap: 10, padding: 16, marginTop: 12},
  playerHead: {flexDirection: 'row', alignItems: 'center', gap: 14},
  cover: {width: 68, height: 68, borderRadius: 12, alignItems: 'center', justifyContent: 'center', padding: 6},
  coverText: {fontSize: 15, fontWeight: '700', textAlign: 'center', lineHeight: 19},
  eyebrow: {fontSize: 11, fontWeight: '600'},
  playerTitle: {fontSize: 17, fontWeight: '700', marginTop: 3},
  playerSub: {fontSize: 12, lineHeight: 18, marginTop: 3},
  progressRow: {flexDirection: 'row', alignItems: 'center', gap: 10, marginTop: 14},
  time: {fontSize: 11, fontVariant: ['tabular-nums']},
  controls: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginTop: 14, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth},
  speedBtn: {paddingHorizontal: 11, paddingVertical: 7, borderRadius: 10, borderWidth: 1},
  speedText: {fontSize: 12, fontWeight: '600', fontVariant: ['tabular-nums']},
  ctlGroup: {flexDirection: 'row', alignItems: 'center', gap: 6},
  ctl: {width: 38, height: 38, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  mainBtn: {flexDirection: 'row', alignItems: 'center', gap: 6, height: 44, paddingHorizontal: 16, borderRadius: 12},
  mainBtnText: {fontSize: 14, fontWeight: '600'},
  chapterRow: {flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 12},
  mini: {flexDirection: 'row', alignItems: 'center', gap: 4, paddingHorizontal: 10, paddingVertical: 6, borderRadius: 10, borderWidth: 1},
  miniText: {fontSize: 12, fontWeight: '500'},
  sleepHead: {flexDirection: 'row', alignItems: 'center', gap: 5, marginTop: 14, marginBottom: 8},
  sleepLabel: {fontSize: 12, fontWeight: '600'},
  chipRow: {flexDirection: 'row', flexWrap: 'wrap', gap: 8},
  recent: {flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 14, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth},
  recentLabel: {fontSize: 11},
  recentPill: {flexShrink: 1, flexDirection: 'row', alignItems: 'center', gap: 6, paddingHorizontal: 10, paddingVertical: 5, borderRadius: 10, borderWidth: 1},
  recentTitle: {flexShrink: 1, fontSize: 12},
  recentTime: {fontSize: 10, fontVariant: ['tabular-nums']},
  sectionHead: {flexDirection: 'row', alignItems: 'flex-end', justifyContent: 'space-between', paddingHorizontal: 16, marginTop: 24, marginBottom: 10},
  sectionTitle: {fontSize: 16, fontWeight: '700'},
  sectionCount: {fontSize: 12, fontWeight: '400'},
  sectionNote: {fontSize: 12, fontVariant: ['tabular-nums']},
  list: {overflow: 'hidden'},
  trackRow: {flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 14, paddingVertical: 11},
  trackBtn: {width: 40, height: 40, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  trackTitle: {fontSize: 14, fontWeight: '600'},
  trackSub: {fontSize: 12, marginTop: 2, fontVariant: ['tabular-nums']},
  link: {fontSize: 13, fontWeight: '600'},
  hscroll: {gap: 14, paddingHorizontal: 16},
  hItem: {width: 80, gap: 5},
  hTitle: {fontSize: 12, fontWeight: '700'},
  hSubRow: {flexDirection: 'row', alignItems: 'center', gap: 3},
  hSub: {fontSize: 11},
  speedList: {flexDirection: 'row', flexWrap: 'wrap', gap: 10, paddingVertical: 8},
  // 0.72.0 音乐库视觉对齐
  groupRail: {flexDirection: 'row', alignSelf: 'flex-start', marginHorizontal: 16, marginBottom: 10, padding: 3, gap: 2, borderWidth: 1, borderRadius: 12},
  groupTab: {paddingHorizontal: 15, paddingVertical: 7, borderRadius: 9},
  groupTabLabel: {fontSize: 13, fontWeight: '600'},
  musicTools: {flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 16},
  searchBox: {flex: 1, minWidth: 0, flexDirection: 'row', alignItems: 'center', gap: 8, height: 38, paddingHorizontal: 12, borderWidth: 1, borderRadius: 10},
  searchInput: {flex: 1, fontSize: 12},
  sortBtn: {width: 38, height: 38, alignItems: 'center', justifyContent: 'center', borderWidth: 1, borderRadius: 10},
  sortHint: {paddingHorizontal: 16, marginTop: 8, marginBottom: 2, fontSize: 11, fontVariant: ['tabular-nums']},
  trackCover: {width: 40, height: 40, borderRadius: 8},
  trackCoverFallback: {alignItems: 'center', justifyContent: 'center'},
  groupRow: {minHeight: 56},
  focusedRow: {borderLeftWidth: 3},
});
