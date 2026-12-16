import React, {useEffect, useState} from 'react';
import {Image, StyleSheet, Text, View} from 'react-native';
import {FONTS, SHADOW} from '../theme';
import {FORMAT_LABEL, formatKey} from '../native';
import Icon from './Icon';

/**
 * 素笺 BookCover：真实封面优先（file://），失败或缺图时走「色块 + 纹样 + 衬线书名」回退。
 * 尺寸与设计包一致：xs 40x56 / sm 56x76 / md 80x110 / lg 112x152 / xl 132x180。
 */
export type CoverSize = 'xs' | 'sm' | 'md' | 'lg' | 'xl' | 'fill';

const SIZES: Record<Exclude<CoverSize, 'fill'>, {w: number; h: number; r: number; title: number}> = {
  xs: {w: 40, h: 56, r: 4, title: 8},
  sm: {w: 56, h: 76, r: 5, title: 10},
  md: {w: 80, h: 110, r: 6, title: 12},
  lg: {w: 112, h: 152, r: 7, title: 15},
  xl: {w: 132, h: 180, r: 8, title: 17},
};

/** 设计包 COVER_PALETTES：墨绿、赭石、黛蓝、绛紫、竹青、檀褐。 */
const COVER_PALETTES = [
  {bg: '#24594E', fg: '#F2EBDD', line: 'rgba(242,235,221,0.35)'},
  {bg: '#8A4B2A', fg: '#F6EBDD', line: 'rgba(246,235,221,0.32)'},
  {bg: '#2F4A63', fg: '#EEF1F4', line: 'rgba(238,241,244,0.30)'},
  {bg: '#5A4470', fg: '#F1EBF5', line: 'rgba(241,235,245,0.30)'},
  {bg: '#5E7A55', fg: '#F2F4EC', line: 'rgba(242,244,236,0.32)'},
  {bg: '#6B5540', fg: '#F4EDE2', line: 'rgba(244,237,226,0.30)'},
];

function hash(s: string): number {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0;
  return Math.abs(h);
}

export default function BookCover({id, title, author, format, coverPath, size, favorite, showFormat, progress, progressColor}: {
  id: string;
  title: string;
  author?: string;
  format: string;
  coverPath?: string;
  size: CoverSize;
  favorite?: boolean;
  showFormat?: boolean;
  progress?: number;
  progressColor?: string;
}): React.JSX.Element {
  const [failed, setFailed] = useState(false);
  useEffect(() => setFailed(false), [coverPath]);
  const fill = size === 'fill';
  const dim = fill ? {w: 0, h: 0, r: 7, title: 13} : SIZES[size];
  const box = fill ? styles.fill : {width: dim.w, height: dim.h};
  const pal = COVER_PALETTES[hash(id || title) % COVER_PALETTES.length];
  const pattern = hash(title) % 4;
  const fmt = FORMAT_LABEL[formatKey(format)];
  const small = size === 'xs' || size === 'sm';
  const uri = coverPath && !failed ? (coverPath.startsWith('file://') ? coverPath : `file://${coverPath}`) : null;
  const clampedProgress = typeof progress === 'number' && progress > 0 ? Math.max(0, Math.min(1, progress)) : 0;
  const showProgressBar = clampedProgress > 0 && !small;

  return (
    <View style={[box, {borderRadius: dim.r}, size === 'xs' ? SHADOW.bookSm : SHADOW.book]}>
      <View style={[StyleSheet.absoluteFill, styles.clip, {borderRadius: dim.r, backgroundColor: pal.bg}]}>
        {uri ? (
          <Image source={{uri}} style={StyleSheet.absoluteFill} resizeMode="cover" onError={() => setFailed(true)} />
        ) : (
          <>
            {pattern === 0 ? <View style={[styles.frame, {borderColor: pal.line}]} /> : null}
            {pattern === 1 ? <View style={[styles.band, {backgroundColor: pal.line}]} /> : null}
            {pattern === 2 ? <View style={[styles.arch, {borderColor: pal.line}]} /> : null}
            {pattern === 3 ? (
              <View style={[styles.seal, {borderColor: pal.fg}]}>
                <Text style={[styles.sealText, {color: pal.fg}]}>{(title || '书').slice(0, 1)}</Text>
              </View>
            ) : null}
            {!small ? (
              <View style={styles.titleWrap}>
                <Text style={[styles.title, {color: pal.fg, fontSize: dim.title, fontFamily: FONTS.serif}]} numberOfLines={3}>
                  {title}
                </Text>
                {author ? (
                  <Text style={[styles.author, {color: pal.fg}]} numberOfLines={1}>{author}</Text>
                ) : null}
              </View>
            ) : (
              <Text style={[styles.smallTitle, {color: pal.fg, fontFamily: FONTS.serif}]} numberOfLines={2}>
                {(title || '书').slice(0, 4)}
              </Text>
            )}
          </>
        )}
        {/* 书脊高光与右侧纸口微边，增强实体书质感 */}
        <View style={styles.spineDark} />
        <View style={styles.spineLight} />
        <View style={styles.pageEdge} />
        <View style={[styles.innerRing, {borderRadius: dim.r}]} pointerEvents="none" />
        {showFormat !== false && !small ? (
          <View style={[styles.formatBadge, showProgressBar ? styles.formatBadgeRaised : null]}>
            <Text style={styles.formatBadgeText}>{fmt}</Text>
          </View>
        ) : null}
        {favorite && !small ? (
          <View style={styles.fav}>
            <Icon name="Star" size={10} color="#FFFFFF" />
          </View>
        ) : null}
        {showProgressBar ? (
          <View style={styles.progressTrack}>
            <View style={[styles.progressFill, {width: `${Math.round(clampedProgress * 100)}%`, backgroundColor: progressColor || '#4E8F78'}]} />
          </View>
        ) : null}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  fill: {width: '100%', aspectRatio: 0.70},
  clip: {overflow: 'hidden'},
  frame: {position: 'absolute', top: '7%', left: '12%', right: '7%', bottom: '7%', borderWidth: 1, borderRadius: 2},
  band: {position: 'absolute', left: 0, right: 0, top: '62%', height: '9%'},
  arch: {position: 'absolute', left: '22%', right: '14%', top: '10%', height: '48%', borderWidth: 1, borderTopLeftRadius: 999, borderTopRightRadius: 999},
  seal: {position: 'absolute', right: '10%', bottom: '10%', width: 20, height: 20, borderWidth: 1, borderRadius: 3, alignItems: 'center', justifyContent: 'center'},
  sealText: {fontSize: 11, fontWeight: '700'},
  titleWrap: {position: 'absolute', left: '16%', right: '9%', top: '13%'},
  title: {fontWeight: '700', lineHeight: undefined},
  author: {fontSize: 9, marginTop: 4, opacity: 0.85},
  smallTitle: {position: 'absolute', left: '16%', right: '6%', top: '12%', fontSize: 9, fontWeight: '700'},
  spineDark: {position: 'absolute', left: 0, top: 0, bottom: 0, width: '4%', backgroundColor: 'rgba(0,0,0,0.22)'},
  spineLight: {position: 'absolute', left: '4%', top: 0, bottom: 0, width: '3%', backgroundColor: 'rgba(255,255,255,0.16)'},
  pageEdge: {position: 'absolute', right: 0, top: 0, bottom: 0, width: 1.5, backgroundColor: 'rgba(255,255,255,0.14)'},
  innerRing: {position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, borderWidth: StyleSheet.hairlineWidth, borderColor: 'rgba(0,0,0,0.10)'},
  formatBadge: {position: 'absolute', left: 5, bottom: 5, paddingHorizontal: 5, paddingVertical: 1.5, borderRadius: 4, backgroundColor: 'rgba(18,20,18,0.62)'},
  formatBadgeRaised: {bottom: 7},
  formatBadgeText: {color: '#FFFFFF', fontSize: 8.5, fontWeight: '700', letterSpacing: 0.4},
  fav: {position: 'absolute', right: 5, top: 5, width: 18, height: 18, borderRadius: 9, backgroundColor: '#B86A3B', alignItems: 'center', justifyContent: 'center'},
  favText: {color: '#FFFFFF', fontSize: 11},
  progressTrack: {position: 'absolute', left: 0, right: 0, bottom: 0, height: 3, backgroundColor: 'rgba(0,0,0,0.34)'},
  progressFill: {height: 3},
});
