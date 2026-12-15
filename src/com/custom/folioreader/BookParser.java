package com.custom.folioreader;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class BookParser {

    public static JSONObject parseBook(File file, String displayName) throws Exception {
        String lower = displayName.toLowerCase();
        JSONObject book;
        if (lower.endsWith(".epub")) {
            book = parseEpub(file, displayName);
        } else if (lower.endsWith(".fb2.zip")) {
            book = parseFb2Zip(file, displayName);
        } else if (lower.endsWith(".fb2")) {
            book = parseFb2Bytes(readFile(file), displayName);
        } else {
            book = parsePlainText(readFile(file), displayName);
        }
        ensureCoverChapter(book, file, displayName);
        return book;
    }

    private static void ensureCoverChapter(JSONObject book, File file, String displayName) {
        try {
            JSONArray chapters = book.optJSONArray("chapters");
            if (chapters == null) return;

            JSONObject coverCh = new JSONObject();
            coverCh.put("title", "Обложка");
            coverCh.put("isCover", true);
            coverCh.put("html", "");

            // If chapter 0 is already an image-only cover page, replace it with our clean full-screen cover
            if (chapters.length() > 0) {
                JSONObject ch0 = chapters.optJSONObject(0);
                if (ch0 != null && "Обложка".equals(ch0.optString("title"))) {
                    chapters.put(0, coverCh);
                    return;
                }
            }

            JSONArray updated = new JSONArray();
            updated.put(coverCh);
            for (int i = 0; i < chapters.length(); i++) {
                updated.put(chapters.get(i));
            }
            book.put("chapters", updated);
        } catch (Exception ignored) {}
    }

    private static byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static byte[] readFile(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            return readAll(fis);
        }
    }

    private static String decodeSmart(byte[] bytes) {
        try {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (Exception e) {
            try {
                return new String(bytes, Charset.forName("windows-1251"));
            } catch (Exception ex) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        }
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static JSONObject parsePlainText(byte[] bytes, String displayName) throws Exception {
        String text = decodeSmart(bytes);
        String[] paras = text.split("\\r?\\n\\s*\\r?\\n");
        StringBuilder html = new StringBuilder();
        for (String p : paras) {
            String trimmed = p.trim();
            if (trimmed.isEmpty()) continue;
            html.append("<p>").append(escapeHtml(trimmed).replace("\n", "<br>")).append("</p>");
        }
        JSONObject ch = new JSONObject();
        ch.put("title", displayName);
        ch.put("html", html.toString());
        JSONArray chapters = new JSONArray();
        chapters.put(ch);

        JSONObject out = new JSONObject();
        out.put("title", displayName.replaceFirst("\\.[^.]+$", ""));
        out.put("chapters", chapters);
        return out;
    }

    private static JSONObject parseFb2Zip(File file, String displayName) throws Exception {
        try (ZipFile zf = new ZipFile(file)) {
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory() && ze.getName().toLowerCase().endsWith(".fb2")) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        return parseFb2Bytes(readAll(is), displayName);
                    }
                }
            }
        }
        throw new IllegalArgumentException("В архиве не найден файл .fb2");
    }

    private static JSONObject parseFb2Bytes(byte[] bytes, String displayName) throws Exception {
        String xml = decodeSmart(bytes);
        String title = displayName.replaceFirst("\\.fb2(\\.zip)?$", "");
        Matcher mt = Pattern.compile("<book-title[^>]*>(.*?)</book-title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
        if (mt.find()) {
            String t = mt.group(1).replaceAll("<[^>]+>", "").trim();
            if (!t.isEmpty()) title = t;
        }

        // Extract body
        Matcher mb = Pattern.compile("<body[^>]*>(.*?)</body>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
        String body = mb.find() ? mb.group(1) : xml;

        // Convert FB2 tags to clean HTML
        String html = body
                .replaceAll("(?is)<title[^>]*>(.*?)</title>", "<h2>$1</h2>")
                .replaceAll("(?is)<subtitle[^>]*>(.*?)</subtitle>", "<h3>$1</h3>")
                .replaceAll("(?is)<emphasis[^>]*>(.*?)</emphasis>", "<em>$1</em>")
                .replaceAll("(?is)<empty-line\\s*/>", "<br>")
                .replaceAll("(?is)<section[^>]*>", "<div class='fb-sec'>")
                .replaceAll("(?is)</section>", "</div>");

        JSONArray chapters = new JSONArray();
        JSONObject ch = new JSONObject();
        ch.put("title", title);
        ch.put("html", html);
        chapters.put(ch);

        JSONObject out = new JSONObject();
        out.put("title", title);
        out.put("chapters", chapters);
        return out;
    }

    private static JSONObject parseEpub(File file, String displayName) throws Exception {
        try (ZipFile zf = new ZipFile(file)) {
            // 1. Find OPF path from META-INF/container.xml
            String opfPath = null;
            ZipEntry contEntry = zf.getEntry("META-INF/container.xml");
            if (contEntry != null) {
                String cont = new String(readAll(zf.getInputStream(contEntry)), StandardCharsets.UTF_8);
                Matcher m = Pattern.compile("full-path=[\"']([^\"']+)[\"']").matcher(cont);
                if (m.find()) opfPath = m.group(1);
            }
            if (opfPath == null) {
                java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (ze.getName().toLowerCase().endsWith(".opf")) {
                        opfPath = ze.getName();
                        break;
                    }
                }
            }
            if (opfPath == null) throw new IllegalArgumentException("Не найден OPF внутри EPUB");

            String baseDir = "";
            int slash = opfPath.lastIndexOf('/');
            if (slash >= 0) baseDir = opfPath.substring(0, slash + 1);

            String opf = new String(readAll(zf.getInputStream(zf.getEntry(opfPath))), StandardCharsets.UTF_8);

            // Title (supports <dc:title> and <title>)
            String title = displayName.replaceFirst("\\.epub$", "");
            Matcher mt = Pattern.compile("<(?:dc:)?title[^>]*>(.*?)</(?:dc:)?title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(opf);
            if (mt.find()) {
                String t = mt.group(1).replaceAll("<[^>]+>", "")
                        .replace("&amp;", "&").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").trim();
                if (!t.isEmpty()) title = t;
            }

            // Manifest id -> href
            Map<String, String> idToHref = new HashMap<>();
            Matcher mm = Pattern.compile("<item\\s+[^>]+>", Pattern.CASE_INSENSITIVE).matcher(opf);
            while (mm.find()) {
                String tag = mm.group(0);
                Matcher mid = Pattern.compile("id=[\"']([^\"']+)[\"']").matcher(tag);
                Matcher mhref = Pattern.compile("href=[\"']([^\"']+)[\"']").matcher(tag);
                if (mid.find() && mhref.find()) {
                    idToHref.put(mid.group(1), mhref.group(1));
                }
            }

            // Spine order
            List<String> spineHrefs = new ArrayList<>();
            Matcher ms = Pattern.compile("<itemref\\s+[^>]*idref=[\"']([^\"']+)[\"'][^>]*>", Pattern.CASE_INSENSITIVE).matcher(opf);
            while (ms.find()) {
                String href = idToHref.get(ms.group(1));
                if (href != null) spineHrefs.add(href);
            }

            JSONArray chapters = new JSONArray();
            int chIdx = 1;
            for (String href : spineHrefs) {
                String fullPath = baseDir + href;
                ZipEntry ze = zf.getEntry(fullPath);
                if (ze == null) ze = zf.getEntry(href);
                if (ze == null) continue;
                String raw = decodeSmart(readAll(zf.getInputStream(ze)));

                // Extract body content
                Matcher mb = Pattern.compile("<body[^>]*>(.*?)</body>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(raw);
                String body = mb.find() ? mb.group(1) : raw;
                body = body.replaceAll("(?is)<script[^>]*>.*?</script>", "")
                           .replaceAll("(?is)<style[^>]*>.*?</style>", "");

                // Inline images (<= 1.5MB) as base64 data URIs
                String chDir = "";
                int cs = fullPath.lastIndexOf('/');
                if (cs >= 0) chDir = fullPath.substring(0, cs + 1);
                body = inlineEpubImages(zf, chDir, body);

                // Skip completely empty / &nbsp; / SVG-only spacer spine pages
                String plainCheck = body.replaceAll("<[^>]+>", "")
                        .replaceAll("&nbsp;|&#160;|&#x[aA]0;|\\u00A0|\\uFEFF", "")
                        .replaceAll("\\s+", "").trim();
                boolean hasImg = body.contains("data:image/");
                if (plainCheck.isEmpty() && !hasImg) continue;

                // Extract chapter title if present
                String chTitle = (!hasImg || !plainCheck.isEmpty()) ? ("Глава " + chIdx) : "Обложка";
                Matcher mh = Pattern.compile("<h[1-3][^>]*>(.*?)</h[1-3]>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(body);
                if (mh.find()) {
                    String ht = mh.group(1).replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
                    if (!ht.isEmpty() && ht.length() <= 60) chTitle = ht;
                }

                JSONObject ch = new JSONObject();
                ch.put("title", chTitle);
                ch.put("html", body);
                chapters.put(ch);
                chIdx++;
            }

            JSONObject out = new JSONObject();
            out.put("title", title);
            out.put("chapters", chapters);
            return out;
        }
    }

    /** Extracts real embedded cover image bytes from EPUB or FB2/FB2.ZIP, or returns null if none. */
    public static byte[] extractCoverBytes(File file, String fileName) {
        String lower = fileName.toLowerCase();
        try {
            if (lower.endsWith(".epub")) {
                try (ZipFile zf = new ZipFile(file)) {
                    String opfPath = null;
                    ZipEntry contEntry = zf.getEntry("META-INF/container.xml");
                    if (contEntry != null) {
                        String cont = new String(readAll(zf.getInputStream(contEntry)), StandardCharsets.UTF_8);
                        Matcher m = Pattern.compile("full-path=[\"']([^\"']+)[\"']").matcher(cont);
                        if (m.find()) opfPath = m.group(1);
                    }
                    if (opfPath == null) return null;
                    String baseDir = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";
                    String opf = new String(readAll(zf.getInputStream(zf.getEntry(opfPath))), StandardCharsets.UTF_8);

                    String coverId = null;
                    Matcher mc = Pattern.compile("<meta[^>]*name=[\"']cover[\"'][^>]*content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(opf);
                    if (mc.find()) coverId = mc.group(1);
                    if (coverId == null) {
                        Matcher mc2 = Pattern.compile("<meta[^>]*content=[\"']([^\"']+)[\"'][^>]*name=[\"']cover[\"']", Pattern.CASE_INSENSITIVE).matcher(opf);
                        if (mc2.find()) coverId = mc2.group(1);
                    }

                    String coverHref = null;
                    Matcher mm = Pattern.compile("<item\\s+[^>]+>", Pattern.CASE_INSENSITIVE).matcher(opf);
                    while (mm.find()) {
                        String tag = mm.group(0);
                        Matcher mid = Pattern.compile("id=[\"']([^\"']+)[\"']").matcher(tag);
                        Matcher mhref = Pattern.compile("href=[\"']([^\"']+)[\"']").matcher(tag);
                        if (!mid.find() || !mhref.find()) continue;
                        String id = mid.group(1), href = mhref.group(1);
                        String hl = href.toLowerCase();
                        boolean isImg = hl.endsWith(".jpg") || hl.endsWith(".jpeg") || hl.endsWith(".png") || hl.endsWith(".webp");
                        if (!isImg) continue;
                        if (coverId != null && coverId.equals(id)) { coverHref = href; break; }
                        if (tag.toLowerCase().contains("cover-image")) { coverHref = href; break; }
                        if (coverHref == null && (id.toLowerCase().contains("cover") || hl.contains("cover"))) {
                            coverHref = href;
                        }
                    }
                    if (coverHref != null) {
                        ZipEntry ze = zf.getEntry(baseDir + coverHref);
                        if (ze == null) ze = zf.getEntry(coverHref);
                        if (ze != null) return readAll(zf.getInputStream(ze));
                    }
                }
            } else if (lower.endsWith(".fb2") || lower.endsWith(".fb2.zip")) {
                byte[] rawBytes;
                if (lower.endsWith(".fb2.zip")) {
                    rawBytes = null;
                    try (ZipFile zf = new ZipFile(file)) {
                        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry ze = en.nextElement();
                            if (!ze.isDirectory() && ze.getName().toLowerCase().endsWith(".fb2")) {
                                rawBytes = readAll(zf.getInputStream(ze));
                                break;
                            }
                        }
                    }
                } else {
                    rawBytes = readFile(file);
                }
                if (rawBytes != null) {
                    String xml = decodeSmart(rawBytes);
                    Matcher mcp = Pattern.compile("<coverpage[^>]*>.*?href=[\"']#?([^\"']+)[\"']", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
                    if (mcp.find()) {
                        String binId = Pattern.quote(mcp.group(1));
                        Matcher mb = Pattern.compile("<binary[^>]*id=[\"']" + binId + "[\"'][^>]*>(.*?)</binary>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
                        if (mb.find()) {
                            return Base64.decode(mb.group(1).replaceAll("\\s+", ""), Base64.DEFAULT);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Fast metadata title extraction for EPUB and FB2/FB2.ZIP. Returns null if no metadata title found. */
    public static String extractTitle(File file, String fileName) {
        if (file == null || !file.exists()) return null;
        String lower = fileName != null ? fileName.toLowerCase() : file.getName().toLowerCase();
        try {
            if (lower.endsWith(".epub")) {
                try (ZipFile zf = new ZipFile(file)) {
                    String opfPath = null;
                    ZipEntry contEntry = zf.getEntry("META-INF/container.xml");
                    if (contEntry != null) {
                        String cont = new String(readAll(zf.getInputStream(contEntry)), StandardCharsets.UTF_8);
                        Matcher m = Pattern.compile("full-path=[\"']([^\"']+)[\"']").matcher(cont);
                        if (m.find()) opfPath = m.group(1);
                    }
                    if (opfPath == null) {
                        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry ze = en.nextElement();
                            if (ze.getName().toLowerCase().endsWith(".opf")) { opfPath = ze.getName(); break; }
                        }
                    }
                    if (opfPath != null) {
                        ZipEntry opfEntry = zf.getEntry(opfPath);
                        if (opfEntry != null) {
                            String opf = new String(readAll(zf.getInputStream(opfEntry)), StandardCharsets.UTF_8);
                            Matcher mt = Pattern.compile("<(?:[a-zA-Z0-9_-]+:)?title[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(opf);
                            if (mt.find()) {
                                String t = cleanXmlText(mt.group(1));
                                if (!t.isEmpty() && !t.matches("\\d+")) return t;
                            }
                        }
                    }
                    // Fallback 1: check toc.ncx <docTitle><text>...</text></docTitle>
                    java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry ze = en.nextElement();
                        if (!ze.isDirectory() && ze.getName().toLowerCase().endsWith(".ncx")) {
                            String ncx = new String(readAll(zf.getInputStream(ze)), StandardCharsets.UTF_8);
                            Matcher mn = Pattern.compile("<docTitle[^>]*>.*?<text[^>]*>(.*?)</text>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(ncx);
                            if (mn.find()) {
                                String t = cleanXmlText(mn.group(1));
                                if (!t.isEmpty() && !t.matches("\\d+")) return t;
                            }
                            break;
                        }
                    }
                    // Fallback 2: check first XHTML/HTML entry for <h1>/<h2>
                    java.util.Enumeration<? extends ZipEntry> en2 = zf.entries();
                    while (en2.hasMoreElements()) {
                        ZipEntry ze = en2.nextElement();
                        String n = ze.getName().toLowerCase();
                        if (!ze.isDirectory() && (n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm"))) {
                            String html = decodeSmart(readAll(zf.getInputStream(ze)));
                            Matcher mh = Pattern.compile("<h[12][^>]*>(.*?)</h[12]>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(html);
                            if (mh.find()) {
                                String t = cleanXmlText(mh.group(1));
                                if (t.length() >= 2 && t.length() <= 120 && !t.matches("\\d+")) return t;
                            }
                        }
                    }
                }
            } else if (lower.endsWith(".fb2") || lower.endsWith(".fb2.zip")) {
                byte[] rawBytes = null;
                if (lower.endsWith(".fb2.zip")) {
                    try (ZipFile zf = new ZipFile(file)) {
                        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry ze = en.nextElement();
                            if (!ze.isDirectory() && ze.getName().toLowerCase().endsWith(".fb2")) {
                                rawBytes = readAll(zf.getInputStream(ze));
                                break;
                            }
                        }
                    }
                } else {
                    rawBytes = readFile(file);
                }
                if (rawBytes != null) {
                    String xml = decodeSmart(rawBytes);
                    Matcher mt = Pattern.compile("<book-title[^>]*>(.*?)</book-title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
                    if (mt.find()) {
                        String t = cleanXmlText(mt.group(1));
                        if (!t.isEmpty() && !t.matches("\\d+")) return t;
                    }
                }
            } else if (lower.endsWith(".pdf")) {
                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] head = new byte[Math.min(65536, (int) Math.min(file.length(), 65536))];
                    int n = fis.read(head);
                    if (n > 0) {
                        String s = new String(head, 0, n, StandardCharsets.ISO_8859_1);
                        Matcher mp = Pattern.compile("/Title\\s*\\(([^()]{2,100})\\)").matcher(s);
                        if (mp.find()) {
                            String t = mp.group(1).trim();
                            if (!t.isEmpty() && !t.matches("\\d+") && t.matches("[\\p{L}\\p{N}\\p{P}\\p{Z}]+")) return t;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String cleanXmlText(String s) {
        if (s == null) return "";
        return s.replaceAll("<!\\[CDATA\\[(.*?)\\]\\]>", "$1")
                .replaceAll("<[^>]+>", "")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static String inlineEpubImages(ZipFile zf, String chDir, String html) {
        Matcher m = Pattern.compile("<img([^>]+)src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String before = m.group(1);
            String src = m.group(2);
            String replacement = m.group(0);
            if (!src.startsWith("data:") && !src.startsWith("http")) {
                try {
                    String resolved = normalizePath(chDir + src);
                    ZipEntry ze = zf.getEntry(resolved);
                    if (ze != null && ze.getSize() < 600 * 1024) {
                        byte[] imgBytes = readAll(zf.getInputStream(ze));
                        String mime = src.toLowerCase().endsWith(".png") ? "image/png" : "image/jpeg";
                        String b64 = Base64.encodeToString(imgBytes, Base64.NO_WRAP);
                        replacement = "<img" + before + "src=\"data:" + mime + ";base64," + b64 + "\"";
                    }
                } catch (Exception ignored) {}
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String normalizePath(String p) {
        String[] parts = p.split("/");
        List<String> stack = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
            } else {
                stack.add(part);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stack.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(stack.get(i));
        }
        return sb.toString();
    }
}
