package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamHttp;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stream 하나가 정의에서 이어받는 것 — 원천의 HTTP 칸·DB 문장 — 과 Stream 이 싣는 테이블들. */
public final class PipelineStreams {

    private static final Set<String> PERIOD_VARIABLES = Set.of("date", "start", "end");

    private PipelineStreams() {
    }

    /** Stream 하나가 부르는 HTTP 원천 — Stream 이 비운 것은 원천의 것이다. */
    public static HttpSource http(HttpSource source, Stream stream) {
        if (source == null) return null;
        StreamHttp s = stream.http();
        if (s == null) return source;
        Map<String, String> query = new LinkedHashMap<>();
        if (source.query() != null) query.putAll(source.query());
        if (s.query() != null) query.putAll(s.query());
        String url = source.url() == null ? null : join(source.url(), s.path());
        return new HttpSource(source.method(), url, query.isEmpty() ? null : query, source.headers(),
                s.body() != null ? s.body() : source.body(), source.keyIn(), source.keyName(), source.keyPrefix(),
                s.recordsPath() != null ? s.recordsPath() : source.recordsPath(),
                s.paging() != null ? s.paging() : source.paging(), source.minIntervalMs(), source.windowSeconds(),
                source.windowCalls(), source.callBudget(),
                s.responseRules() != null ? s.responseRules() : source.responseRules(),
                s.format() != null ? s.format() : source.format());
    }

    /** 받은 쪽에서 레코드 배열까지의 경로 — XML·CSV 는 받는 자리에서 레코드가 되므로 올린 파일은 JSON 만 경로를 쓴다. */
    public static String recordsPath(PipelineSourceKind kind, HttpSource http, Stream stream) {
        if (kind == PipelineSourceKind.HTTP) return http == null ? null : http.recordsPath();
        if (kind == PipelineSourceKind.FILE && stream.file() != null && stream.file().format() != null
                && stream.file().format().kindOrJson() == FormatKind.JSON) {
            return stream.file().recordsPath();
        }
        return null;
    }

    public static String statement(PipelineDefinition def, Stream stream) {
        if (stream.statement() != null && !stream.statement().isBlank()) return stream.statement();
        return def.db() == null ? null : def.db().statement();
    }

    /** 원천을 부를 때 실행 변수를 채우는 글들 — HTTP 는 주소·본문·parameter·header, DB 는 문장. 비운 것은 null 일 수 있다. */
    static List<String> requestTexts(PipelineDefinition def, PipelineSourceKind kind, Stream stream) {
        List<String> out = new ArrayList<>();
        if (kind == PipelineSourceKind.HTTP) {
            HttpSource h = http(def.http(), stream);
            out.add(h.url());
            out.add(h.body());
            if (h.query() != null) out.addAll(h.query().values());
            if (h.headers() != null) out.addAll(h.headers().values());
        } else if (kind == PipelineSourceKind.DB) {
            out.add(statement(def, stream));
        }
        return out;
    }

    /** 요청이 실행의 날짜나 기간을 싣는가 — 그런 Stream 은 cursor 를 비워도 그 실행의 기간만 받을 수 있다. */
    static boolean asksByPeriod(PipelineDefinition def, PipelineSourceKind kind, Stream stream) {
        return stream.slicings().stream().anyMatch(a -> a.kind() == SliceKind.PERIOD)
                || requestTexts(def, kind, stream).stream()
                .anyMatch(t -> RunVariables.names(t).stream().anyMatch(PERIOD_VARIABLES::contains));
    }

    /** Stream 의 테이블과 그 자식 테이블들 — 자식은 깊이 우선, 정의에 적힌 차례다. */
    public static List<String> family(Stream stream) {
        List<String> out = new ArrayList<>();
        out.add(stream.table());
        addChildren(stream.childrenOrEmpty(), out);
        return out;
    }

    private static void addChildren(List<Child> children, List<String> out) {
        for (Child c : children) {
            out.add(c.table());
            addChildren(c.childrenOrEmpty(), out);
        }
    }

    private static String join(String base, String path) {
        if (path == null || path.isBlank()) return base;
        if (base.endsWith("/") && path.startsWith("/")) return base + path.substring(1);
        if (!base.endsWith("/") && !path.startsWith("/")) return base + "/" + path;
        return base + path;
    }
}
