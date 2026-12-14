import React from 'react';
import {Text, type StyleProp, type TextStyle} from 'react-native';

/**
 * 设计包（素笺）使用 lucide-react 线性图标；RN 端用同源 lucide-static 字体
 * （app/src/main/assets/fonts/lucide.ttf，ISC 许可）按码位渲染，图形与设计稿一致。
 */
const CODEPOINTS = {
  AlertCircle: 57463,
  AlertTriangle: 57747,
  ArrowDown: 57410,
  ArrowLeft: 57416,
  ArrowLeftRight: 57930,
  ArrowRight: 57417,
  ArrowUp: 57418,
  ArrowUpDown: 58237,
  AudioLines: 58714,
  BarChart3: 58019,
  BookMarked: 58353,
  BookOpen: 57439,
  BookText: 58699,
  Bookmark: 57440,
  Check: 57452,
  CheckCircle2: 57894,
  CheckSquare: 57706,
  ChevronDown: 57453,
  ChevronLeft: 57454,
  ChevronRight: 57455,
  ChevronUp: 57456,
  Clock: 57479,
  Columns2: 57496,
  Compass: 57499,
  Copy: 57502,
  Cpu: 57513,
  Crop: 57515,
  DatabaseBackup: 58283,
  Download: 57522,
  Edit3: 57648,
  Ellipsis: 57526,
  ExternalLink: 57529,
  Eye: 57530,
  EyeOff: 57531,
  FileCode2: 57539,
  FilePlus2: 57545,
  FileText: 57548,
  Film: 57552,
  Folder: 57559,
  FolderCog: 58161,
  FolderInput: 58164,
  FolderOpen: 57927,
  FolderPlus: 57561,
  FolderTree: 58172,
  Gauge: 57791,
  Globe: 57576,
  Grip: 58289,
  HardDrive: 57581,
  Hash: 57583,
  Headphones: 57585,
  Highlighter: 57588,
  History: 57845,
  Image: 57590,
  Info: 57593,
  Layers: 58665,
  LayoutGrid: 57599,
  Leaf: 58078,
  Library: 57600,
  Link: 57602,
  List: 57606,
  ListChecks: 57808,
  ListMusic: 58080,
  ListOrdered: 57809,
  Lock: 57611,
  Maximize2: 57619,
  MessageSquarePlus: 58380,
  MessageSquareQuote: 58738,
  Moon: 57630,
  MoreHorizontal: 57526,
  Music: 57634,
  NotebookPen: 58774,
  Palette: 57821,
  Pause: 57646,
  Pin: 57945,
  Play: 57660,
  Plus: 57661,
  Puzzle: 58012,
  RefreshCw: 57669,
  RotateCcw: 57672,
  RotateCw: 57673,
  Rss: 57674,
  Scan: 57943,
  Search: 57681,
  Server: 57683,
  Settings: 57684,
  Settings2: 57925,
  Share2: 57686,
  ShieldCheck: 57855,
  SkipBack: 57695,
  SkipForward: 57696,
  Sliders: 57698,
  SlidersHorizontal: 58010,
  Sparkles: 58386,
  Square: 57703,
  Star: 57718,
  Sun: 57720,
  Tag: 57727,
  Timer: 57824,
  Trash2: 57742,
  Type: 57752,
  Undo2: 58017,
  Upload: 57758,
  UserRound: 58472,
  Video: 57765,
  Volume2: 57771,
  Wand2: 58199,
  X: 57778,
  ZoomIn: 57782,
  ZoomOut: 57783,
} as const;

export type IconName = keyof typeof CODEPOINTS;
export function isIconName(v: string): v is IconName {
  return Object.prototype.hasOwnProperty.call(CODEPOINTS, v);
}

export default function Icon({name, size = 18, color, style}: {
  name: IconName;
  size?: number;
  color?: string;
  style?: StyleProp<TextStyle>;
}): React.JSX.Element {
  return (
    <Text
      allowFontScaling={false}
      accessible={false}
      style={[{fontFamily: 'lucide', fontSize: size, lineHeight: size + 2, color, includeFontPadding: false}, style]}>
      {String.fromCodePoint(CODEPOINTS[name])}
    </Text>
  );
}
