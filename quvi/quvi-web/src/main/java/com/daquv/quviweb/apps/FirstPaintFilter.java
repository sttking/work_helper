package com.daquv.quviweb.apps;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.HtmlUtils;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Writes {@code lang}, {@code data-theme}, a palette's {@code data-palette} and the deployment's {@link Branding} into the shell's response, so the first paint
 * already has them and the browser never repaints (UX-I16). There is no template engine and no inline script — the
 * script policy stays {@code script-src 'self'}.
 *
 * <p>Value order, first match wins: the person's own choice ({@link FirstPaintChoiceSource}), the copy of it this browser
 * keeps ({@link #KEPT_COOKIE}; not on a pre-login screen), then the deployment's language and light.
 */
@Component
public class FirstPaintFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(FirstPaintFilter.class);

    static final Set<String> LANGUAGES = Set.of("en", "ko");
    static final Set<String> THEMES = Set.of("light", "dark", "solarized-light", "solarized-dark", "dracula", "nord");
    // A palette lies on light or dark: data-theme says which of the two, data-palette the palette (theme.ts, tokens.css).
    private static final Set<String> LIGHT = Set.of("light", "solarized-light");
    static final String DEFAULT_THEME = "light";
    // Written by the screen (firstPaint.ts) as "<language>.<theme>". A page a browser opens carries no Authorization header and
    // not the sign-in cookie either (its path is /api), so this is all such a request says about the person.
    static final String KEPT_COOKIE = "quring_first_paint";
    // The copy outlives a sign-out, so here it would show the next person at this browser the last one's choice.
    private static final Set<String> PRE_LOGIN_PATHS = Set.of("/login", "/signup");

    private static final Pattern HTML_TAG = Pattern.compile("<html\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern BAKED_ATTRIBUTES = Pattern
            .compile("\\s(?:lang|data-theme|data-palette)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE = Pattern.compile("<title>[^<]*</title>", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOR = Pattern.compile("#[0-9a-f]{6}");
    private static final Set<String> VALIDATOR_AND_LENGTH = Set.of("content-length", "last-modified", "etag");
    private static final Set<String> CONDITIONAL_HEADERS = Set.of("if-modified-since", "if-none-match");

    private final String deploymentLanguage;
    private final FirstPaintChoiceSource choices;
    private final BrandingSource branding;
    private final ObjectMapper json;

    // Also what a pre-login page and an unreachable agent are drawn in; the agent's own default (quvi.agent.default-language)
    // is a separate setting and a deployment sets the two alike.
    public FirstPaintFilter(@Value("${quvi.web.default-language:ko}") String configured, FirstPaintChoiceSource choices,
                            BrandingSource branding, ObjectMapper json) {
        // A mistyped value must not stop the screen from coming up; it is said once at startup.
        if (LANGUAGES.contains(configured)) {
            this.deploymentLanguage = configured;
        } else {
            log.warn("quvi.web.default-language='{}' is not a known value; using ko (allowed: {})", configured, LANGUAGES);
            this.deploymentLanguage = "ko";
        }
        this.choices = choices;
        this.branding = branding;
        this.json = json.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    }

    /** The shell is what {@code index.html} answers: the root, the file itself and the screen paths that forward to it. */
    static boolean isShellPath(String path) {
        return path.equals("/") || path.equals("/index.html") || path.startsWith("/session/")
                || path.startsWith("/app/") || path.equals("/settings") || path.equals("/servers")
                || path.equals("/audit-log") || path.equals("/custom-context") || path.equals("/apps")
                || path.equals("/apps/market") || path.equals("/new")
                || path.equals("/native") || path.equals("/quvi-bot/secret-card");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !isShellPath(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        BufferedResponse buffered = new BufferedResponse(response);
        chain.doFilter(new WithoutValidators(request), buffered);
        byte[] body = buffered.body();
        String type = buffered.getContentType();
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith("text/html")) {
            FirstPaintChoice choice = chosen(request);
            FirstPaintChoice kept = PRE_LOGIN_PATHS.contains(openedPath(request)) ? FirstPaintChoice.NONE : kept(request);
            Charset charset = buffered.getCharacterEncoding() == null ? StandardCharsets.UTF_8
                    : Charset.forName(buffered.getCharacterEncoding());
            body = bake(brand(new String(body, charset), branding.current()),
                    valueOf(choice.language(), LANGUAGES, valueOf(kept.language(), LANGUAGES, deploymentLanguage)),
                    valueOf(choice.theme(), THEMES, valueOf(kept.theme(), THEMES, DEFAULT_THEME))).getBytes(charset);
            // The page differs per person, so no shared cache may keep it and no stored copy may be revalidated.
            response.setHeader("Cache-Control", "private, no-cache");
            response.setHeader("Vary", "Cookie, Authorization");
        }
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }

    private FirstPaintChoice chosen(HttpServletRequest request) {
        try {
            FirstPaintChoice choice = choices.of(request);
            return choice == null ? FirstPaintChoice.NONE : choice;
        } catch (RuntimeException e) {
            // A source that cannot answer must not take the page down; the deployment's values paint it.
            log.warn("The first-paint choice could not be read; using the deployment's values", e);
            return FirstPaintChoice.NONE;
        }
    }

    // A screen path reaches this filter on its forward, where the request's own URI is already /index.html.
    private static String openedPath(HttpServletRequest request) {
        Object forwardedFrom = request.getAttribute(RequestDispatcher.FORWARD_REQUEST_URI);
        return forwardedFrom == null ? request.getRequestURI() : forwardedFrom.toString();
    }

    private static FirstPaintChoice kept(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (KEPT_COOKIE.equals(cookie.getName())) {
                    String[] parts = cookie.getValue().split("\\.", -1);
                    return parts.length == 2 ? new FirstPaintChoice(parts[0], parts[1]) : FirstPaintChoice.NONE;
                }
            }
        }
        return FirstPaintChoice.NONE;
    }

    private static String valueOf(String chosen, Set<String> known, String fallback) {
        return chosen != null && known.contains(chosen) ? chosen : fallback;
    }

    // The screen reads the meta tag (branding.ts) and the colour sheet the two properties (tokens.css).
    private String brand(String html, Branding b) {
        if (Branding.NONE.equals(b)) {
            return html;
        }
        String meta;
        try {
            meta = "<meta name=\"branding\" content=\"" + HtmlUtils.htmlEscape(json.writeValueAsString(b), "UTF-8") + "\" />";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        String page = html;
        if (b.productName() != null) {
            page = TITLE.matcher(page).replaceFirst(Matcher.quoteReplacement(
                    "<title>" + HtmlUtils.htmlEscape(b.productName(), "UTF-8") + "</title>"));
        }
        if (b.primaryColor() != null && COLOR.matcher(b.primaryColor()).matches()
                && b.onPrimaryColor() != null && COLOR.matcher(b.onPrimaryColor()).matches()) {
            page = page.replaceFirst("(?i)<html\\b", "<html data-brand=\"" + ("#ffffff".equals(b.onPrimaryColor()) ? "deep" : "pale") + "\" style=\"--brand: " + b.primaryColor()
                    + "; --on-brand: " + b.onPrimaryColor() + "\"");
        }
        return page.replaceFirst("(?i)</head>", Matcher.quoteReplacement(meta + "</head>"));
    }

    static String bake(String html, String lang, String theme) {
        Matcher tag = HTML_TAG.matcher(html);
        if (!tag.find()) {
            return html;
        }
        String bare = BAKED_ATTRIBUTES.matcher(tag.group()).replaceAll("");
        String scheme = LIGHT.contains(theme) ? "light" : "dark";
        String baked = bare.substring(0, bare.length() - 1) + " lang=\"" + lang + "\" data-theme=\"" + scheme + "\""
                + (scheme.equals(theme) ? "" : " data-palette=\"" + theme + "\"") + ">";
        return html.substring(0, tag.start()) + baked + html.substring(tag.end());
    }

    /** The static handler answers 304 to a stored copy; this page's values are per person, so it never may. */
    private static final class WithoutValidators extends HttpServletRequestWrapper {

        WithoutValidators(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return CONDITIONAL_HEADERS.contains(name.toLowerCase(Locale.ROOT)) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return CONDITIONAL_HEADERS.contains(name.toLowerCase(Locale.ROOT)) ? Collections.emptyEnumeration()
                    : super.getHeaders(name);
        }

        @Override
        public long getDateHeader(String name) {
            return CONDITIONAL_HEADERS.contains(name.toLowerCase(Locale.ROOT)) ? -1 : super.getDateHeader(name);
        }
    }

    /** Holds the body until the filter has rewritten it; flush and close from the forwarded handler do not commit. */
    private static final class BufferedResponse extends HttpServletResponseWrapper {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private PrintWriter writer;

        BufferedResponse(HttpServletResponse response) {
            super(response);
        }

        byte[] body() {
            if (writer != null) {
                writer.flush();
            }
            return bytes.toByteArray();
        }

        @Override
        public ServletOutputStream getOutputStream() {
            return new ServletOutputStream() {
                @Override
                public void write(int b) {
                    bytes.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    bytes.write(b, off, len);
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setWriteListener(WriteListener listener) {
                    // Writes never block on a memory buffer.
                }
            };
        }

        @Override
        public PrintWriter getWriter() {
            if (writer == null) {
                String encoding = getCharacterEncoding() == null ? StandardCharsets.UTF_8.name() : getCharacterEncoding();
                writer = new PrintWriter(new OutputStreamWriter(bytes, Charset.forName(encoding)));
            }
            return writer;
        }

        @Override
        public void setContentLength(int length) {
            // The length is the rewritten body's, set by the filter.
        }

        @Override
        public void setContentLengthLong(long length) {
            // The length is the rewritten body's, set by the filter.
        }

        // Last-Modified and ETag are the static handler's validators of the file, not of this per-person page.
        private static boolean dropped(String name) {
            return VALIDATOR_AND_LENGTH.contains(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public void setHeader(String name, String value) {
            if (!dropped(name)) {
                super.setHeader(name, value);
            }
        }

        @Override
        public void addHeader(String name, String value) {
            if (!dropped(name)) {
                super.addHeader(name, value);
            }
        }

        @Override
        public void setDateHeader(String name, long date) {
            if (!dropped(name)) {
                super.setDateHeader(name, date);
            }
        }

        @Override
        public void addDateHeader(String name, long date) {
            if (!dropped(name)) {
                super.addDateHeader(name, date);
            }
        }

        @Override
        public void flushBuffer() {
            // Nothing is sent until the filter has the whole page.
        }

        @Override
        public boolean isCommitted() {
            return false;
        }

        @Override
        public void reset() {
            bytes.reset();
            super.reset();
        }

        @Override
        public void resetBuffer() {
            bytes.reset();
        }
    }
}
