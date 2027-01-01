package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.MapperConfig;
import com.fasterxml.jackson.databind.introspect.Annotated;
import com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 사람이나 agent 가 저장하려고 보낸 정의를 읽는다 — 정의 안의 모르는 key 는 자리를 들어 거절한다. 철자가 틀린 key 가 조용히
 * 빠지면 저장되는 정의가 승인한 것과 달라진다({@code pageing} 이면 쪽 넘김 없이 첫 쪽만 싣는다).
 *
 * <p>함정: 저장된 정의는 여기서 읽지 않는다 — {@link PipelineDefinitionStore} 는 정의의 record 들이 단 {@code ignoreUnknown} 그대로
 * 너그럽게 읽어, 이후 판에서 빠진 key 가 남은 옛 정의도 열린다.
 */
public final class PipelineDefinitionReader {

    private static final ObjectMapper STRICT = strict();

    private PipelineDefinitionReader() {
    }

    /** 정의 안에 모르는 key 가 있다 — {@code path} 는 정의 안의 점 경로(예: {@code http.pageing}, {@code columns[0].sise}). */
    public static final class UnknownKeyException extends IllegalArgumentException {
        private final String path;
        private final List<String> allowed;

        UnknownKeyException(String path, List<String> allowed) {
            super("unknown key `" + path + "` in definition");
            this.path = path;
            this.allowed = allowed;
        }

        public String path() {
            return path;
        }

        /** 그 자리에 올 수 있는 key 들. */
        public List<String> allowed() {
            return allowed;
        }
    }

    /** Pipelines 화면의 저장 요청 — 거절은 그 화면의 사람이 읽는다. */
    public static PipelineSaveRequest request(JsonNode body) {
        try {
            return STRICT.treeToValue(body, PipelineSaveRequest.class);
        } catch (UnrecognizedPropertyException e) {
            UnknownKeyException u = unknownKey(e, true);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "정의의 `" + u.path() + "` 은(는) 모르는 key 입니다 — "
                    + "그 자리에 올 수 있는 key: " + String.join(", ", u.allowed()));
        } catch (JsonProcessingException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, GlobalExceptionHandler.MALFORMED_REQUEST_MESSAGE);
        }
    }

    /**
     * agent 가 보낸 정의 하나.
     *
     * @throws UnknownKeyException 모르는 key 가 있을 때
     * @throws IllegalArgumentException 그 밖에 모양이 맞지 않을 때 — 원인은 Jackson 의 예외다
     */
    public static PipelineDefinition definition(Map<?, ?> raw) {
        try {
            return STRICT.convertValue(raw, PipelineDefinition.class);
        } catch (IllegalArgumentException e) {
            if (e.getCause() instanceof UnrecognizedPropertyException u) throw unknownKey(u, false);
            throw e;
        }
    }

    private static UnknownKeyException unknownKey(UnrecognizedPropertyException e, boolean underRequest) {
        StringBuilder path = new StringBuilder();
        List<JsonMappingException.Reference> refs = e.getPath();
        // 저장 요청을 거쳐 왔으면 맨 앞은 그 요청의 definition 칸이다 — 정의 안의 자리만 말한다.
        for (int i = underRequest ? 1 : 0; i < refs.size(); i++) {
            JsonMappingException.Reference ref = refs.get(i);
            if (ref.getFieldName() != null) {
                if (!path.isEmpty()) path.append('.');
                path.append(ref.getFieldName());
            } else if (ref.getIndex() >= 0) {
                path.append('[').append(ref.getIndex()).append(']');
            }
        }
        List<String> allowed = e.getKnownPropertyIds() == null ? List.of()
                : e.getKnownPropertyIds().stream().map(String::valueOf).sorted().toList();
        return new UnknownKeyException(path.toString(), allowed);
    }

    private static ObjectMapper strict() {
        ObjectMapper m = JsonMappers.DEFAULT.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        // 정의의 record 들은 저장본을 너그럽게 읽으려 ignoreUnknown 을 단다 — 이 mapper 에서만 덮는다. 저장 요청 자체는 덮지
        // 않는다: 화면이 정의 밖에 더 싣는 칸은 지금처럼 흘려보낸다. 정의에 새 record 가 들어와도 따라오도록 모양에서 모은다.
        // configOverride 는 class 의 annotation 에 지므로 annotation 을 읽는 자리에서 덮는다.
        Set<Class<?>> records = new LinkedHashSet<>();
        collectRecords(PipelineDefinition.class, records);
        m.setAnnotationIntrospector(new JacksonAnnotationIntrospector() {
            @Override
            public JsonIgnoreProperties.Value findPropertyIgnoralByName(MapperConfig<?> config, Annotated a) {
                JsonIgnoreProperties.Value v = super.findPropertyIgnoralByName(config, a);
                return records.contains(a.getRawType()) ? v.withoutIgnoreUnknown() : v;
            }
        });
        return m;
    }

    private static void collectRecords(Type type, Set<Class<?>> out) {
        if (type instanceof ParameterizedType p) {
            for (Type arg : p.getActualTypeArguments()) collectRecords(arg, out);
        } else if (type instanceof Class<?> c && c.isRecord() && out.add(c)) {
            for (RecordComponent rc : c.getRecordComponents()) collectRecords(rc.getGenericType(), out);
        }
    }
}
