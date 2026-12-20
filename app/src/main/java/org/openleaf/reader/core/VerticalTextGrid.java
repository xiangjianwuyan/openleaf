package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Source-offset-preserving grid for a basic top-to-bottom, right-to-left text layout.
 *
 * <p>Cells are logical Unicode code points. A caller supplies the number of rows and
 * columns that fit on one screen; rendering, font metrics, and touch handling remain
 * platform-specific. Newlines start a fresh column and apply the requested first-line
 * indent. No source text is inserted or rewritten.</p>
 */
public final class VerticalTextGrid {
    public static final class Cell {
        private final int page, column, row, startOffset, endOffset;

        private Cell(int page, int column, int row, int startOffset, int endOffset) {
            this.page = page;
            this.column = column;
            this.row = row;
            this.startOffset = startOffset;
            this.endOffset = endOffset;
        }

        public int page() { return page; }
        public int column() { return column; }
        public int row() { return row; }
        public int startOffset() { return startOffset; }
        public int endOffset() { return endOffset; }
    }

    private final String text;
    private final int rowsPerColumn, columnsPerPage, pageCount;
    private final Cell[] codeUnitCells;
    private final List<Cell> cells;

    private VerticalTextGrid(String text, int rowsPerColumn, int columnsPerPage,
                             int pageCount, Cell[] codeUnitCells, List<Cell> cells) {
        this.text = text;
        this.rowsPerColumn = rowsPerColumn;
        this.columnsPerPage = columnsPerPage;
        this.pageCount = pageCount;
        this.codeUnitCells = codeUnitCells;
        this.cells = cells;
    }

    public static VerticalTextGrid layout(String source, int rowsPerColumn, int columnsPerPage,
                                          int firstLineIndent, int paragraphGapColumns) {
        String text = source == null ? "" : source;
        int rows = Math.max(1, rowsPerColumn);
        int columns = Math.max(1, columnsPerPage);
        int indent = Math.max(0, Math.min(rows - 1, firstLineIndent));
        int gap = Math.max(0, Math.min(columns - 1, paragraphGapColumns));
        Cell[] byUnit = new Cell[text.length()];
        List<Cell> cells = new ArrayList<Cell>();
        int page = 0, column = 0, row = 0;

        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            int end = offset + Character.charCount(codePoint);
            if (codePoint == '\r' || codePoint == '\n') {
                if (codePoint == '\r' && end < text.length() && text.charAt(end) == '\n') end++;
                int advance = 1 + gap;
                for (int i = 0; i < advance; i++) {
                    if (column + 1 < columns) column++;
                    else { page++; column = 0; }
                }
                row = indent;
                offset = end;
                continue;
            }

            if (row >= rows) {
                if (column + 1 < columns) column++;
                else { page++; column = 0; }
                row = 0;
            }
            Cell cell = new Cell(page, column, row, offset, end);
            cells.add(cell);
            for (int i = offset; i < end; i++) byUnit[i] = cell;
            row++;
            offset = end;
        }

        // A newline has no glyph of its own. Resolve it to the next visible cell, or the
        // previous one at end-of-text, so reading anchors around paragraph breaks stay stable.
        Cell next = null;
        for (int i = byUnit.length - 1; i >= 0; i--) {
            if (byUnit[i] != null) next = byUnit[i];
            else if (next != null) byUnit[i] = next;
        }
        Cell previous = null;
        for (int i = 0; i < byUnit.length; i++) {
            if (byUnit[i] != null) previous = byUnit[i];
            else if (previous != null) byUnit[i] = previous;
        }

        int pages = cells.isEmpty() ? 1 : cells.get(cells.size() - 1).page + 1;
        return new VerticalTextGrid(text, rows, columns, pages, byUnit, cells);
    }

    public int pageCount() { return pageCount; }
    public int rowsPerColumn() { return rowsPerColumn; }
    public int columnsPerPage() { return columnsPerPage; }

    /** Returns the glyph cell containing the UTF-16 source offset, or null for empty text. */
    public Cell cellAt(int sourceOffset) {
        if (cells.isEmpty()) return null;
        int offset = Math.max(0, Math.min(text.length(), sourceOffset));
        if (offset == text.length()) return cells.get(cells.size() - 1);
        Cell found = codeUnitCells[offset];
        if (found != null) return found;
        for (int i = offset + 1; i < codeUnitCells.length; i++) {
            if (codeUnitCells[i] != null) return codeUnitCells[i];
        }
        for (int i = offset - 1; i >= 0; i--) {
            if (codeUnitCells[i] != null) return codeUnitCells[i];
        }
        return null;
    }

    public int pageForOffset(int sourceOffset) {
        Cell cell = cellAt(sourceOffset);
        return cell == null ? 0 : cell.page;
    }

    /** Maps a touch location to the next glyph in logical reading order. */
    public int offsetAt(int page, int column, int row) {
        long wanted = rank(Math.max(0, page), Math.max(0, column), Math.max(0, row));
        for (Cell cell : cells) {
            if (rank(cell.page, cell.column, cell.row) >= wanted) return cell.startOffset;
        }
        return text.length();
    }

    private long rank(int page, int column, int row) {
        return ((long) page * columnsPerPage + Math.min(column, columnsPerPage - 1))
                * rowsPerColumn + Math.min(row, rowsPerColumn - 1);
    }
}
