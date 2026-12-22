package org.androiddaisyreader.model;

import static org.androiddaisyreader.model.XmlUtilities.obtainEncodingStringFromInputStream;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;

public class DaisySnippet extends Snippet {
    private Document doc;
    private String id;
    private boolean fin;
    private boolean suppress;
    private String imgSrc;
    private BookContext bookContext;
    private StringBuilder stringBuilder = new StringBuilder(500);

    // Prevent people from using the default constructor.
    @SuppressWarnings("unused")
    private DaisySnippet() {
    }

    /**
     * Create a DAISY 2.02 snippet.
     * 
     * Uses a jsoup document and the id part of a composite reference. This
     * constructor should be significantly faster than the one that creates a
     * jsoup document.
     * 
     * @param doc the jsoup representation of the HTML document
     * @param id the id used to get the text.
     */
    DaisySnippet(Document doc, String id) {
        this.doc = doc;
        this.id = id;
    }

    /**
     * Create a DAISY 2.02 snippet. Uses the book's context & a composite
     * reference.
     * 
     * The context may be a file location, an index into a zip file, etc. The
     * context is needed as composite references contain relative references.
     * 
     * A composite reference is formatted as follows:
     * fire_safety.html#dol_1_4_rgn_cnt_0043 An example of the reference in
     * context follows: <text src="fire_safety.html#dol_1_4_rgn_cnt_0043"
     * id="rgn_txt_0004_0017"/>
     * 
     * @param context
     * @param compositeReference
     */
    DaisySnippet(BookContext context, String compositeReference) {
        if (context == null) {
            throw new IllegalArgumentException("Programming error: context needs to be set");
        }

        bookContext = context;
        String[] elements = parseCompositeReference(compositeReference);
        String uri = elements[0];
        this.id = elements[1];
        InputStream contents = null;
        try {
            contents = context.getResource(uri);
            String encoding = obtainEncodingStringFromInputStream(contents);
            doc = Jsoup.parse(contents, encoding, context.getBaseUri());
        } catch (IOException ioe) {
            // TODO 20120214 (jharty): we need to consider more appropriate
            // error reporting.
            throw new RuntimeException("TODO fix me", ioe);
        } finally {
            try {
                if (contents != null) {
                    contents.close();
                }
            } catch (IOException e) {
                //
            }
        }
    }

    /**
     * Split a composite reference into the constituent parts.
     * 
     * A composite reference is formatted as follows:
     * fire_safety.html#dol_1_4_rgn_cnt_0043 An example of the reference in
     * context follows: <text src="fire_safety.html#dol_1_4_rgn_cnt_0043"
     * id="rgn_txt_0004_0017"/>
     * 
     * @param compositeReference to split
     * @return 2 strings, the first [0] contains the relative filename, the
     *         second [1] contains the id.
     * @throws IllegalArgumentException if the composite reference doesn't match
     *             the expected structure.
     */
    public static String[] parseCompositeReference(String compositeReference) {
        String[] elements = compositeReference.split("#");
        if (elements.length != 2) {
            throw new IllegalArgumentException(
                    "Expected composite reference in the form uri#id, got " + compositeReference);
        }
        return elements;
    }

    /**
     * Retrieve text from specified id to another id element
     *
     * @return string result
     */
    @Override
    public String getText() {
        Element element = doc.getElementById(id);
        if (element == null) return "";
        if (element.text().isEmpty()) {
            element = element.nextElementSibling();
            if (element == null) return "";
        }
        if (RubyConfig.isRubyMode()) {
            // ルビモード: 底字を除去し、ルビ（rt）のみ残す
            for (Element ruby : element.select("ruby")) {
                String rubyText = ruby.select("rt").text();
                ruby.replaceWith(new TextNode(rubyText));
            }
        } else {
            // 底字モード: ルビ（rt）と括弧（rp）を除去し、底字のみ残す
            element.select("rt").remove();
            element.select("rp").remove();
            element.select("rb").unwrap();
        }
        return element.text();
    }

    public String getText_bak() {
        Element element = doc.getElementById(id);
        element.getElementsByTag("rb").remove();
        element.getElementsByTag("rp").remove();
        return element.text();
    }

    public String getSimpleText() {
        Element element = doc.getElementById(id);
        stringBuilder = new StringBuilder(100);
        fin = false;
        imgSrc = "";
        while (!fin) {
            element.traverse(new NodeVisitor() {
                public void head(Node node, int depth) {
                    if (fin || suppress) {
                        //
                    } else if (node instanceof TextNode) {
                        if (!((TextNode) node).text().trim().isEmpty()) {
                            if (stringBuilder.length() > 0) stringBuilder.append(" ");
                            stringBuilder.append(((TextNode) node).text().trim());
                        }
                    } else if (node instanceof Element) {
                        if (((Element) node).tagName().equals("img")) {
                            imgSrc = node.attr("src");
                        }
                        String tmpid = node.attr("id");
                        if (!tmpid.isEmpty() && !tmpid.equals(id)) {
                            fin = true;
                        }
                        if (((Element) node).tagName().equalsIgnoreCase("rb") || ((Element) node).tagName().equalsIgnoreCase("rp")) {
                            suppress = true;
                        }
                    }
                }

                public void tail(Node node, int depth) {
                    if (node instanceof Element) {
                        if (((Element) node).tagName().equalsIgnoreCase("rb") || ((Element) node).tagName().equalsIgnoreCase("rp")) {
                            suppress = false;
                        }
                    }
                }
            });
            if (!fin) {
                element = element.nextElementSibling();
                if (element == null) {
                    fin = true;
                }
            }
        }
        return stringBuilder.toString();
    }

    //TODO performance issue
    public List<String> getPartText(List<String> idList) {
        Element element = doc.getElementById(id);
        stringBuilder = new StringBuilder(100);
        List<String> list = new ArrayList<>();
        final java.util.Set<String> idSet = new java.util.HashSet<>(idList);
        fin = false;
        imgSrc = "";
        while (!fin) {
            element.traverse(new NodeVisitor() {
                public void head(Node node, int depth) {
                    if (fin || suppress) {
                        //
                    } else if (node instanceof TextNode) {
                        if (!((TextNode) node).text().trim().isEmpty()) {
                            if (stringBuilder.length() > 0) stringBuilder.append(" ");
                            stringBuilder.append(((TextNode) node).text().trim());
                        }
                    } else if (node instanceof Element) {
                        if (((Element) node).tagName().equals("img")) {
                            imgSrc = node.attr("src");
                        }
                        String tmpid = node.attr("id");
                        if (!tmpid.isEmpty() && !tmpid.equals(id)) {
                            if (!idSet.contains(tmpid)) {
                                fin = true;
                            } else {
                                list.add(stringBuilder.toString());
                                stringBuilder = new StringBuilder(100);
                            }
                        }
                        if (((Element) node).tagName().equalsIgnoreCase("rb") || ((Element) node).tagName().equalsIgnoreCase("rp")) {
                            suppress = true;
                        }
                    }
                }

                public void tail(Node node, int depth) {
                    if (node instanceof Element) {
                        if (((Element) node).tagName().equalsIgnoreCase("rb") || ((Element) node).tagName().equalsIgnoreCase("rp")) {
                            suppress = false;
                        }
                    }
                }
            });
            if (!fin) {
                element = element.nextElementSibling();
                if (element == null) {
                    fin = true;
                }
            }
        }
        list.add(stringBuilder.toString());
        return list;
    }

    /**
     * Retrieve img src from specified id range
     * img src available after call getText() method
     *
     * @return string result
     */
    public String getImgSrc() {
        return imgSrc;
    }

    public String getImg() {
        Element element = doc.getElementsByTag("img").first();
        if (element == null) {
            return null;
        }
        return element.attr("src");
    }

    @Override
    public boolean hasText() {
        final Element element = doc.getElementById(id);
        if (element == null || element.text() == null) {
            return false;
        } else {
            return true;
        }
    }

    public String getId() {
        // TODO 20120214 (jharty): Consider keeping the composite reference as
        // the ID since these IDs are only truly unique in the context of the
        // filename...
        return id;
    }

    /**
     * 直前のスニペットと同じブロック（同じ段落など）内のインライン要素なら true。
     * 元HTMLで句読点ごとにspanが分割されていても、段落内なら改行させないために使う。
     */
    @Override
    public boolean continuesLineFrom(Snippet previous) {
        if (!(previous instanceof DaisySnippet)) {
            return false;
        }
        DaisySnippet prev = (DaisySnippet) previous;
        if (doc == null || prev.doc != doc) {
            return false;
        }
        Element currentElement = doc.getElementById(id);
        Element previousElement = prev.doc.getElementById(prev.id);
        if (currentElement == null || previousElement == null
                || currentElement == previousElement) {
            return false;
        }
        Element currentBlock = findBlockContainer(currentElement);
        Element previousBlock = findBlockContainer(previousElement);
        if (currentBlock == null || currentBlock != previousBlock) {
            return false;
        }
        return !hasLineBreakBetween(previousElement, currentElement);
    }

    /**
     * 同じXHTML内でブロック境界をまたぐ場合、元の段落先頭の全角空白や
     * 空段落（<p><br/></p>など）を表示用の改行・空白として復元する。
     */
    @Override
    public String getDisplayPrefix(Snippet previous) {
        Element currentElement = doc != null ? doc.getElementById(id) : null;
        if (currentElement == null) {
            return super.getDisplayPrefix(previous);
        }
        Element currentBlock = findBlockContainer(currentElement);
        if (currentBlock == null) {
            return super.getDisplayPrefix(previous);
        }
        if (previous instanceof DaisySnippet) {
            DaisySnippet prev = (DaisySnippet) previous;
            if (prev.doc == doc) {
                Element previousElement = prev.doc.getElementById(prev.id);
                if (previousElement != null) {
                    Element previousBlock = findBlockContainer(previousElement);
                    if (previousBlock == currentBlock) {
                        return hasLineBreakBetween(previousElement, currentElement)
                                ? "\n" : "";
                    }
                    if (previousBlock != null) {
                        return "\n" + blankBlocksBetween(previousBlock, currentBlock)
                                + leadingBlockWhitespace(currentBlock);
                    }
                }
            }
        }
        return super.getDisplayPrefix(previous) + leadingBlockWhitespace(currentBlock);
    }

    private boolean hasLineBreakBetween(Element previousElement, Element currentElement) {
        if (previousElement.parent() != currentElement.parent()) {
            return false;
        }
        for (Node node = previousElement.nextSibling(); node != null
                && node != currentElement; node = node.nextSibling()) {
            if (node instanceof Element
                    && "br".equalsIgnoreCase(((Element) node).tagName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 直前・現在のブロック間に、テキストも画像も持たない空段落があれば
     * その数だけ改行を返す。
     */
    private String blankBlocksBetween(Element previousBlock, Element currentBlock) {
        if (previousBlock.parent() != currentBlock.parent()) {
            return "";
        }
        StringBuilder newlines = new StringBuilder();
        for (Node node = previousBlock.nextSibling(); node != null
                && node != currentBlock; node = node.nextSibling()) {
            if (node instanceof Element) {
                Element element = (Element) node;
                if (isBlockElement(element.tagName())
                        && element.select("img").isEmpty()
                        && element.text().trim().isEmpty()) {
                    newlines.append('\n');
                }
            }
        }
        return newlines.toString();
    }

    /**
     * 段落先頭にある全角空白などの可視空白を返す。
     * ソース整形用のASCII空白・改行は表示に含めない。
     */
    private String leadingBlockWhitespace(Element block) {
        StringBuilder whitespace = new StringBuilder();
        for (Node node : block.childNodes()) {
            if (!(node instanceof TextNode)) {
                break;
            }
            String text = ((TextNode) node).getWholeText();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                    continue;
                }
                if (Character.isSpaceChar(c)) {
                    whitespace.append(c);
                } else {
                    return whitespace.toString();
                }
            }
        }
        return whitespace.toString();
    }

    private Element findBlockContainer(Element element) {
        Element current = element;
        while (current != null) {
            if (isBlockElement(current.tagName())) {
                return current;
            }
            current = current.parent();
        }
        return null;
    }

    private static boolean isBlockElement(String tagName) {
        switch (tagName.toLowerCase(Locale.ROOT)) {
            case "p":
            case "div":
            case "h1":
            case "h2":
            case "h3":
            case "h4":
            case "h5":
            case "h6":
            case "li":
            case "blockquote":
            case "pre":
            case "section":
            case "article":
            case "header":
            case "footer":
            case "table":
            case "tr":
            case "td":
            case "th":
            case "body":
                return true;
            default:
                return false;
        }
    }

    /**
     * 参照要素（およびその祖先）に付与された epub:type を返す。
     * EPUB3 のスキッパブル構造（pagebreak, note, sidebar など）の判定に使う。
     *
     * @return epub:type の値。見つからなければ null。
     */
    public String getEpubType() {
        Element element = doc.getElementById(id);
        Element current = element;
        while (current != null) {
            String type = current.attr("epub:type");
            if (type != null && !type.isEmpty()) {
                return type;
            }
            current = current.parent();
        }
        return null;
    }

}
