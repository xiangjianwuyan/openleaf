export const gridInset = 11;

export function shelfLayout(value: string) {
  return {
    view: value === 'list' || value === 'list-compact' ? 'list' as const : 'grid' as const,
    compact: value === 'compact' || value === 'list-compact',
  };
}

export function layoutKey(view: 'grid' | 'list', compact: boolean) {
  if (!compact) return view;
  return view === 'list' ? 'list-compact' : 'compact';
}

export function nextPage(current: number, displayed: number, total: number, size: number) {
  return current !== displayed || current >= total ? current : Math.min(total, current + size);
}

export function shelfColumns(width: number, compact: boolean): number {
  if (!Number.isFinite(width) || width <= 0) return 3;
  const available = width - 2 * gridInset;
  return Math.max(1, Math.floor(available / (compact ? 84 : 112)));
}
