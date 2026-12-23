import React, {createContext, useCallback, useContext, useEffect, useMemo, useState} from 'react';
import {DeviceEventEmitter} from 'react-native';
import type {OpenLeafSettings} from './specs/OpenLeafNativeModule';
import OpenLeafNativeModule from './specs/OpenLeafNativeModule';

export type ThemeName = OpenLeafSettings['theme'];

export const DEFAULT_SETTINGS: OpenLeafSettings = {
  theme: 'paper',
  textScale: 1,
  lineHeight: 1.75,
  serifBody: false,
  grip: true,
  motion: true,
};

export const THEME_NAMES: ThemeName[] = ['paper', 'sepia', 'cloth', 'night'];

/**
 * 色板：照抄用户偏好的「素笺」设计包（digital-library-app-ui/src/index.css + PAPER_THEMES）。
 * 字段名沿用旧接口（cloth=主强调墨绿、seal=暖赭强调），新增 inset/rail/muted/warmSoft/onAccent。
 */
export interface ThemePalette {
  paper: string;      // --paper-bg 页面底
  paper2: string;     // --paper-inset 凹陷底（分段控件、输入框）
  card: string;       // --paper-elevated 卡片
  rail: string;       // --paper-rail 侧栏/分组底
  ink: string;        // --ink-primary
  ink2: string;       // --ink-secondary（次级正文，满足 AA）
  muted: string;      // --ink-muted（仅装饰性元信息）
  cloth: string;      // --accent-primary
  cloth2: string;     // --accent-primary-hover
  seal: string;       // --accent-warm
  warmSoft: string;   // --accent-warm-soft
  line: string;       // --paper-border
  line2: string;      // --paper-border-strong
  accentSoft: string; // --accent-primary-soft
  onAccent: string;
  danger: string;
  dangerSoft: string;
  dark: boolean;
}

export const PALETTES: Record<ThemeName, ThemePalette> = {
  paper: {
    paper: '#F7F5F0', paper2: '#EFECE5', card: '#FFFFFF', rail: '#F1EEE7',
    ink: '#1E201D', ink2: '#5B5951', muted: '#8C897E',
    cloth: '#24594E', cloth2: '#1B463D', seal: '#B86A3B', warmSoft: '#F6EBE3',
    line: '#E5E0D5', line2: '#D6CFC1', accentSoft: '#E6F0ED', onAccent: '#F7F5F0',
    danger: '#963F32', dangerSoft: '#F5E8E5', dark: false,
  },
  sepia: {
    paper: '#F6F1E6', paper2: '#EDE6D7', card: '#FBF8F1', rail: '#F1EADC',
    ink: '#2B261E', ink2: '#5F574A', muted: '#8A8070',
    cloth: '#24594E', cloth2: '#1B463D', seal: '#A85E31', warmSoft: '#F3E6D8',
    line: '#DFD6C4', line2: '#CFC3AC', accentSoft: '#E3ECE6', onAccent: '#F7F5F0',
    danger: '#963F32', dangerSoft: '#F3E3DE', dark: false,
  },
  cloth: {
    paper: '#E3ECE4', paper2: '#D7E3D8', card: '#F4F8F3', rail: '#DCE7DD',
    ink: '#202E23', ink2: '#4A5C4E', muted: '#7A8B7D',
    cloth: '#24594E', cloth2: '#1B463D', seal: '#A65F35', warmSoft: '#EFE6DA',
    line: '#C4D4C6', line2: '#AFC3B2', accentSoft: '#D3E4DB', onAccent: '#F7F5F0',
    danger: '#8E3A2E', dangerSoft: '#EEDDD8', dark: false,
  },
  night: {
    paper: '#171918', paper2: '#222523', card: '#1F2220', rail: '#1B1E1C',
    ink: '#E6E4DD', ink2: '#B5B2A8', muted: '#8A877E',
    cloth: '#8FC3B4', cloth2: '#A8D4C7', seal: '#E0A57E', warmSoft: '#3A2C22',
    line: '#2E322F', line2: '#3E4440', accentSoft: '#22352F', onAccent: '#171918',
    danger: '#E59B8C', dangerSoft: '#3D2622', dark: true,
  },
};

export const THEME_LABELS: Record<ThemeName, string> = {
  paper: '素笺', sepia: '暖笺', cloth: '护眼青', night: '墨夜',
};

/** 设计包字体：标题衬线（宋体气质），正文无衬线。Android 上 serif 映射 Noto Serif CJK。 */
export const FONTS = {serif: 'serif', sans: undefined as string | undefined};

/**
 * 全局几何与排版令牌：归并各页面已有数值，供探索页与 App/Chrome 共用同一套节奏。
 * 取值来自 Hentai-Park ParkKit 的间距分级（4/8/12/16/24）与本项目既有界面数值，
 * 新增的 micro/badge/sectionTitle 是探索页已用值，不引入新的视觉尺寸。
 */
export const SPACE = {
  xxs: 2,
  xs: 4,
  sm: 6,
  md: 8,
  lg: 10,
  xl: 12,
  '2xl': 14,
  '3xl': 16,
  '4xl': 18,
  '5xl': 20,
  '6xl': 22,
  '7xl': 24,
  '8xl': 28,
  '9xl': 32,
  '10xl': 40,
} as const;

export const TYPE = {
  micro: 10,
  caption: 11,
  footnote: 12,
  bodySmall: 13,
  body: 14,
  label: 15,
  titleMedium: 16,
  titleSmall: 17,
  title: 18,
  displaySmall: 22,
  sectionTitle: 23,
  display: 26,
  pageTitle: 30,
} as const;

export const RADIUS = {
  micro: 5,
  small: 6,
  badge: 8,
  control: 10,
  card: 12,
  large: 14,
  panel: 16,
  sheet: 22,
  pill: 999,
} as const;

/** 素笺 .book-shadow / .book-shadow-sm 的 RN 近似（Android 用 elevation）。 */
export const SHADOW = {
  book: {shadowColor: '#1E201D', shadowOpacity: 0.14, shadowRadius: 12, shadowOffset: {width: 0, height: 6}, elevation: 5},
  bookSm: {shadowColor: '#1E201D', shadowOpacity: 0.12, shadowRadius: 6, shadowOffset: {width: 0, height: 3}, elevation: 2},
  card: {shadowColor: '#1E201D', shadowOpacity: 0.06, shadowRadius: 8, shadowOffset: {width: 0, height: 2}, elevation: 1},
};

export interface SettingsContextValue {
  settings: OpenLeafSettings;
  palette: ThemePalette;
  setSetting: <K extends keyof OpenLeafSettings>(key: K, value: OpenLeafSettings[K]) => void;
  setTheme: (theme: ThemeName) => void;
}

const SettingsContext = createContext<SettingsContextValue | null>(null);

function sanitize(value: Partial<OpenLeafSettings> | null | undefined): OpenLeafSettings {
  const out: OpenLeafSettings = {...DEFAULT_SETTINGS};
  if (!value) return out;
  if (value.theme && THEME_NAMES.includes(value.theme)) out.theme = value.theme;
  if (typeof value.textScale === 'number' && Number.isFinite(value.textScale)) {
    out.textScale = Math.min(2, Math.max(0.7, value.textScale));
  }
  if (typeof value.lineHeight === 'number' && Number.isFinite(value.lineHeight)) {
    out.lineHeight = Math.min(2.2, Math.max(1.0, value.lineHeight));
  }
  if (typeof value.serifBody === 'boolean') out.serifBody = value.serifBody;
  if (typeof value.grip === 'boolean') out.grip = value.grip;
  if (typeof value.motion === 'boolean') out.motion = value.motion;
  return out;
}

/** 原生模块在真机上可能尚未注册，这里统一兜底，避免页面直接崩溃。 */
export function safeNativeCall<T>(fn: () => T, fallback: T): T {
  try {
    const result = fn();
    return result === undefined || result === null ? fallback : result;
  } catch {
    return fallback;
  }
}

export async function safeNativeCallAsync<T>(fn: () => Promise<T>): Promise<T> {
  try {
    return await fn();
  } catch (error) {
    throw error instanceof Error ? error : new Error(String(error));
  }
}

function readSettings(): OpenLeafSettings {
  return sanitize(safeNativeCall<OpenLeafSettings | null>(() => OpenLeafNativeModule.getSettings(), null));
}

export function SettingsProvider({children}: {children: React.ReactNode}): React.JSX.Element {
  const [settings, setSettings] = useState<OpenLeafSettings>(() => readSettings());
  // 与 state 同步的可变镜像，让 setSetting 无需依赖 state、也不把副作用放进 updater。
  const settingsRef = React.useRef<OpenLeafSettings>(settings);

  // 再次读取，覆盖首帧可能尚未就绪的原生模块；不会有 DOM/localStorage 依赖。
  useEffect(() => {
    let alive = true;
    Promise.resolve(readSettings()).then(fresh => {
      if (!alive) return;
      setSettings(prev => {
        const keys: (keyof OpenLeafSettings)[] = ['theme', 'textScale', 'lineHeight', 'serifBody', 'grip', 'motion'];
        return keys.some(k => prev[k] !== fresh[k]) ? fresh : prev;
      });
    }).catch(() => undefined);
    return () => { alive = false; };
  }, []);

  useEffect(() => {
    const subscription = DeviceEventEmitter.addListener('OpenLeafSettingsChanged', () => {
      const fresh = readSettings();
      settingsRef.current = fresh;
      setSettings(fresh);
    });
    return () => subscription.remove();
  }, []);

  // state 变化时同步镜像（含上面的异步回读），保持两者一致。
  useEffect(() => { settingsRef.current = settings; }, [settings]);

  const setSetting = useCallback(<K extends keyof OpenLeafSettings>(key: K, value: OpenLeafSettings[K]) => {
    // 副作用（原生写入）不放在 state updater 内：StrictMode 下 updater 可能被调用两次，
    // 造成重复写入。这里只在值真正变化时写一次原生，再更新本地 state。
    const changed = settingsRef.current[key] !== value;
    if (!changed) return;
    settingsRef.current = {...settingsRef.current, [key]: value};
    safeNativeCall<void>(() => OpenLeafNativeModule.setSettings({[key]: value} as Partial<OpenLeafSettings>), undefined);
    setSettings(settingsRef.current);
  }, []);

  const setTheme = useCallback((theme: ThemeName) => setSetting('theme', theme), [setSetting]);
  const palette = PALETTES[settings.theme];

  const value = useMemo<SettingsContextValue>(
    () => ({settings, palette, setSetting, setTheme}),
    [settings, palette, setSetting, setTheme],
  );

  return <SettingsContext.Provider value={value}>{children}</SettingsContext.Provider>;
}

export function useSettings(): SettingsContextValue {
  const ctx = useContext(SettingsContext);
  if (!ctx) throw new Error('SettingsProvider missing');
  return ctx;
}
