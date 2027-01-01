package com.daquv.quviweb.apps;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The script with which the console reads the words an app shows and finds some of them there, for the voice, and makes a file of what
 * it shows (the kit's {@code page-files.js}, which the console puts into a draft of the Canvas as well). It is put into an app's pages as they are served, not
 * into the bundle: every app has it, also one saved before it existed, and a bundle's files and hash stay what its maker saved.
 */
@Component
public class PageReader {

    public static final String PATH = "_screen/reader.js";

    private static final Pattern HEAD = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOCTYPE = Pattern.compile("^\\uFEFF?\\s*<!doctype[^>]*>", Pattern.CASE_INSENSITIVE);

    private final byte[] script;

    public PageReader() {
        this.script = (read("apps-reader/reader.js") + "\n" + read("apps-reader/finder.js") + "\n" + pageFiles()).getBytes(StandardCharsets.UTF_8);
    }

    // One function around them, so that what they share is no name of the app's page. The same as pageFilesScript.ts.
    private static String pageFiles() {
        String css = kit("tokens.css") + "\n" + kit("report-actions.css");
        try {
            return "(function () { var quviPageFiles = { css: " + new ObjectMapper().writeValueAsString(css) + ", canvas: false };\n"
                    + kit("page-files.js") + "\n" + kit("page-pdf.js") + "\n" + kit("report-layout.js") + "\n" + kit("report-actions.js") + "\n})();";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String kit(String name) {
        return read("apps/_kit/" + name);
    }

    private static String read(String name) {
        try (InputStream in = new ClassPathResource(name).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(name + " of app pages is not on the classpath", e);
        }
    }

    public Optional<byte[]> file(String path) {
        return PATH.equals(path) ? Optional.of(script) : Optional.empty();
    }

    /**
     * The page with the script ahead of its own, so that no script of the app hears what is asked of this one.
     *
     * @param path the page's path in its bundle
     */
    public byte[] into(byte[] page, String path) {
        // One byte is one character, so a page in any encoding comes out as it went in.
        String html = new String(page, StandardCharsets.ISO_8859_1);
        String up = "../".repeat((int) path.chars().filter(c -> c == '/').count());
        String tag = "<script src=\"" + (up.isEmpty() ? "./" : up) + PATH + "\"></script>";
        int at = 0;
        Matcher head = HEAD.matcher(html);
        Matcher doctype = DOCTYPE.matcher(html);
        if (head.find()) {
            at = head.end();
        } else if (doctype.find()) {
            at = doctype.end();
        }
        return (html.substring(0, at) + tag + html.substring(at)).getBytes(StandardCharsets.ISO_8859_1);
    }
}
