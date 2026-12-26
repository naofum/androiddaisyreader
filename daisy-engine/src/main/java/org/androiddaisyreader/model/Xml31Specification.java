package org.androiddaisyreader.model;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.androiddaisyreader.model.XmlUtilities.mapUnsupportedEncoding;
import static org.androiddaisyreader.model.XmlUtilities.obtainEncodingStringFromInputStream;

public class Xml31Specification extends DefaultHandler {
    private List<XmlModel> listModel = new ArrayList<XmlModel>();
    private static final int NUM_LEVELS_AVAILABLE_IN_DAISY202 = 6;
    private Element current;
    private final Deque<TextContainer> containerStack = new ArrayDeque<TextContainer>();

    public Xml31Specification() {
    }

    private enum Element {
        H1, H2, H3, H4, H5, H6, SENT, LEVEL1, LEVEL2, LEVEL3, LEVEL4, LEVEL5, LEVEL6,
        SPAN, CONVERTITLE, DOCTITLE, BODY;

        @Override
        public String toString() {
            return this.name().toLowerCase();
        }
    }

    private static Map<String, Element> elementMap = new HashMap<String, Element>(
            Element.values().length);
    static {
        for (Element e : Element.values()) {
            elementMap.put(e.toString(), e);
        }
    }

    private static Map<Element, Integer> levelMap = new HashMap<Element, Integer>(
            NUM_LEVELS_AVAILABLE_IN_DAISY202);
    static {
        levelMap.put(Element.LEVEL1, 1);
        levelMap.put(Element.LEVEL2, 2);
        levelMap.put(Element.LEVEL3, 3);
        levelMap.put(Element.LEVEL4, 4);
        levelMap.put(Element.LEVEL5, 5);
        levelMap.put(Element.LEVEL6, 6);
        levelMap.put(Element.BODY, 1);
    }

    private static class TextContainer {
        final Element element;
        final XmlModel model;
        final StringBuilder buffer = new StringBuilder();

        TextContainer(Element element, XmlModel model) {
            this.element = element;
            this.model = model;
        }
    }

    @Override
    public void startElement(String uri, String localName, String name, Attributes attributes) {
        current = elementMap.get(ParserUtilities.getName(localName, name));
        if (current == null) {
            return;
        }

        if (!isTextContainer(current)) {
            return;
        }

        String id = getId(attributes);
        // セクション／テキスト断片として参照できるよう、IDを持つ要素を追跡する。
        // IDを持たない span / p / div も開始・終了の対応を保つため積み、
        // テキストは直近のID付きコンテナへ集約する。
        XmlModel model = null;
        if (id != null && !id.isEmpty()) {
            model = new XmlModel();
            model.setId(id);
            Integer level = levelMap.get(current);
            model.setLevel(level != null ? level : 0);
            String smilref = getSmilHref(attributes);
            if (smilref != null) {
                model.setSmilHref(smilref);
            }
        }
        containerStack.push(new TextContainer(current, model));
    }

    private static boolean isTextContainer(Element element) {
        switch (element) {
            case H1:
            case H2:
            case H3:
            case H4:
            case H5:
            case H6:
            case SENT:
            case LEVEL1:
            case LEVEL2:
            case LEVEL3:
            case LEVEL4:
            case LEVEL5:
            case LEVEL6:
            case SPAN:
            case CONVERTITLE:
                return true;
            default:
                return false;
        }
    }

    private String getId(Attributes attributes) {
        return ParserUtilities.getValueForName("id", attributes);
    }

    private String getSmilHref(Attributes attributes) {
        return ParserUtilities.getValueForName("smilref", attributes);
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
        super.characters(ch, start, length);
        for (TextContainer container : containerStack) {
            if (container.model != null) {
                container.buffer.append(ch, start, length);
                break;
            }
        }
    }

    @Override
    public void endElement(String uri, String localName, String name) throws SAXException {
        current = elementMap.get(ParserUtilities.getName(localName, name));
        if (current == null) {
            return;
        }
        if (containerStack.isEmpty() || containerStack.peek().element != current) {
            return;
        }
        TextContainer container = containerStack.pop();
        XmlModel model = container.model;
        if (model != null && model.getId() != null) {
            model.setText(container.buffer.toString());
            listModel.add(model);
        }
    }

    private List<XmlModel> build() {
        return listModel;
    }

    public static List<XmlModel> readFromStream(InputStream contents) throws IOException {
        String encoding = obtainEncodingStringFromInputStream(contents);
        encoding = mapUnsupportedEncoding(encoding);
        return readFromStream(contents, encoding);
    }

    public static List<XmlModel> readFromStream(InputStream contents, String encoding)
            throws IOException {
        Xml31Specification specification = new Xml31Specification();
        try {
            XMLReader saxParser = Smil.getSaxParser();
            saxParser.setContentHandler(specification);
            saxParser.parse(Smil.getInputSource(contents));
        } catch (Exception e) {
            throw new IOException("Couldn't parse the xml file", e);
        } finally {
            try {
                if (contents != null) {
                    contents.close();
                }
            } catch (IOException e) {
                //
            }
        }
        return specification.build();
    }
}
