package org.androiddaisyreader.model;

public abstract class Snippet {

    /**
     * @return the id that points to the contents.
     */
    public abstract String getId();

    /**
     * @return the text contents for this text element.
     */
    public abstract String getText();

    /**
     * Does the element have text?
     * 
     * @return true if the element has a text value, else false. The value may
     *         be empty.
     */
    public abstract boolean hasText();

    /**
     * 直前のスニペットと同じブロック内のインライン要素であり、
     * 表示上は改行せずに連結すべきかを返す。
     *
     * <p>既定では false（別ブロック扱い）とし、HTML上の構造が分かる実装で
     * 同一段落内のspanなどをtrueにする。</p>
     */
    public boolean continuesLineFrom(Snippet previous) {
        return false;
    }

    /**
     * 表示本文へこのスニペットを追加する直前に挿入する文字列を返す。
     * 既定では先頭以外は改行を入れる（従来の表示規則を維持する）。
     */
    public String getDisplayPrefix(Snippet previous) {
        return previous == null ? "" : "\n";
    }

}
