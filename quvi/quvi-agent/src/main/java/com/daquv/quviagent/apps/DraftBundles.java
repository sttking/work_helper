package com.daquv.quviagent.apps;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/**
 * Makes a Canvas draft's files a bundle an app can run: its inline scripts and handlers move to files, and the host file
 * ({@link #HOST_FILE}) stands at its head unless the page already speaks to its host, and Chart.js and the chart kit unless
 * the page already loads the kit. A draft was written for the Canvas, which ran inline script, answered for the page and put the
 * kit in it; an app is served with {@code script-src 'self'}, speaks to its host itself and holds the kit in its own files.
 *
 * <p>Idempotent: a draft opened from a saved app already holds what this adds, and saving it again adds nothing twice.
 */
final class DraftBundles {

    static final String HOST_FILE = Bundle.KIT_DIR + "/draft-host.js";
    static final String KIT_WORDS_FILE = Bundle.KIT_DIR + "/report-kit-words.js";

    private static final String INDEX = "index.html";
    private static final Pattern HEAD_OPEN_TAG = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_DOCTYPE = Pattern.compile("^\\s*<!doctype\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HANDSHAKE = Pattern.compile("['\"]qp-port['\"]");
    private static final String HOST_TAG = "<script src=\"" + HOST_FILE + "\"></script>";
    // The kit reads its words once, as it loads.
    private static final List<String> CHART_FILES =
            List.of(ReportBundles.CHART_JS_FILE, KIT_WORDS_FILE, ReportBundles.CHART_KIT_FILE);
    private static final String CHART_TAGS = CHART_FILES.stream().map(file -> "<script src=\"" + file + "\"></script>")
            .collect(Collectors.joining("\n"));
    private static final String HANDLERS_TAG = "<script src=\"" + ReportScripts.HANDLERS_FILE + "\"></script>";

    private DraftBundles() {
    }

    /**
     * @param files the bundle's files ({@link AppSaves#asBundle}); not changed
     * @throws AppRejectedException when the draft holds something an app does not run and the move cannot carry
     */
    static Map<String, byte[]> prepare(Map<String, byte[]> files) {
        byte[] entry = files.get(INDEX);
        if (entry == null) {
            return files;
        }
        Map<String, byte[]> out = new LinkedHashMap<>(files);
        out.put(HOST_FILE, kitFile(HOST_FILE));
        ReportScripts.Moved moved = ReportScripts.move(new String(entry, StandardCharsets.UTF_8), files.keySet());
        List<String> leftOut = new ArrayList<>(moved.leftOut());
        files.forEach((path, bytes) -> {
            if (path.endsWith(".js")) {
                String found = ReportScripts.markupHandlerIn(path, new String(bytes, StandardCharsets.UTF_8));
                if (found != null) {
                    leftOut.add(found);
                }
            }
        });
        if (!leftOut.isEmpty()) {
            throw new AppRejectedException("an app runs no inline script outside a file and no event handler written as an "
                    + "attribute, and the draft has what cannot be moved: " + String.join("; ", leftOut)
                    + ". Write it as script in a .js file or in a <script> block");
        }
        String html = moved.html();
        if (moved.handlers() != null) {
            if (files.containsKey(ReportScripts.HANDLERS_FILE)) {
                throw new AppRejectedException("the draft has event handlers written as attributes and already has a file named "
                        + ReportScripts.HANDLERS_FILE + " — rename that file, or add the handlers with addEventListener");
            }
            out.put(ReportScripts.HANDLERS_FILE, moved.handlers().getBytes(StandardCharsets.UTF_8));
            html = atBodyEnd(html, HANDLERS_TAG);
        }
        moved.files().forEach((path, text) -> out.put(path, text.getBytes(StandardCharsets.UTF_8)));
        // Before the host file goes in, so that file still stands first. An app made from a report already loads the kit, where its
        // conversion put it.
        if (!loadedScripts(html).contains(ReportBundles.CHART_KIT_FILE)) {
            html = html.contains(HOST_TAG) ? html.replace(HOST_TAG, HOST_TAG + "\n" + CHART_TAGS)
                    : atHeadStart(html, CHART_TAGS);
        }
        if (html.contains(CHART_TAGS)) {
            CHART_FILES.forEach(file -> out.put(file, kitFile(file)));
        }
        if (speaksToItsHost(html, out)) {
            // An earlier save may have put the host file beside the page's own; the first to speak would take the port again.
            html = html.replace(HOST_TAG + "\n", "").replace(HOST_TAG, "");
        } else if (!html.contains(HOST_TAG)) {
            html = atHeadStart(html, HOST_TAG);
        }
        out.put(INDEX, html.getBytes(StandardCharsets.UTF_8));
        return out;
    }

    // The host takes one port per document, so a page that loads a file of its own that hands one over (an app made from a report:
    // its compatibility layer) gets no second. The Canvas judges an open draft by the same words (canvas-iframe.ts).
    private static boolean speaksToItsHost(String html, Map<String, byte[]> files) {
        return loadedScripts(html).stream()
                .filter(src -> !src.equals(HOST_FILE) && files.containsKey(src))
                .anyMatch(src -> HANDSHAKE.matcher(new String(files.get(src), StandardCharsets.UTF_8)).find());
    }

    private static List<String> loadedScripts(String html) {
        return Jsoup.parse(html).select("script[src]").stream().map(script -> script.attr("src").strip())
                .map(src -> src.startsWith("./") ? src.substring(2) : src).toList();
    }

    // Before every script the draft wrote, so the handshake does not wait for the page to draw.
    private static String atHeadStart(String html, String tag) {
        Matcher head = HEAD_OPEN_TAG.matcher(html);
        if (head.find()) {
            return html.substring(0, head.end()) + "\n" + tag + html.substring(head.end());
        }
        // A page with no head: after the doctype, which must stay first or the page is drawn in quirks mode.
        Matcher doctype = LEADING_DOCTYPE.matcher(html);
        int at = doctype.find() ? doctype.end() : 0;
        return html.substring(0, at) + "\n" + tag + "\n" + html.substring(at);
    }

    private static String atBodyEnd(String html, String tag) {
        int end = html.toLowerCase(Locale.ROOT).lastIndexOf("</body>");
        return end >= 0 ? html.substring(0, end) + tag + "\n" + html.substring(end) : html + "\n" + tag;
    }

    /** The icon the draft names for the app it becomes — {@code <meta name="app-icon" content="…">}; null when it names none. */
    static String iconOf(Map<String, byte[]> files) {
        byte[] entry = files.get(INDEX);
        if (entry == null) {
            return null;
        }
        Element meta = Jsoup.parse(new String(entry, StandardCharsets.UTF_8)).selectFirst("meta[name=app-icon]");
        return meta == null ? null : meta.attr("content").strip();
    }

    private static byte[] kitFile(String file) {
        byte[] shared = AppKit.files().get(file.substring(Bundle.KIT_DIR.length() + 1));
        if (shared == null) {
            throw new IllegalStateException(file + " is not in the product, so a draft cannot be saved as an app");
        }
        return shared;
    }
}
