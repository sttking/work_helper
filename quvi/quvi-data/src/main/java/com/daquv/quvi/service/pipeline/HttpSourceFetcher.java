package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * HTTP 원천을 쪽마다 불러 받은 본문을 넘긴다. 일시 오류는 실행 안에서 세 번까지 다시 부르고, 부름 사이는 정의의 최소 간격을 지킨다.
 * 쪽 상한에 닿으면 멈추지 않고 실패한다 — 일부만 받아 통째 재적재하면 테이블이 반으로 준다(DP-I8). 2xx 본문 안의 결과 코드는
 * 정의의 응답 규칙이 재시도·빈 조각·쪽 넘김의 끝·실패로 가른다. 정의가 창 속도 제한과 실행의 부름 상한을 두면 그것도 지킨다.
 */
public class HttpSourceFetcher {

    public interface PageSink {
        void page(int page, String body);

        /** DB 원천만 부른다 — 결과가 칸마다 준 type 이다. 조각마다 한 번씩 올 수 있다. */
        default void resultColumns(List<ColumnHeader> columns) {
        }

        /** 응답 규칙이 이 받기를 레코드 없이 끝냈다 — {@code code} 는 규칙이 읽은 값. 받기마다 한 번까지다. */
        default void emptySlice(String code) {
        }
    }

    /** 다시 부르기 전·부름 사이에 기다린다 — 시험은 시계 없이 센다. */
    public interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    static final int ATTEMPTS = 3;

    /** keyIn PATH 가 주소 경로에서 key 로 채우는 자리. */
    static final String KEY_MARK = "${key}";
    /** paging RANGE 가 주소 경로에서 쪽의 첫·끝 레코드 위치(끝 포함)로 채우는 자리. */
    static final String RANGE_START_MARK = "${page.start}";
    static final String RANGE_END_MARK = "${page.end}";
    static final String MASK = "***";

    private final EgressHttpClient http;
    private final ObjectMapper json;
    private final Sleeper sleeper;
    private final int maxPages;
    private final long timeoutMs;
    private final long retryBaseMs;
    private final CallPacer pacer;
    private long minInterval;
    private long decodedMaxBytes = RecordDecoder.DEFAULT_MAX_BYTES;
    private RecordFormat format;
    private int windowCalls;
    private long windowMs;
    private CallBudget budget;

    public HttpSourceFetcher(EgressHttpClient http, ObjectMapper json, Sleeper sleeper, int maxPages, long timeoutMs,
                             long retryBaseMs) {
        this(http, json, sleeper, maxPages, timeoutMs, retryBaseMs, new CallPacer());
    }

    /** @param pacer 같은 원천을 부르는 받기끼리 나눠 쓴다 — 받기마다 새로 주면 나란한 받기가 간격 없이 몰린다 */
    HttpSourceFetcher(EgressHttpClient http, ObjectMapper json, Sleeper sleeper, int maxPages, long timeoutMs,
                      long retryBaseMs, CallPacer pacer) {
        this.http = http;
        this.json = json;
        this.sleeper = sleeper;
        this.maxPages = maxPages;
        this.timeoutMs = timeoutMs;
        this.retryBaseMs = retryBaseMs;
        this.pacer = pacer;
    }

    /** 풀어 낸 응답 하나의 상한 — 배포가 정한다. */
    public HttpSourceFetcher decodedMaxBytes(long bytes) {
        this.decodedMaxBytes = bytes;
        return this;
    }

    /** @return 받은 쪽 수 */
    public int fetch(HttpSource src, String sourceKey, RunVariables vars, PageSink sink) {
        return fetch(src, sourceKey, vars, sink, null);
    }

    /**
     * @param budget 실행의 부름 상한 — 다시 부르기까지 한 번마다 하나를 쓰고, 다 쓰면 {@link CallBudgetReached} 로 멈춘다. 없으면 상한이 없다
     * @return 받은 쪽 수
     */
    int fetch(HttpSource src, String sourceKey, RunVariables vars, PageSink sink, CallBudget budget) {
        this.budget = budget;
        try {
            return pages(src, sourceKey, vars, sink);
        } catch (PipelineRunFailure e) {
            // 실패 사유는 실행 기록과 미리보기에 남는다 — 주소를 옮기는 egress 오류나 key 를 되읊는 원천의 답에서 key 를 가린다(DP-I9).
            String masked = mask(e.getMessage(), sourceKey);
            if (Objects.equals(masked, e.getMessage())) throw e;
            throw new PipelineRunFailure(masked, e.getCause());
        }
    }

    private int pages(HttpSource src, String sourceKey, RunVariables vars, PageSink sink) {
        minInterval = src.minIntervalMs() == null ? 0 : Math.max(0, src.minIntervalMs());
        format = src.format() == null || src.format().plainJson() ? null : src.format();
        boolean windowed = src.windowCalls() != null && src.windowSeconds() != null && src.windowCalls() > 0
                && src.windowSeconds() > 0;
        windowCalls = windowed ? src.windowCalls() : 0;
        windowMs = windowed ? src.windowSeconds() * 1000L : 0;
        Paging paging = src.paging() == null ? new Paging(PagingKind.NONE, null, null, null, null, null, null) : src.paging();
        PagingKind kind = paging.kind() == null ? PagingKind.NONE : paging.kind();
        boolean sendsSize = kind == PagingKind.RANGE || paging.sizeParam() != null && !paging.sizeParam().isBlank();
        int sentSize = paging.size() == null ? 100 : paging.size();
        // 크기 칸을 보내지 않으면 쪽 크기는 원천이 정한다 — 정의가 적은 크기만 믿고, 그것도 없으면 덜 찬 쪽으로 멈추지 않는다
        // (빈 쪽·전체 건수·다음 cursor 없음으로 멈춘다). 모르는 크기를 짐작하면 덜 받고 멈춰 통째 덮어쓰기가 테이블을 그 일부로 바꾼다.
        Integer size = sendsSize ? Integer.valueOf(sentSize) : paging.size();
        long position = paging.start() == null ? (kind == PagingKind.PAGE || kind == PagingKind.RANGE ? 1 : 0) : paging.start();
        String cursor = null;
        long received = 0;
        Long total = null;
        for (int page = 1; ; page++) {
            if (page > maxPages) {
                throw new PipelineRunFailure("쪽 상한(" + maxPages + "쪽)에 닿았습니다 — 일부만 실을 수 없어 실패로 끝냅니다.");
            }
            Map<String, String> query = new LinkedHashMap<>();
            if (src.query() != null) src.query().forEach((k, v) -> query.put(k, vars.fill(v)));
            switch (kind) {
                case PAGE, OFFSET -> {
                    query.put(paging.param(), String.valueOf(position));
                    if (sendsSize) query.put(paging.sizeParam(), String.valueOf(sentSize));
                }
                case CURSOR -> {
                    if (cursor != null) query.put(paging.param(), cursor);
                    if (sendsSize) query.put(paging.sizeParam(), String.valueOf(sentSize));
                }
                case RANGE, NONE -> { }
            }
            Map<String, String> headers = new LinkedHashMap<>();
            if (src.headers() != null) src.headers().forEach((k, v) -> headers.put(k, vars.fill(v)));
            KeyPlacement keyIn = src.keyIn() == null ? KeyPlacement.NONE : src.keyIn();
            String keyValue = (src.keyPrefix() == null ? "" : src.keyPrefix()) + (sourceKey == null ? "" : sourceKey);
            if (keyIn == KeyPlacement.QUERY) query.put(src.keyName(), keyValue);
            if (keyIn == KeyPlacement.HEADER) headers.put(src.keyName(), keyValue);
            // 자리는 실행 변수보다 먼저 채운다 — 대상의 데이터에서 온 cursor 값이 ${key} 를 품어도 key 로 바뀌지 않는다. 채운 key 는
            // 부호화돼 ${ 를 남기지 않는다.
            String address = src.url() == null ? "" : src.url();
            if (keyIn == KeyPlacement.PATH) address = address.replace(KEY_MARK, pathSegment(keyValue));
            if (kind == PagingKind.RANGE) {
                address = address.replace(RANGE_START_MARK, String.valueOf(position))
                        .replace(RANGE_END_MARK, String.valueOf(position + sentSize - 1));
            }

            Answer answer = call(method(src), url(vars.fillUrl(address), query), vars.fill(src.body()), headers, page,
                    src.responseRulesOrEmpty());
            ResponseRules.Hit hit = answer.hit();
            if (hit != null) {
                switch (hit.rule().action()) {
                    case FAIL -> throw new PipelineRunFailure(page + "쪽 응답이 " + described(hit) + " 라 실패로 끝냅니다.");
                    case EMPTY -> {
                        // 앞선 쪽을 받은 뒤의 "없음" 은 쪽 넘김의 끝이 아니라 어긋남이다 — 일부만 받고 멈추지 않는다.
                        if (page > 1) {
                            throw new PipelineRunFailure(page + "쪽 응답이 " + described(hit) + " 로 빈 결과를 알렸으나 앞서 "
                                    + (page - 1) + "쪽을 받았습니다 — 쪽 넘김의 끝이면 규칙의 한다를 END 로 적으세요.");
                        }
                        sink.emptySlice(hit.value());
                        return 0;
                    }
                    case END -> {
                        if (page == 1) sink.emptySlice(hit.value());
                        return page - 1;
                    }
                    default -> { }
                }
            }
            String body = answer.body();
            sink.page(page, body);
            if (kind == PagingKind.NONE) return page;

            JsonNode root;
            try {
                root = json.readTree(body);
            } catch (IOException e) {
                throw new PipelineRunFailure("응답 " + page + "쪽이 JSON 이 아닙니다: " + e.getMessage());
            }
            JsonNode records = RecordTransformer.recordsOf(root, src.recordsPath(), page);
            int count = records.isArray() ? records.size() : (records.isNull() ? 0 : 1);
            received += count;
            // 끝 쪽(특히 빈 쪽)은 전체 건수를 싣지 않기도 한다 — 앞 쪽이 말한 값을 지우지 않는다.
            Long told = total(root, paging);
            if (told != null) total = told;
            if (count == 0) return ended(page, received, total);
            if (total != null && received >= total) return page;
            switch (kind) {
                case PAGE -> {
                    if (size != null && count < size) return ended(page, received, total);
                    position++;
                }
                case OFFSET -> {
                    if (size != null && count < size) return ended(page, received, total);
                    position += count;
                }
                case RANGE -> {
                    if (count < sentSize) return ended(page, received, total);
                    position += sentSize;
                }
                case CURSOR -> {
                    JsonNode next = paging.cursorPath() == null ? null : RecordTransformer.at(root, paging.cursorPath());
                    if (next == null || next.isNull() || next.asText().isBlank()) {
                        return ended(page, received, total);
                    }
                    cursor = next.asText();
                }
                default -> { return page; }
            }
        }
    }

    private static Long total(JsonNode root, Paging paging) {
        if (paging.totalPath() == null || paging.totalPath().isBlank()) return null;
        JsonNode total = RecordTransformer.at(root, paging.totalPath());
        return total != null && total.asText().trim().matches("\\d{1,18}") ? Long.valueOf(total.asText().trim()) : null;
    }

    // 잘린 쪽은 끝난 쪽과 모양이 같다 — 원천이 말한 전체 건수만이 둘을 가른다. 덜 받고 끝내면 통째 덮어쓰기가 테이블을 그 일부로 바꾼다.
    private static int ended(int page, long received, Long total) {
        if (total != null && received < total) {
            throw new PipelineRunFailure("원천이 전체 " + total + "건이라고 했으나 " + page + "쪽까지 " + received
                    + "건만 받았습니다 — 일부만 실을 수 없어 실패로 끝냅니다.");
        }
        return page;
    }

    /** {@code body} 는 규칙이 맞았을 때만 null 일 수 있다 — 정의의 형식으로 읽지 못한 오류 응답이다. */
    private record Answer(String body, ResponseRules.Hit hit) {
    }

    private Answer call(String method, String url, String body, Map<String, String> headers, int page,
                        List<ResponseRule> rules) {
        String last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            if (attempt > 1) pause(retryBaseMs * (1L << (attempt - 2)));
            // 상한은 자리를 기다리기 전에 묻는다 — 상한에 닿은 실행이 속도 제한의 기다림을 헛되이 서지 않는다.
            if (budget != null && !budget.take()) throw new CallBudgetReached(budget.limit());
            spaceOut();
            HttpResponse<byte[]> response;
            try {
                response = http.sendBytes(EgressTarget.PUBLIC, method, url,
                        body == null ? null : body.getBytes(StandardCharsets.UTF_8), headers, timeoutMs);
            } catch (IOException e) {
                last = "연결 실패: " + e.getMessage();
                continue;
            } catch (IllegalArgumentException e) {
                throw new PipelineRunFailure(page + "쪽 요청의 주소가 올바르지 않습니다: " + e.getMessage());
            }
            int status = response.statusCode();
            if (status == 429 || status >= 500) {
                last = "HTTP " + status + ": " + errorHead(response);
                continue;
            }
            if (status < 200 || status >= 300) {
                throw new PipelineRunFailure(page + "쪽 요청이 HTTP " + status + " 로 끝났습니다: " + errorHead(response));
            }
            Answer answer = format == null ? plain(response, page, rules) : formatted(response, page, rules);
            ResponseRules.Hit hit = answer.hit();
            if (hit != null && hit.rule().action() == ResponseAction.RETRY) {
                last = "응답이 " + described(hit);
                continue;
            }
            return answer;
        }
        throw new PipelineRunFailure(page + "쪽 요청이 " + ATTEMPTS + "번 모두 실패했습니다 — " + last);
    }

    private Answer plain(HttpResponse<byte[]> response, int page, List<ResponseRule> rules) {
        String text = text(response);
        return new Answer(text, ResponseRules.match(rules, text, page, json));
    }

    // 원천은 CSV·압축을 주기로 한 주소에서도 오류는 JSON·XML 로 답한다 — 정의의 형식으로 읽지 못했거나, 무엇이든 읽히는 CSV 면
    // 받은 그대로도 규칙에 맞춘다. 맞는 규칙이 없을 때만 읽지 못한 이유로 실패한다.
    private Answer formatted(HttpResponse<byte[]> response, int page, List<ResponseRule> rules) {
        String text = null;
        PipelineRunFailure unread = null;
        try {
            text = RecordDecoder.toJson(response.body(), format, decodedMaxBytes, json);
        } catch (PipelineRunFailure e) {
            unread = e;
        }
        ResponseRules.Hit hit = ResponseRules.match(rules, text, page, json);
        if (hit == null && !rules.isEmpty() && (unread != null || format.kindOrJson() == FormatKind.CSV)) {
            hit = ResponseRules.match(rules, decode(response, contentType(response)), page, json);
        }
        if (hit == null && unread != null) throw unread;
        return new Answer(text, hit);
    }

    // 실패 이유에 읽은 코드를 남긴다 — 본문 전체가 아니라 규칙이 읽은 값만이다.
    private static String described(ResponseRules.Hit hit) {
        ResponseRule rule = hit.rule();
        String reason = rule.reason() == null || rule.reason().isBlank() ? "" : " (" + rule.reason().strip() + ")";
        return "'" + rule.path() + "' = " + hit.value() + reason;
    }

    // 글이 아닌 응답(파일·그림·압축)은 원본으로 남길 수 없다(DP-I6) — 정의가 압축이나 형식을 말한 응답은 JSON 글로 바꿔 남긴다.
    private static String text(HttpResponse<byte[]> response) {
        String type = contentType(response);
        if (!type.isEmpty() && !isText(type)) {
            throw new PipelineRunFailure("응답이 글이 아닙니다 (Content-Type: " + type + ").");
        }
        return decode(response, type);
    }

    // 오류 응답에는 글 검사를 걸지 않는다 — 걸면 XML 등으로 온 503·429 가 다시 부르기 전에 실행을 끝낸다(DP-I8).
    // 글이 아닌 본문은 실패 사유에 바이트를 옮기지 않고 종류와 길이만 적는다.
    private static String errorHead(HttpResponse<byte[]> response) {
        String type = contentType(response);
        if (type.isEmpty() || isText(type)) return head(decode(response, type));
        int length = response.body() == null ? 0 : response.body().length;
        return "(본문 " + length + "바이트, Content-Type: " + type + ")";
    }

    private static String contentType(HttpResponse<byte[]> response) {
        return response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
    }

    private static boolean isText(String type) {
        return type.contains("json") || type.contains("xml") || type.startsWith("text/") || type.contains("javascript");
    }

    private static String decode(HttpResponse<byte[]> response, String type) {
        Charset charset = StandardCharsets.UTF_8;
        int at = type.indexOf("charset=");
        if (at >= 0) {
            try {
                charset = Charset.forName(type.substring(at + 8).split("[;\\s]")[0].replace("\"", ""));
            } catch (RuntimeException ignored) {
                // 모르는 charset 은 UTF-8 로 읽는다.
            }
        }
        return new String(response.body() == null ? new byte[0] : response.body(), charset);
    }

    private void spaceOut() {
        // 최소 간격과 창은 다시 부르기에도 건다 — 429 에 바로 다시 부르면 한도를 더 깎는다.
        long wait = pacer.reserve(minInterval, windowCalls, windowMs);
        if (wait > 0) pause(wait);
    }

    private void pause(long ms) {
        try {
            sleeper.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PipelineRunFailure("실행이 중단되었습니다.");
        }
    }

    /**
     * 조각 하나를 받는 부름의 정체 — 같은 정의가 같은 실행 변수로 부르면 같은 글이다. 인증 key 는 넣지 않는다. 다음 실행이 이전 실행의 원본을
     * 이어 쓸 때 같은 조각인지 가리는 데 쓴다(DP-I28).
     */
    static String sliceKey(HttpSource src, RunVariables vars) {
        StringBuilder sb = new StringBuilder();
        sb.append(method(src)).append('\n').append(vars.fillUrl(src.url() == null ? "" : src.url())).append('\n');
        if (src.query() != null) src.query().forEach((k, v) -> sb.append(k).append('=').append(vars.fill(v)).append('&'));
        sb.append('\n').append(vars.fill(src.body())).append('\n');
        if (src.headers() != null) src.headers().forEach((k, v) -> sb.append(k).append(':').append(vars.fill(v)).append('&'));
        Paging paging = src.paging();
        if (paging != null) {
            sb.append('\n').append(paging.kind()).append('|').append(paging.param()).append('|').append(paging.start())
                    .append('|').append(paging.sizeParam()).append('|').append(paging.size()).append('|')
                    .append(paging.totalPath()).append('|').append(paging.cursorPath());
        }
        sb.append('\n').append(src.keyIn()).append('|').append(src.keyName()).append('|').append(src.keyPrefix());
        // 쪽 넘김은 레코드 경로에서 센 건수로 마지막 쪽을 정한다 — 다른 경로로 끝까지 받은 조각은 일부일 수 있다.
        if (src.recordsPath() != null && !src.recordsPath().isBlank()) sb.append("\nrecords:").append(src.recordsPath());
        // 원본은 형식으로 JSON 이 된 글이고 쪽을 남길지는 응답 규칙이 정한다 — 둘이 바뀌면 다른 조각이다. 없는 것은 적지 않아
        // 둘 다 비운 정의의 정체는 그대로다.
        if (src.format() != null && !src.format().plainJson()) sb.append("\nformat:").append(src.format());
        if (!src.responseRulesOrEmpty().isEmpty()) sb.append("\nrules:").append(src.responseRulesOrEmpty());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String method(HttpSource src) {
        return src.method() == null || src.method().isBlank() ? "GET" : src.method().toUpperCase(Locale.ROOT);
    }

    static String url(String base, Map<String, String> query) {
        if (query.isEmpty()) return base;
        StringJoiner sj = new StringJoiner("&");
        query.forEach((k, v) -> sj.add(enc(k) + "=" + enc(v == null ? "" : v)));
        return base + (base.contains("?") ? "&" : "?") + sj;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // URLEncoder 는 form 부호화라 빈칸을 + 로 적는다 — 경로에서 + 는 글자 그대로다.
    static String pathSegment(String s) {
        return enc(s).replace("+", "%20");
    }

    static String mask(String text, String sourceKey) {
        if (text == null || sourceKey == null || sourceKey.isEmpty()) return text;
        return text.replace(sourceKey, MASK).replace(pathSegment(sourceKey), MASK).replace(enc(sourceKey), MASK);
    }

    private static String head(String s) {
        return s == null ? "" : (s.length() > 300 ? s.substring(0, 300) + "…" : s);
    }
}
