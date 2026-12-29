package org.openleaf.reader.core;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Adds optional, in-memory dialogue emphasis to already-sanitized EPUB fragments.
 * It does not infer speakers or change the text; unmatched quotes are left alone.
 */
public final class EpubDialogueColorizer {
    public static final String DIALOGUE_CLASS = "openleaf-dialogue";
    public static final String INNER_CLASS = "openleaf-dialogue-inner";

    private EpubDialogueColorizer() { }

    /**
     * Wraps balanced Chinese dialogue quote pairs in text nodes. Matching is scoped to a
     * paragraph-like block so malformed quotation marks cannot color the rest of a chapter.
     */
    public static int colorize(Element root) {
        if (root == null) return 0;
        final List<TextNode> group = new ArrayList<TextNode>();
        final List<List<TextNode>> groups = new ArrayList<List<TextNode>>();
        final Element[] currentBlock = new Element[1];
        NodeTraversor.traverse(new NodeVisitor() {
            @Override public void head(Node node, int depth) {
                if (node instanceof Element && skippedElement((Element) node)) {
                    saveGroup(groups, group);
                    currentBlock[0] = null;
                    return;
                }
                if (!(node instanceof TextNode)) return;
                TextNode text = (TextNode) node;
                Element parent = text.parent();
                if (parent == null || skippedParent(parent)) {
                    saveGroup(groups, group);
                    currentBlock[0] = null;
                    return;
                }
                Element block = nearestBlock(parent, root);
                if (block != currentBlock[0]) {
                    saveGroup(groups, group);
                    currentBlock[0] = block;
                }
                group.add(text);
            }

            @Override public void tail(Node node, int depth) { }
        }, root);
        saveGroup(groups, group);
        int wrapped = 0;
        for (List<TextNode> textNodes : groups) wrapped += colorizeGroup(textNodes);
        return wrapped;
    }

    private static void saveGroup(List<List<TextNode>> groups, List<TextNode> current) {
        if (current.isEmpty()) return;
        groups.add(new ArrayList<TextNode>(current));
        current.clear();
    }

    private static boolean skippedElement(Element element) {
        String name = element.normalName();
        return "title".equals(name) || "script".equals(name) || "style".equals(name)
                || "code".equals(name) || "pre".equals(name) || "svg".equals(name)
                || "math".equals(name) || "h1".equals(name) || "h2".equals(name)
                || "h3".equals(name) || "h4".equals(name) || "h5".equals(name)
                || "h6".equals(name);
    }

    private static boolean skippedParent(Element parent) {
        for (Element current = parent; current != null; current = current.parent()) {
            if (skippedElement(current)
                    || current.hasClass(DIALOGUE_CLASS) || current.hasClass(INNER_CLASS)) return true;
        }
        return false;
    }

    private static Element nearestBlock(Element element, Element root) {
        for (Element current = element; current != null; current = current.parent()) {
            String name = current.normalName();
            if ("p".equals(name) || "div".equals(name) || "li".equals(name)
                    || "dd".equals(name) || "dt".equals(name) || "blockquote".equals(name)
                    || "td".equals(name) || "th".equals(name) || "section".equals(name)
                    || "article".equals(name) || "figcaption".equals(name)) return current;
            if (current == root) break;
        }
        return root;
    }

    private static int colorizeGroup(List<TextNode> nodes) {
        if (nodes.isEmpty()) return 0;
        StringBuilder text = new StringBuilder();
        int[] starts = new int[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            starts[i] = text.length();
            text.append(nodes.get(i).getWholeText());
        }
        byte[] styles = matchedStyles(text);
        int wrapped = 0;
        for (int nodeIndex = nodes.size() - 1; nodeIndex >= 0; nodeIndex--) {
            TextNode node = nodes.get(nodeIndex);
            String value = node.getWholeText();
            int start = starts[nodeIndex];
            List<Node> replacements = new ArrayList<Node>();
            boolean changed = false;
            int runStart = 0;
            while (runStart < value.length()) {
                byte style = styles[start + runStart];
                int runEnd = runStart + 1;
                while (runEnd < value.length() && styles[start + runEnd] == style) runEnd++;
                String part = value.substring(runStart, runEnd);
                if (style == 0) {
                    replacements.add(new TextNode(part));
                } else {
                    Element span = new Element("span")
                            .addClass(style == 1 ? DIALOGUE_CLASS : INNER_CLASS);
                    span.appendChild(new TextNode(part));
                    replacements.add(span);
                    wrapped++;
                    changed = true;
                }
                runStart = runEnd;
            }
            if (changed) {
                for (Node replacement : replacements) node.before(replacement);
                node.remove();
            }
        }
        nodes.clear();
        return wrapped;
    }

    private static final class Opening {
        final int index;
        final char closer;
        Opening(int index, char closer) {
            this.index = index; this.closer = closer;
        }
    }

    private static final class Pair {
        final int start;
        final int end;
        int depth;
        Pair(int start, int end) {
            this.start = start; this.end = end;
        }
    }

    private static byte[] matchedStyles(CharSequence text) {
        List<Pair> pairs = new ArrayList<Pair>();
        ArrayDeque<Opening> stack = new ArrayDeque<Opening>();
        int lastContent = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char closer = closerFor(c);
            if (closer != 0) {
                stack.push(new Opening(i, closer));
                lastContent = i;
            } else if (!stack.isEmpty() && stack.peek().closer == c) {
                Opening opening = stack.pop();
                if (lastContent > opening.index) pairs.add(new Pair(opening.index, i + 1));
                lastContent = i;
            } else if (!Character.isWhitespace(c)) {
                lastContent = i;
            }
        }
        if (pairs.isEmpty()) return new byte[text.length()];
        Collections.sort(pairs, Comparator.comparingInt(pair -> pair.start));
        ArrayDeque<Pair> nesting = new ArrayDeque<Pair>();
        for (Pair pair : pairs) {
            while (!nesting.isEmpty() && nesting.peek().end <= pair.start) nesting.pop();
            pair.depth = nesting.size();
            nesting.push(pair);
        }
        byte[] styles = new byte[text.length()];
        ArrayDeque<Pair> active = new ArrayDeque<Pair>();
        int next = 0;
        for (int i = 0; i < text.length(); i++) {
            while (next < pairs.size() && pairs.get(next).start == i) active.push(pairs.get(next++));
            while (!active.isEmpty() && active.peek().end <= i) active.pop();
            if (!active.isEmpty()) styles[i] = (byte) (active.peek().depth == 0 ? 1 : 2);
        }
        return styles;
    }

    private static char closerFor(char opener) {
        switch (opener) {
            case '“': return '”';
            case '「': return '」';
            case '‘': return '’';
            case '『': return '』';
            default: return 0;
        }
    }
}
