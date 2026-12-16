package org.openleaf.reader;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import org.openleaf.reader.core.BookSearch;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * Searches the same sanitized fragment that the EPUB WebView displays, and maps
 * every match back to a CFI anchor. Text matching itself is delegated to
 * {@link BookSearch#findText} so the four modes stay a single source of truth;
 * this class only owns the "DOM text -> CFI" adapter WebView needs.
 */
final class EpubSearch {
    static final int MAX_HITS = 10000;
    static final int MAX_HTML_CHARS = 8 * 1024 * 1024;
    private static final Pattern SPACE = java.util.regex.Pattern.compile("[\\s\\p{Zs}]+");
    private record Segment(int start, int end, String path, int offset) { }
    /** start/end are offsets in the concatenated text, kept for hit highlighting. */
    record Hit(int chapter, String path, int offset, String snippet, int start, int end) { }

    private EpubSearch() { }

    /**
     * Runs the shared matcher over one chapter's sanitized HTML.
     * Returns the matcher's authoritative truncated flag (never inferred from hits.size()),
     * so callers can tell "exactly N hits" from "hit the limit, there may be more".
     */
    static boolean collect(String fragment, int chapter, String query, boolean caseSensitive,
                           int mode, int nearWindow, int limit, BooleanSupplier cancelled,
                           List<Hit> hits) {
        Element body = Jsoup.parseBodyFragment(fragment.replace("\r\n", "\n").replace('\r', '\n')).body();
        StringBuilder text = new StringBuilder();
        List<Segment> segments = new ArrayList<>();
        IdentityHashMap<Node, Integer> starts = new IdentityHashMap<>();
        NodeTraversor.traverse(new NodeVisitor() {
            private int rawOffset;
            private void boundary(Node node) {
                if (node instanceof Element e && (e.isBlock() || e.normalName().equals("br"))) {
                    text.append('\0');
                }
            }
            @Override public void head(Node node, int depth) {
                boundary(node);
                if (node instanceof Element e && e.hasAttr("data-cfi")) starts.put(node, rawOffset);
                if (!(node instanceof TextNode tn)) return;
                String value = tn.getWholeText();
                Node parent = node.parentNode();
                while (parent != null && !starts.containsKey(parent)) parent = parent.parentNode();
                if (parent != null && !value.isEmpty()) {
                    segments.add(new Segment(text.length(), text.length() + value.length(),
                            ((Element) parent).attr("data-cfi"), rawOffset - starts.get(parent)));
                }
                text.append(value);
                rawOffset += value.length();
            }
            @Override public void tail(Node node, int depth) {
                starts.remove(node);
                boundary(node);
            }
        }, body);

        BookSearch.Result found = BookSearch.findText(text.toString(), query, caseSensitive,
                limit, cancelled, mode, nearWindow);
        for (BookSearch.Hit h : found.hits) {
            // The match may span several elements; anchor at the segment holding its start.
            int segment = 0;
            while (segment < segments.size() && segments.get(segment).end <= h.start) segment++;
            if (segment >= segments.size()) continue;
            Segment s = segments.get(segment);
            if (h.start < s.start) continue;
            int from = h.start, to = h.end;
            while (from > 0 && h.start - from < 28 && text.charAt(from - 1) != 0) from--;
            while (to < text.length() && to - h.end < 36 && text.charAt(to) != 0) to++;
            if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
            if (to < text.length() && Character.isLowSurrogate(text.charAt(to))) to++;
            String snippet = SPACE.matcher(text.subSequence(from, to)).replaceAll(" ").trim();
            hits.add(new Hit(chapter, s.path, s.offset + h.start - s.start, snippet, h.start, h.end));
        }
        return found.truncated;
    }
}
