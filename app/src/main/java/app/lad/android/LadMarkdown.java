package app.lad.android;

import android.text.Html;
import android.text.TextUtils;

final class LadMarkdown {
    static CharSequence render(String source) {
        StringBuilder html = new StringBuilder();
        boolean code = false;
        for (String line : source.split("\\R", -1)) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("\u0060\u0060\u0060") || trimmed.startsWith("~~~")) {
                code = !code;
                html.append(code ? "<br><tt>" : "</tt><br>");
                continue;
            }
            if (code) {
                html.append(TextUtils.htmlEncode(line).replace(" ", "&nbsp;")).append("<br>");
                continue;
            }
            if (trimmed.matches("([-*_])(?:\\s*\\1){2,}")) {
                html.append("<br>────────<br>");
                continue;
            }
            if (trimmed.contains("|") && trimmed.matches("[| :\\-]+")) continue;
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                String cells = trimmed.substring(1, trimmed.length() - 1);
                html.append(inline(cells).replaceAll("\\s*\\|\\s*", " &nbsp;│&nbsp; ")).append("<br>");
                continue;
            }
            if (trimmed.matches("#{1,6}\\s+.+")) {
                html.append("<big><b>").append(inline(trimmed.replaceFirst("^#+\\s+", ""))).append("</b></big><br>");
            } else if (trimmed.startsWith(">")) {
                html.append("<blockquote>").append(inline(trimmed.substring(1).stripLeading())).append("</blockquote>");
            } else {
                html.append(inline(trimmed.replaceFirst("^[*+-]\\s+", "• "))).append("<br>");
            }
        }
        if (code) html.append("</tt>");
        var display = Html.fromHtml(html.toString(), Html.FROM_HTML_MODE_COMPACT);
        int end = display.length();
        while (end > 0 && Character.isWhitespace(display.charAt(end - 1))) end--;
        return display.subSequence(0, end);
    }

    private static String inline(String text) {
        return TextUtils.htmlEncode(text)
            .replaceAll("(?i)&lt;(/?)(b|strong|em|i|u|ins|s|del|div|p|ul|ol|li|h[1-6]|br)(?:\\s+[^&]*)?&gt;", "<$1$2>")
            .replace("<ins>", "<u>").replace("</ins>", "</u>")
            .replaceAll("&lt;div\\s+.*?&gt;", "<div>")
            .replaceAll("\\*\\*([^*]+)\\*\\*|__([^_]+)__", "<b>$1$2</b>")
            .replaceAll("(?<!\\*)\\*([^*]+)\\*(?!\\*)", "<i>$1</i>")
            .replaceAll("~~([^~]+)~~", "<s>$1</s>")
            .replaceAll("\u0060([^\u0060]+)\u0060", "<tt>$1</tt>");
    }
}
