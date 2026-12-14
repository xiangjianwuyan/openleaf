import OpenLeafNativeModule, {type NativeScreen, type NativeParams} from './specs/OpenLeafNativeModule';
import {safeNativeCall} from './theme';

/** 统一的原生入口：把结构化参数压成 JSON 传给薄桥接层，失败不抛出。 */
export function openNativeScreen(screen: NativeScreen, params?: NativeParams): void {
  const payload = params ? JSON.stringify(params) : undefined;
  safeNativeCall<void>(() => OpenLeafNativeModule.openNative(screen, payload), undefined);
}

/** 格式能力矩阵：来自九个设计包的 FORMAT_TOOL_MATRIX / cap 表，且只列原生真实存在的入口。 */
export type FormatKey = 'TXT' | 'EPUB' | 'PDF' | 'COMIC' | 'MD' | 'AUDIO' | 'VIDEO';

export const FORMAT_CAPABILITIES: Record<FormatKey, {tools: string[]; note: string}> = {
  TXT: {
    tools: ['书内查找', '排版设置', '正文编辑', '听书朗读', '段落注释'],
    note: '流式文本：字号/行距/段距/页边距/字距/简繁与自动翻页均可用',
  },
  MD: {
    tools: ['书内查找', '排版设置', '正文编辑', '听书朗读'],
    note: '与 TXT 共用文字阅读内核',
  },
  EPUB: {
    tools: ['目录', '书内查找', '排版设置', '高亮划线', '听书朗读'],
    note: '流式排版：字号/行距/页边距/缩进/对齐/简繁/外部 CSS',
  },
  PDF: {
    tools: ['跳页', '缩放', '夜间反色', '裁边'],
    note: '固定版式：不提供流式字号、行距调整',
  },
  COMIC: {
    tools: ['跳页', '阅读方向', '画面调节'],
    note: '图片阅读：仅目录/跳页/阅读模式/画面调节',
  },
  AUDIO: {
    tools: ['播放队列', '倍速', '定时停止', '歌词', '音效 DSP', 'M3U 导入导出'],
    note: '本机音频与在线音频由原生播放器处理',
  },
  VIDEO: {
    tools: ['本地视频', '已下载视频', '字幕', '续播'],
    note: '视频播放在原生媒体页完成',
  },
};

export function formatKey(raw: string): FormatKey {
  const f = (raw || '').toLowerCase();
  if (f === 'comic' || f === 'cbz' || f === 'zip') return 'COMIC';
  if (f === 'pdf') return 'PDF';
  if (f === 'epub') return 'EPUB';
  if (f === 'md' || f === 'markdown') return 'MD';
  if (f.includes('audio') || ['mp3', 'm4a', 'm4b', 'flac', 'wav', 'ogg'].includes(f)) return 'AUDIO';
  if (f.includes('video') || ['mp4', 'mkv', 'webm', 'avi'].includes(f)) return 'VIDEO';
  return 'TXT';
}

export const FORMAT_COLORS: Record<FormatKey, {bg: string; fg: string}> = {
  TXT: {bg: '#ECEAE3', fg: '#4F4D46'},
  MD: {bg: '#ECEAE3', fg: '#4F4D46'},
  EPUB: {bg: '#E6F0ED', fg: '#24594E'},
  PDF: {bg: '#F5E8E5', fg: '#963F32'},
  COMIC: {bg: '#ECEAF5', fg: '#524682'},
  AUDIO: {bg: '#F6EBE3', fg: '#8A4B2A'},
  VIDEO: {bg: '#F5EDE3', fg: '#7A4A18'},
};

export const FORMAT_LABEL: Record<FormatKey, string> = {
  TXT: 'TXT', MD: 'MD', EPUB: 'EPUB', PDF: 'PDF', COMIC: '漫画', AUDIO: '音频', VIDEO: '视频',
};
