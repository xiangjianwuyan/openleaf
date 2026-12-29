import React from 'react';
import {BackHandler, Pressable, ScrollView, StyleSheet, Text, TextInput, View} from 'react-native';
import Icon, {isIconName, type IconName} from './Icon';
import {FONTS, RADIUS, SHADOW, SPACE, TYPE, useSettings} from '../theme';

/**
 * 「素笺」设计语言组件库（对照 digital-library-app-ui）：
 * 纸底 #F7F5F0 / 白卡 / 圆角 xl-2xl / 墨绿强调 / 暖赭点缀 / 宋体标题 + 无衬线正文。
 * 所有页面只通过这些组件取样式，保证四页与二级页视觉统一。
 */


/** Android 返回键：抽屉/二级页处于打开状态时拦截返回并关闭自身，而不是退出应用。 */
export function useBackClose(active: boolean, onClose: () => void): void {
  const ref = React.useRef(onClose);
  ref.current = onClose;
  React.useEffect(() => {
    if (!active) return undefined;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      ref.current();
      return true;
    });
    return () => sub.remove();
  }, [active]);
}

/** 图标：传 lucide 名称（与设计包同源线性图标）则渲染字体图标，否则按字形文本渲染（兼容旧调用）。 */
export function Glyph({icon, size = 18, color}: {icon: string; size?: number; color?: string}): React.JSX.Element {
  if (isIconName(icon)) return <Icon name={icon} size={size} color={color} />;
  return <Text style={{fontSize: size - 2, color, lineHeight: size + 2}}>{icon}</Text>;
}

export type TabId = 'shelf' | 'explore' | 'media' | 'mine';

export const TABS: {id: TabId; icon: IconName; label: string}[] = [
  {id: 'shelf', icon: 'Library', label: '书库'},
  {id: 'explore', icon: 'Compass', label: '探索'},
  {id: 'media', icon: 'Headphones', label: '媒体'},
  {id: 'mine', icon: 'UserRound', label: '我的'},
];

/** 品牌栏：「笺」字方印 + 名称；右侧放页面级操作。 */
export function Topbar({actions, subtitle}: {actions?: React.ReactNode; subtitle?: string}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.topbar, {backgroundColor: p.paper}]}>
      <View style={styles.brand}>
        <View style={[styles.brandMark, {backgroundColor: p.cloth}]}>
          <Text style={[styles.brandMarkText, {color: p.onAccent, fontFamily: FONTS.serif}]}>笺</Text>
        </View>
        <View>
          <Text style={[styles.brandTitle, {color: p.ink, fontFamily: FONTS.serif}]}>青简书房</Text>
          <Text style={[styles.brandSub, {color: p.muted}]}>{subtitle ?? '本地阅读 · 私人书房'}</Text>
        </View>
      </View>
      {actions ? <View style={styles.topActions}>{actions}</View> : null}
    </View>
  );
}

/** 页首：小字眉标 + 宋体大标题 + 说明。 */
export function Hero({eyebrow, title, description, aside}: {
  eyebrow: string;
  title: string;
  description?: string;
  aside?: React.ReactNode;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={styles.hero}>
      <View style={styles.heroMain}>
        <Text style={[styles.eyebrow, {color: p.seal}]}>{eyebrow}</Text>
        <Text style={[styles.heroTitle, {color: p.ink, fontFamily: FONTS.serif}]}>{title}</Text>
        {description ? <Text style={[styles.heroDesc, {color: p.ink2}]}>{description}</Text> : null}
      </View>
      {aside ? <View>{aside}</View> : null}
    </View>
  );
}

export function SectionTitle({title, note, action}: {
  title: string;
  note?: string;
  action?: React.ReactNode;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={styles.sectionTitle}>
      <View style={styles.sectionTitleLeft}>
        <Text style={[styles.sectionTitleText, {color: p.ink, fontFamily: FONTS.serif}]}>{title}</Text>
        {note ? <Text style={[styles.sectionNote, {color: p.muted}]}>{note}</Text> : null}
      </View>
      {action}
    </View>
  );
}

/** 小号文字按钮（「查看全部 ›」类）。 */
export function LinkButton({label, onPress}: {label: string; onPress: () => void}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable accessibilityRole="button" onPress={onPress} hitSlop={8}>
      <Text style={[styles.link, {color: p.cloth}]}>{label}</Text>
    </Pressable>
  );
}

export function Notice({children, tone}: {children: React.ReactNode; tone?: 'warn' | 'info'}): React.JSX.Element {
  const {palette: p} = useSettings();
  const warn = tone === 'warn';
  return (
    <View style={[styles.notice, {backgroundColor: warn ? p.warmSoft : p.accentSoft}]}>
      <Text style={[styles.noticeText, {color: warn ? p.seal : p.cloth}]}>{children}</Text>
    </View>
  );
}

/** 诚实能力说明：虚线框，明确哪些能力由原生页面承担。 */
export function CapabilityNote({children}: {children: React.ReactNode}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.capNote, {borderColor: p.line2, backgroundColor: p.rail}]}>
      <Text style={[styles.capNoteText, {color: p.ink2}]}>{children}</Text>
    </View>
  );
}

/** 胶囊筛选：选中墨绿实底，未选白底细边。count 为右侧计数。 */
export function Chip({label, active, onPress, tone, count}: {
  label: string;
  active?: boolean;
  onPress?: () => void;
  tone?: 'cloth' | 'seal';
  count?: number;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const fill = active ? (tone === 'seal' ? p.seal : p.cloth) : p.card;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{selected: Boolean(active)}}
      onPress={onPress}
      style={[styles.chip, {borderColor: active ? fill : p.line, backgroundColor: fill}]}
    >
      <Text style={[styles.chipText, {color: active ? p.onAccent : p.ink2}]}>{label}</Text>
      {count !== undefined ? (
        <Text style={[styles.chipCount, {color: active ? p.onAccent : p.muted}]}>{count}</Text>
      ) : null}
    </Pressable>
  );
}

/** 分段控件：凹陷底 + 白色浮起选中块（素笺 segmented）。 */
export function Segmented<T extends string>({values, value, onChange, labels}: {
  values: T[];
  value: T;
  onChange: (v: T) => void;
  labels?: Record<T, string>;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.segmented, {backgroundColor: p.paper2}]}>
      {values.map(v => {
        const on = v === value;
        return (
          <Pressable
            key={v}
            accessibilityRole="tab"
            accessibilityState={{selected: on}}
            onPress={() => onChange(v)}
            style={[styles.segment, on ? [{backgroundColor: p.card}, SHADOW.card] : null]}
          >
            <Text style={[styles.segmentText, {color: on ? p.ink : p.ink2, fontWeight: on ? '600' : '400'}]}>
              {labels ? labels[v] : v}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}

export function SearchBar({value, onChange, placeholder, onClear}: {
  value: string;
  onChange: (v: string) => void;
  placeholder: string;
  onClear?: () => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.searchBox, {backgroundColor: p.card, borderColor: p.line}]}>
      <Text style={[styles.searchIcon, {color: p.muted}]}>⌕</Text>
      <TextInput
        value={value}
        onChangeText={onChange}
        placeholder={placeholder}
        placeholderTextColor={p.muted}
        style={[styles.searchInput, {color: p.ink}]}
      />
      {value ? (
        <Pressable accessibilityRole="button" accessibilityLabel="清除" onPress={() => { onChange(''); onClear?.(); }} hitSlop={8}>
          <Text style={{color: p.muted, fontSize: 15}}>✕</Text>
        </Pressable>
      ) : null}
    </View>
  );
}

/** 功能入口卡：图标方块 + 标题 + 说明；onPress 必须接真实跳转。 */
export function Panel({icon, title, detail, onPress, tag}: {
  icon: string;
  title: string;
  detail: string;
  onPress?: () => void;
  tag?: string;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={({pressed}) => [styles.panel, {backgroundColor: pressed ? p.rail : p.card, borderColor: p.line}]}
    >
      <View style={styles.panelHead}>
        <View style={[styles.iconTile, {backgroundColor: p.accentSoft}]}>
          <Glyph icon={icon} size={20} color={p.cloth} />
        </View>
        {tag ? (
          <View style={[styles.tagPill, {backgroundColor: p.warmSoft}]}>
            <Text style={[styles.tagPillText, {color: p.seal}]}>{tag}</Text>
          </View>
        ) : null}
      </View>
      <Text style={[styles.panelTitle, {color: p.ink}]}>{title}</Text>
      <Text style={[styles.panelDetail, {color: p.ink2}]} numberOfLines={2}>{detail}</Text>
    </Pressable>
  );
}

/** 白卡分组容器（我的页三组、设置组）。 */
export function Group({children}: {children: React.ReactNode}): React.JSX.Element {
  const {palette: p} = useSettings();
  return <View style={[styles.group, {backgroundColor: p.card, borderColor: p.line}]}>{children}</View>;
}

/** 单行操作项：圆形图标 + 标题/说明 + 右箭头。 */
export function ActionRow({icon, title, detail, onPress, trailing, danger}: {
  icon?: string;
  title: string;
  detail?: string;
  onPress?: () => void;
  trailing?: React.ReactNode;
  danger?: boolean;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={({pressed}) => [styles.actionRow, {backgroundColor: pressed ? p.rail : 'transparent', borderBottomColor: p.line}]}
    >
      {icon ? (
        <View style={[styles.actionIconWrap, {backgroundColor: danger ? p.dangerSoft : p.accentSoft}]}>
          <Glyph icon={icon} size={20} color={danger ? p.danger : p.cloth} />
        </View>
      ) : null}
      <View style={styles.actionBody}>
        <Text style={[styles.actionTitle, {color: danger ? p.danger : p.ink}]}>{title}</Text>
        {detail ? <Text style={[styles.actionDetail, {color: p.ink2}]}>{detail}</Text> : null}
      </View>
      {trailing ?? <Icon name="ChevronRight" size={18} color={p.muted} />}
    </Pressable>
  );
}

/** 统计数字卡：衬线数字。 */
export function StatCard({value, label}: {value: string | number; label: string}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <View style={[styles.statCard, {backgroundColor: p.card, borderColor: p.line}]}>
      <Text style={[styles.statValue, {color: p.ink, fontFamily: FONTS.serif}]}>{value}</Text>
      <Text style={[styles.statLabel, {color: p.muted}]}>{label}</Text>
    </View>
  );
}

export function ProgressBar({value, color, height}: {value: number; color?: string; height?: number}): React.JSX.Element {
  const {palette: p} = useSettings();
  const v = Math.max(0, Math.min(1, value || 0));
  const h = height ?? 4;
  return (
    <View style={[styles.progressTrack, {backgroundColor: p.paper2, height: h, borderRadius: h}]}>
      <View style={{backgroundColor: color ?? p.cloth, width: `${v * 100}%`, height: h, borderRadius: h}} />
    </View>
  );
}

/** 主按钮 / 次按钮 / 危险按钮。 */
export function Button({label, onPress, kind, disabled, compact}: {
  label: string;
  onPress: () => void;
  kind?: 'primary' | 'secondary' | 'danger' | 'ghost';
  disabled?: boolean;
  compact?: boolean;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const k = kind ?? 'primary';
  const bg = k === 'primary' ? p.cloth : k === 'danger' ? p.dangerSoft : k === 'ghost' ? 'transparent' : p.card;
  const fg = k === 'primary' ? p.onAccent : k === 'danger' ? p.danger : k === 'ghost' ? p.cloth : p.ink;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{disabled: Boolean(disabled)}}
      disabled={disabled}
      onPress={onPress}
      style={({pressed}) => [
        styles.button,
        compact ? styles.buttonCompact : null,
        {backgroundColor: bg, borderColor: k === 'secondary' ? p.line2 : 'transparent', opacity: disabled ? 0.45 : pressed ? 0.85 : 1},
      ]}
    >
      <Text style={[styles.buttonText, {color: fg}]}>{label}</Text>
    </Pressable>
  );
}

/** 二级页：白色顶栏 + 返回 + 宋体标题。 */
export function SubPage({title, onBack, children, actions}: {
  title: string;
  onBack: () => void;
  children: React.ReactNode;
  actions?: React.ReactNode;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  useBackClose(true, onBack);
  return (
    <View style={[styles.subPage, {backgroundColor: p.paper}]}>
      <View style={[styles.subHeader, {borderBottomColor: p.line, backgroundColor: p.card}]}>
        <Pressable accessibilityRole="button" accessibilityLabel="返回" onPress={onBack} hitSlop={10} style={styles.backBtn}>
          <Text style={[styles.backText, {color: p.cloth}]}>‹ 返回</Text>
        </Pressable>
        <Text style={[styles.subTitle, {color: p.ink, fontFamily: FONTS.serif}]} numberOfLines={1}>{title}</Text>
        <View style={styles.subActions}>{actions}</View>
      </View>
      <ScrollView contentContainerStyle={styles.subBody}>{children}</ScrollView>
    </View>
  );
}

/** 底部抽屉（书籍详情、批量操作、排序菜单）：遮罩 + 白色圆角面板。 */
export function Sheet({visible, onClose, title, children}: {
  visible: boolean;
  onClose: () => void;
  title?: string;
  children: React.ReactNode;
}): React.JSX.Element | null {
  const {palette: p} = useSettings();
  useBackClose(visible, onClose);
  if (!visible) return null;
  return (
    <View style={StyleSheet.absoluteFill} pointerEvents="box-none">
      <Pressable accessibilityLabel="关闭" style={[StyleSheet.absoluteFill, styles.scrim]} onPress={onClose} />
      <View style={[styles.sheet, {backgroundColor: p.card, borderColor: p.line}]}>
        <View style={[styles.sheetGrip, {backgroundColor: p.line2}]} />
        {title ? <Text style={[styles.sheetTitle, {color: p.ink, fontFamily: FONTS.serif}]}>{title}</Text> : null}
        <ScrollView style={styles.sheetScroll} contentContainerStyle={styles.sheetBody} keyboardShouldPersistTaps="handled">
          {children}
        </ScrollView>
      </View>
    </View>
  );
}

export function ToggleRow({label, value, onChange, detail}: {
  label: string;
  value: boolean;
  onChange: (v: boolean) => void;
  detail?: string;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  return (
    <Pressable
      accessibilityRole="switch"
      accessibilityState={{checked: value}}
      onPress={() => onChange(!value)}
      style={[styles.toggleRow, {borderBottomColor: p.line}]}
    >
      <View style={styles.actionBody}>
        <Text style={[styles.actionTitle, {color: p.ink}]}>{label}</Text>
        {detail ? <Text style={[styles.actionDetail, {color: p.ink2}]}>{detail}</Text> : null}
      </View>
      <View style={[styles.switch, {backgroundColor: value ? p.cloth : p.line2}]}>
        <View style={[styles.switchKnob, {backgroundColor: '#FFFFFF', transform: [{translateX: value ? 18 : 2}]}]} />
      </View>
    </Pressable>
  );
}

export function StepperRow({label, value, min, max, step, format, onChange}: {
  label: string;
  value: number;
  min: number;
  max: number;
  step: number;
  format?: (v: number) => string;
  onChange: (v: number) => void;
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const dec = () => onChange(Math.max(min, +(value - step).toFixed(2)));
  const inc = () => onChange(Math.min(max, +(value + step).toFixed(2)));
  return (
    <View style={[styles.stepperRow, {borderBottomColor: p.line}]}>
      <Text style={[styles.stepperLabel, {color: p.ink}]}>{label}</Text>
      <View style={[styles.stepperControls, {backgroundColor: p.paper2}]}>
        <Pressable accessibilityRole="button" accessibilityLabel={`${label}减少`} onPress={dec} style={styles.stepBtn}>
          <Text style={{color: p.ink, fontSize: 17}}>−</Text>
        </Pressable>
        <Text style={[styles.stepperValue, {color: p.cloth}]}>{format ? format(value) : value}</Text>
        <Pressable accessibilityRole="button" accessibilityLabel={`${label}增加`} onPress={inc} style={styles.stepBtn}>
          <Text style={{color: p.ink, fontSize: 17}}>＋</Text>
        </Pressable>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  topbar: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: SPACE['3xl'], paddingTop: SPACE['4xl'], paddingBottom: SPACE.lg},
  brand: {flexDirection: 'row', alignItems: 'center', gap: SPACE.lg},
  brandMark: {width: 36, height: 36, alignItems: 'center', justifyContent: 'center', borderRadius: RADIUS.card},
  brandMarkText: {fontSize: TYPE.title, fontWeight: '700'},
  brandTitle: {fontSize: TYPE.titleSmall, fontWeight: '700', letterSpacing: 0.5},
  brandSub: {fontSize: TYPE.caption, marginTop: 1},
  topActions: {flexDirection: 'row', alignItems: 'center', gap: SPACE.md},
  hero: {flexDirection: 'row', alignItems: 'flex-end', gap: SPACE.xl, paddingHorizontal: SPACE['3xl'], paddingTop: SPACE.md, paddingBottom: SPACE['2xl']},
  heroMain: {flex: 1},
  eyebrow: {fontSize: TYPE.caption, letterSpacing: 1.6, fontWeight: '600'},
  heroTitle: {fontSize: TYPE.display, fontWeight: '700', marginTop: SPACE.xs, letterSpacing: 0.5},
  heroDesc: {fontSize: TYPE.bodySmall, lineHeight: 20, marginTop: SPACE.sm},
  sectionTitle: {flexDirection: 'row', alignItems: 'flex-end', justifyContent: 'space-between', paddingHorizontal: SPACE['3xl'], marginTop: SPACE['6xl'], marginBottom: SPACE.lg},
  sectionTitleLeft: {flex: 1, flexDirection: 'row', alignItems: 'baseline', gap: SPACE.md, flexWrap: 'wrap'},
  sectionTitleText: {fontSize: TYPE.titleSmall, fontWeight: '700'},
  sectionNote: {fontSize: TYPE.footnote},
  link: {fontSize: TYPE.bodySmall, fontWeight: '600'},
  notice: {marginHorizontal: SPACE['3xl'], marginVertical: SPACE.sm, paddingHorizontal: SPACE['2xl'], paddingVertical: SPACE.lg, borderRadius: RADIUS.card},
  noticeText: {fontSize: TYPE.bodySmall, lineHeight: 19},
  capNote: {marginHorizontal: SPACE['3xl'], marginVertical: SPACE.md, padding: SPACE.xl, borderWidth: 1, borderStyle: 'dashed', borderRadius: RADIUS.card},
  capNoteText: {fontSize: TYPE.footnote, lineHeight: 18},
  chip: {flexDirection: 'row', alignItems: 'center', gap: 5, minHeight: 32, paddingHorizontal: 13, borderWidth: 1, borderRadius: RADIUS.pill},
  chipText: {fontSize: TYPE.bodySmall},
  chipCount: {fontSize: TYPE.caption, fontVariant: ['tabular-nums']},
  segmented: {flexDirection: 'row', padding: 3, borderRadius: RADIUS.card, gap: SPACE.xxs},
  segment: {flex: 1, minHeight: 34, alignItems: 'center', justifyContent: 'center', borderRadius: 9, paddingHorizontal: SPACE.sm},
  segmentText: {fontSize: TYPE.bodySmall},
  searchBox: {flexDirection: 'row', alignItems: 'center', gap: SPACE.md, minHeight: 42, paddingHorizontal: 13, borderWidth: 1, borderRadius: RADIUS.card},
  searchIcon: {fontSize: TYPE.titleSmall},
  searchInput: {flex: 1, fontSize: TYPE.body, paddingVertical: SPACE.md},
  panel: {flex: 1, minWidth: 150, padding: SPACE['2xl'], borderWidth: 1, borderRadius: RADIUS.panel, gap: SPACE.sm},
  panelHead: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between'},
  iconTile: {width: 36, height: 36, alignItems: 'center', justifyContent: 'center', borderRadius: RADIUS.control},
  iconTileText: {fontSize: TYPE.titleSmall},
  tagPill: {paddingHorizontal: 7, paddingVertical: SPACE.xxs, borderRadius: RADIUS.small},
  tagPillText: {fontSize: TYPE.micro, fontWeight: '600'},
  panelTitle: {fontSize: TYPE.label, fontWeight: '600', marginTop: SPACE.xs},
  panelDetail: {fontSize: TYPE.footnote, lineHeight: 17},
  group: {marginHorizontal: SPACE['3xl'], borderWidth: 1, borderRadius: RADIUS.panel, overflow: 'hidden'},
  actionRow: {flexDirection: 'row', alignItems: 'center', gap: SPACE.xl, minHeight: 56, paddingHorizontal: SPACE['2xl'], paddingVertical: SPACE.lg, borderBottomWidth: StyleSheet.hairlineWidth},
  actionIconWrap: {width: 32, height: 32, borderRadius: RADIUS.control, alignItems: 'center', justifyContent: 'center'},
  actionIcon: {fontSize: TYPE.label},
  actionBody: {flex: 1},
  actionTitle: {fontSize: TYPE.label, fontWeight: '500'},
  actionDetail: {fontSize: TYPE.footnote, marginTop: SPACE.xxs, lineHeight: 17},
  actionArrow: {fontSize: 20},
  statCard: {flex: 1, paddingVertical: SPACE.xl, paddingHorizontal: SPACE.xl, borderWidth: 1, borderRadius: RADIUS.large},
  statValue: {fontSize: TYPE.displaySmall, fontWeight: '700', fontVariant: ['tabular-nums']},
  statLabel: {fontSize: TYPE.caption, marginTop: SPACE.xxs},
  progressTrack: {overflow: 'hidden'},
  button: {minHeight: 42, paddingHorizontal: SPACE['3xl'], alignItems: 'center', justifyContent: 'center', borderRadius: RADIUS.card, borderWidth: 1},
  buttonCompact: {minHeight: 34, paddingHorizontal: SPACE.xl, borderRadius: RADIUS.control},
  buttonText: {fontSize: TYPE.body, fontWeight: '600'},
  subPage: {flex: 1},
  subHeader: {flexDirection: 'row', alignItems: 'center', gap: SPACE.lg, paddingHorizontal: SPACE.xl, paddingTop: SPACE['3xl'], paddingBottom: SPACE.xl, borderBottomWidth: 1},
  backBtn: {minWidth: 56, minHeight: 32, justifyContent: 'center'},
  backText: {fontSize: TYPE.label, fontWeight: '600'},
  subTitle: {flex: 1, fontSize: TYPE.title, fontWeight: '700'},
  subActions: {flexDirection: 'row', gap: SPACE.md},
  subBody: {paddingBottom: 40},
  scrim: {backgroundColor: 'rgba(30,32,29,0.38)'},
  sheet: {position: 'absolute', left: 0, right: 0, bottom: 0, maxHeight: '86%', borderTopLeftRadius: RADIUS.sheet, borderTopRightRadius: RADIUS.sheet, borderWidth: 1, paddingTop: SPACE.md},
  sheetGrip: {alignSelf: 'center', width: 40, height: 4, borderRadius: SPACE.xxs, marginBottom: SPACE.sm},
  sheetTitle: {fontSize: TYPE.title, fontWeight: '700', paddingHorizontal: SPACE['4xl'], paddingVertical: SPACE.md},
  sheetScroll: {flexGrow: 0},
  sheetBody: {paddingBottom: 28},
  toggleRow: {flexDirection: 'row', alignItems: 'center', gap: SPACE.xl, minHeight: 56, paddingHorizontal: SPACE['2xl'], paddingVertical: SPACE.lg, borderBottomWidth: StyleSheet.hairlineWidth},
  switch: {width: 42, height: 24, borderRadius: 12, justifyContent: 'center'},
  switchKnob: {width: 20, height: 20, borderRadius: 10},
  stepperRow: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', minHeight: 56, paddingHorizontal: SPACE['2xl'], borderBottomWidth: StyleSheet.hairlineWidth},
  stepperLabel: {fontSize: TYPE.label},
  stepperControls: {flexDirection: 'row', alignItems: 'center', borderRadius: RADIUS.control, padding: SPACE.xxs},
  stepBtn: {width: 36, height: 32, alignItems: 'center', justifyContent: 'center'},
  stepperValue: {minWidth: 54, textAlign: 'center', fontSize: TYPE.body, fontWeight: '600', fontVariant: ['tabular-nums']},
});

/**
 * 素笺页首（LibraryView/ExploreView/MeView 顶部）：宋体粗大标题 + 胶囊徽标 + 灰色说明，
 * 右侧一个主操作按钮（墨绿实心或白底描边）。取代旧的品牌栏 + 眉标大标题。
 */
export function PageHeader({title, badge, badgeIcon, subtitle, action}: {
  title: string;
  badge?: string;
  badgeIcon?: IconName;
  subtitle?: string;
  action?: {label: string; icon?: IconName; onPress: () => void; kind?: 'primary' | 'outline'};
}): React.JSX.Element {
  const {palette: p} = useSettings();
  const primary = action?.kind !== 'outline';
  return (
    <View style={headerStyles.wrap}>
      <View style={headerStyles.left}>
        <View style={headerStyles.titleRow}>
          <Text style={[headerStyles.title, {color: p.ink, fontFamily: FONTS.serif}]}>{title}</Text>
          {badge ? (
            <View style={[headerStyles.badge, {backgroundColor: badgeIcon ? p.paper2 : p.accentSoft, borderColor: badgeIcon ? p.line2 : p.accentSoft}]}>
              {badgeIcon ? <Icon name={badgeIcon} size={13} color={p.ink2} /> : null}
              <Text style={[headerStyles.badgeText, {color: badgeIcon ? p.ink2 : p.cloth}]}>{badge}</Text>
            </View>
          ) : null}
        </View>
        {subtitle ? <Text style={[headerStyles.subtitle, {color: p.ink2}]}>{subtitle}</Text> : null}
      </View>
      {action ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={action.label}
          onPress={action.onPress}
          style={({pressed}) => [
            headerStyles.action,
            primary
              ? {backgroundColor: pressed ? p.cloth2 : p.cloth, borderColor: p.cloth}
              : {backgroundColor: pressed ? p.rail : p.card, borderColor: p.line},
          ]}>
          {action.icon ? <Icon name={action.icon} size={17} color={primary ? p.onAccent : p.ink} /> : null}
          <Text style={[headerStyles.actionText, {color: primary ? p.onAccent : p.ink}]}>{action.label}</Text>
        </Pressable>
      ) : null}
    </View>
  );
}

const headerStyles = StyleSheet.create({
  wrap: {flexDirection: 'row', alignItems: 'flex-start', gap: SPACE.xl, paddingHorizontal: SPACE['3xl'], paddingTop: SPACE['5xl'], paddingBottom: SPACE['2xl']},
  left: {flex: 1, minWidth: 0},
  titleRow: {flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: SPACE.lg},
  title: {fontSize: TYPE.pageTitle, fontWeight: '700', letterSpacing: 0.5},
  badge: {flexDirection: 'row', alignItems: 'center', gap: SPACE.xs, borderRadius: RADIUS.pill, borderWidth: 1, paddingHorizontal: SPACE.lg, paddingVertical: 3},
  badgeText: {fontSize: 12.5, fontWeight: '500'},
  subtitle: {fontSize: TYPE.bodySmall, lineHeight: 19, marginTop: SPACE.sm},
  action: {flexDirection: 'row', alignItems: 'center', gap: SPACE.sm, borderRadius: RADIUS.large, borderWidth: 1, paddingHorizontal: SPACE['2xl'], paddingVertical: SPACE.lg, marginTop: SPACE.xs},
  actionText: {fontSize: TYPE.body, fontWeight: '600'},
});
