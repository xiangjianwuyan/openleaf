import React from 'react';
import {Pressable, StyleSheet, Text, View} from 'react-native';
import OpenLeafNativeModule from '../specs/OpenLeafNativeModule';
import {safeNativeCall, useSettings} from '../theme';
import {openNativeScreen} from '../native';
import {formatMs, usePlayback} from '../library';
import Icon from './Icon';

/**
 * 跨页迷你播放条（素笺 App.tsx 迷你续播条）：悬在底部导航上方。
 * - 朗读：来自 TtsPlaybackService 实时快照，可在 RN 内直接播放/暂停/下一句/停止。
 * - 音频：原生播放器只持久化续播点，条上展示标题与位置，点按回原生播放器续播。
 * 无任何播放会话时不渲染，不放假条。
 */
export default function MiniPlayer(): React.JSX.Element | null {
  const {palette: p} = useSettings();
  const {playback, refresh} = usePlayback();
  const {tts, audio} = playback;

  const cmd = (c: 'toggle' | 'stop' | 'nextSentence') => {
    safeNativeCall<void>(() => OpenLeafNativeModule.ttsCommand(c), undefined);
    refresh(250);
  };

  if (tts.active) {
    return (
      <View style={[styles.bar, {backgroundColor: p.card, borderColor: p.line}]}>
        <Pressable accessibilityRole="button" accessibilityLabel="打开朗读页" style={styles.info} onPress={() => openNativeScreen('tts')}>
          <View style={[styles.tile, {backgroundColor: p.accentSoft}]}><Icon name="Headphones" size={20} color={p.cloth} /></View>
          <View style={styles.texts}>
            <Text style={[styles.title, {color: p.ink}]} numberOfLines={1}>
              {tts.title || '朗读'}{tts.chapter ? ` · ${tts.chapter}` : ''}
            </Text>
            <Text style={[styles.sub, {color: p.ink2}]} numberOfLines={1}>
              {tts.sentence || (tts.playing ? '正在朗读' : '已暂停')}{tts.sleepOn ? ` · ${tts.sleep}` : ''}
            </Text>
          </View>
        </Pressable>
        <Pressable accessibilityRole="button" accessibilityLabel={tts.playing ? '暂停朗读' : '继续朗读'} onPress={() => cmd('toggle')} style={[styles.round, {backgroundColor: p.cloth}]}>
          <Icon name={tts.playing ? 'Pause' : 'Play'} size={20} color={p.onAccent} />
        </Pressable>
        <Pressable accessibilityRole="button" accessibilityLabel="下一句" onPress={() => cmd('nextSentence')} style={styles.ghost}>
          <Icon name="SkipForward" size={18} color={p.ink2} />
        </Pressable>
        <Pressable accessibilityRole="button" accessibilityLabel="停止朗读" onPress={() => cmd('stop')} style={styles.ghost}>
          <Icon name="X" size={18} color={p.ink2} />
        </Pressable>
      </View>
    );
  }

  if (audio.resumable) {
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="回到音频播放器续播"
        onPress={() => openNativeScreen('audioPlayer')}
        style={[styles.bar, {backgroundColor: p.card, borderColor: p.line}]}
      >
        <View style={[styles.tile, {backgroundColor: p.accentSoft}]}><Icon name="Headphones" size={20} color={p.cloth} /></View>
        <View style={styles.texts}>
          <Text style={[styles.title, {color: p.ink}]} numberOfLines={1}>{audio.title || '上次播放的音频'}</Text>
          <Text style={[styles.sub, {color: p.ink2}]} numberOfLines={1}>可续播 · {formatMs(audio.positionMs)}</Text>
        </View>
        <View style={[styles.round, {backgroundColor: p.cloth}]}>
          <Icon name="Play" size={20} color={p.onAccent} />
        </View>
      </Pressable>
    );
  }
  return null;
}

const styles = StyleSheet.create({
  bar: {
    flexDirection: 'row', alignItems: 'center', gap: 8,
    marginHorizontal: 10, marginBottom: 6, paddingLeft: 8, paddingRight: 8, paddingVertical: 8,
    borderWidth: 1, borderRadius: 16,
    shadowColor: '#1E201D', shadowOpacity: 0.12, shadowRadius: 12, shadowOffset: {width: 0, height: 4}, elevation: 4,
  },
  info: {flex: 1, flexDirection: 'row', alignItems: 'center', gap: 10},
  tile: {width: 40, height: 40, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  texts: {flex: 1},
  title: {fontSize: 14, fontWeight: '700'},
  sub: {fontSize: 12, marginTop: 2},
  round: {width: 44, height: 44, borderRadius: 12, alignItems: 'center', justifyContent: 'center'},
  ghost: {width: 32, height: 36, alignItems: 'center', justifyContent: 'center'},
});
