package com.bpm.inteligente.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * Sanitizador estricto de HTML para borradores colaborativos y salidas generadas por IA.
 * Previene Stored XSS eliminando scripts, iframes, event handlers y CSS inseguro.
 */
@Service
public class HtmlSanitizerService {

    private static final Pattern UNSAFE_STYLE = Pattern.compile("(?i)(javascript:|expression\\s*\\(|url\\s*\\(|@import|behavior\\s*:)");

    private static final Safelist RICH_DOC_SAFELIST = Safelist.relaxed()
            .addTags("h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "header", "footer", "hr", "mark", "s", "del")
            .addAttributes(":all", "class", "style")
            .addAttributes("table", "border", "cellpadding", "cellspacing")
            .addAttributes("td", "colspan", "rowspan")
            .addAttributes("th", "colspan", "rowspan")
            .addProtocols("img", "src", "http", "https", "data")
            .addProtocols("a", "href", "http", "https", "mailto");

    public String sanitizeRichHtml(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        String cleaned = Jsoup.clean(rawHtml, "", RICH_DOC_SAFELIST,
                new Document.OutputSettings().prettyPrint(false));
        Document doc = Jsoup.parseBodyFragment(cleaned);
        for (Element el : doc.body().getAllElements()) {
            if (el.hasAttr("style")) {
                String st = el.attr("style");
                if (UNSAFE_STYLE.matcher(st).find()) {
                    el.removeAttr("style");
                }
            }
            if ("img".equalsIgnoreCase(el.tagName()) && el.hasAttr("src")) {
                String src = el.attr("src").trim().toLowerCase();
                if (src.startsWith("data:") && !src.startsWith("data:image/png") && !src.startsWith("data:image/jpeg") && !src.startsWith("data:image/webp")) {
                    el.removeAttr("src");
                }
            }
        }
        return doc.body().html();
    }
}
