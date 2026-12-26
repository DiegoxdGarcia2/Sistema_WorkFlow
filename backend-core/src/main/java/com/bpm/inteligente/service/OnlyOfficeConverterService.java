package com.bpm.inteligente.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Conversor bidireccional entre HTML/Markdown (TipTap / Notas / Agente IA) y OOXML (.docx)
 * mediante Apache POI y Jsoup, garantizando continuidad entre ONLYOFFICE y el fallback TipTap.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnlyOfficeConverterService {

    private final HtmlSanitizerService htmlSanitizer;

    public byte[] htmlToDocxBytes(String title, String rawHtml) {
        String safeHtml = htmlSanitizer != null ? htmlSanitizer.sanitizeRichHtml(rawHtml) : (rawHtml != null ? rawHtml : "");
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (title != null && !title.isBlank()) {
                XWPFParagraph titleP = doc.createParagraph();
                XWPFRun titleRun = titleP.createRun();
                titleRun.setBold(true);
                titleRun.setFontSize(16);
                titleRun.setText(title.trim());
            }

            if (safeHtml.isBlank()) {
                doc.createParagraph().createRun().setText("");
            } else {
                Document jsoupDoc = Jsoup.parseBodyFragment(safeHtml);
                for (Element el : jsoupDoc.body().children()) {
                    appendElementToDocx(doc, el);
                }
                if (doc.getParagraphs().isEmpty() && doc.getTables().isEmpty()) {
                    String plain = jsoupDoc.body().text();
                    doc.createParagraph().createRun().setText(plain);
                }
            }
            doc.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Error convirtiendo HTML a Word (.docx): " + e.getMessage(), e);
        }
    }

    public byte[] markdownToDocxBytes(String title, String markdown) {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (title != null && !title.isBlank()) {
                XWPFParagraph p = doc.createParagraph();
                XWPFRun r = p.createRun();
                r.setBold(true);
                r.setFontSize(15);
                r.setText(title.trim());
            }
            if (markdown == null || markdown.isBlank()) {
                doc.createParagraph().createRun().setText("");
            } else {
                String[] lines = markdown.replace("\r\n", "\n").split("\n");
                for (String rawLine : lines) {
                    String line = rawLine.trim();
                    if (line.isEmpty()) {
                        doc.createParagraph();
                        continue;
                    }
                    XWPFParagraph p = doc.createParagraph();
                    XWPFRun run = p.createRun();
                    if (line.startsWith("### ")) {
                        run.setBold(true);
                        run.setFontSize(12);
                        run.setText(line.substring(4));
                    } else if (line.startsWith("## ")) {
                        run.setBold(true);
                        run.setFontSize(13);
                        run.setText(line.substring(3));
                    } else if (line.startsWith("# ")) {
                        run.setBold(true);
                        run.setFontSize(15);
                        run.setText(line.substring(2));
                    } else if (line.startsWith("- ") || line.startsWith("* ")) {
                        run.setText("• " + line.substring(2).replace("**", ""));
                    } else {
                        run.setText(line.replace("**", ""));
                    }
                }
            }
            doc.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Error convirtiendo Markdown a Word (.docx): " + e.getMessage(), e);
        }
    }

    public String docxBytesToSanitizedHtml(byte[] docxBytes) {
        if (docxBytes == null || docxBytes.length == 0) {
            return "";
        }
        StringBuilder html = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            for (IBodyElement bodyEl : doc.getBodyElements()) {
                if (bodyEl instanceof XWPFParagraph p) {
                    String text = p.getText();
                    if (text == null || text.isBlank()) {
                        continue;
                    }
                    String style = p.getStyle();
                    String tag = "p";
                    if (style != null) {
                        String low = style.toLowerCase();
                        if (low.contains("heading1") || low.contains("1")) tag = "h1";
                        else if (low.contains("heading2") || low.contains("2")) tag = "h2";
                        else if (low.contains("heading3") || low.contains("3")) tag = "h3";
                    }
                    html.append("<").append(tag).append(">");
                    List<XWPFRun> runs = p.getRuns();
                    if (runs == null || runs.isEmpty()) {
                        html.append(escapeHtml(text));
                    } else {
                        for (XWPFRun run : runs) {
                            String rt = run.text();
                            if (rt == null || rt.isEmpty()) continue;
                            String escaped = escapeHtml(rt);
                            if (run.isBold()) escaped = "<strong>" + escaped + "</strong>";
                            if (run.isItalic()) escaped = "<em>" + escaped + "</em>";
                            html.append(escaped);
                        }
                    }
                    html.append("</").append(tag).append(">");
                } else if (bodyEl instanceof XWPFTable table) {
                    html.append("<table>");
                    for (XWPFTableRow row : table.getRows()) {
                        html.append("<tr>");
                        for (XWPFTableCell cell : row.getTableCells()) {
                            html.append("<td>").append(escapeHtml(cell.getText())).append("</td>");
                        }
                        html.append("</tr>");
                    }
                    html.append("</table>");
                }
            }
        } catch (Exception e) {
            log.warn("No se pudo extraer HTML de .docx: {}", e.getMessage());
            return "";
        }
        return htmlSanitizer != null ? htmlSanitizer.sanitizeRichHtml(html.toString()) : html.toString();
    }

    private void appendElementToDocx(XWPFDocument doc, Element el) {
        String tag = el.tagName().toLowerCase();
        switch (tag) {
            case "h1", "h2", "h3", "h4" -> {
                XWPFParagraph p = doc.createParagraph();
                XWPFRun r = p.createRun();
                r.setBold(true);
                int size = switch (tag) {
                    case "h1" -> 16;
                    case "h2" -> 14;
                    case "h3" -> 12;
                    default -> 11;
                };
                r.setFontSize(size);
                r.setText(el.text());
            }
            case "ul", "ol" -> {
                int idx = 1;
                for (Element li : el.select("> li")) {
                    XWPFParagraph p = doc.createParagraph();
                    String prefix = "ol".equals(tag) ? (idx++ + ". ") : "• ";
                    XWPFRun pfx = p.createRun();
                    pfx.setText(prefix);
                    appendInlineNodes(p, li.childNodes(), false, false);
                }
            }
            case "table" -> {
                List<Element> rows = el.select("tr");
                if (!rows.isEmpty()) {
                    int cols = rows.stream().mapToInt(r -> r.select("th,td").size()).max().orElse(1);
                    XWPFTable tbl = doc.createTable(rows.size(), Math.max(cols, 1));
                    for (int r = 0; r < rows.size(); r++) {
                        List<Element> cells = rows.get(r).select("th,td");
                        for (int c = 0; c < cells.size(); c++) {
                            tbl.getRow(r).getCell(c).setText(cells.get(c).text());
                        }
                    }
                }
            }
            default -> {
                XWPFParagraph p = doc.createParagraph();
                appendInlineNodes(p, el.childNodes(), false, false);
            }
        }
    }

    private void appendInlineNodes(XWPFParagraph p, List<Node> nodes, boolean bold, boolean italic) {
        for (Node n : nodes) {
            if (n instanceof TextNode tn) {
                String txt = tn.getWholeText();
                if (!txt.isEmpty()) {
                    XWPFRun run = p.createRun();
                    run.setBold(bold);
                    run.setItalic(italic);
                    run.setText(txt);
                }
            } else if (n instanceof Element child) {
                String t = child.tagName().toLowerCase();
                if ("br".equals(t)) {
                    p.createRun().addBreak();
                } else {
                    boolean nextBold = bold || "strong".equals(t) || "b".equals(t);
                    boolean nextItalic = italic || "em".equals(t) || "i".equals(t);
                    appendInlineNodes(p, child.childNodes(), nextBold, nextItalic);
                }
            }
        }
    }

    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
