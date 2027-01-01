package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.MaskFormat;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Masking Format 편집 화면의 창구 — 목록의 방식과, 적고 있는 규칙을 예시 값에 돌려 본 결과를 낸다.
 *
 * <p>미리보기를 화면(JS 정규식)이 아니라 여기서 계산하는 이유: 실제로 가리는 것은 Java 정규식이고, 둘은
 * {@code \s}·{@code \w}·유니코드 처리에서 갈린다. 미리보기가 저장 뒤의 결과와 다르면 미리보기가 없느니만 못하다.
 */
@Service
public class MaskFormatPreviewService {

    private static final int MAX_VALUES = 50;
    private static final int MAX_VALUE_LENGTH = 200;

    public List<Map<String, Object>> presets() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (MaskFormat preset : MaskFormat.PRESETS) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", preset.presetId());
            m.put("spec", preset.spec());
            out.add(m);
        }
        return out;
    }

    /**
     * @param format 저장 형태 문자열, 또는 규칙 JSON 객체. 틀리면 {@code valid=false} 와 이유를 낸다 — 적는 중에는
     *               규칙이 틀린 게 정상이라 예외로 다루지 않는다.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> preview(Object format, List<String> values) {
        Map<String, Object> out = new LinkedHashMap<>();
        MaskFormat parsed;
        try {
            parsed = format instanceof Map<?, ?> spec
                    ? MaskFormat.fromSpec((Map<String, ?>) spec)
                    : MaskFormat.parse(format == null ? null : String.valueOf(format));
        } catch (IllegalArgumentException e) {
            out.put("valid", false);
            out.put("error", e.getMessage());
            out.put("results", List.of());
            return out;
        }
        List<Map<String, Object>> results = new ArrayList<>();
        List<String> input = values == null ? List.of() : values;
        for (int i = 0; i < Math.min(input.size(), MAX_VALUES); i++) {
            String value = input.get(i) == null ? "" : input.get(i);
            if (value.length() > MAX_VALUE_LENGTH) {
                value = value.substring(0, MAX_VALUE_LENGTH);
            }
            MaskFormat.Applied applied = parsed.applyDetailed(value);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("text", applied.text());
            r.put("segments", applied.segments());
            r.put("fellBack", applied.fellBack());
            results.add(r);
        }
        out.put("valid", true);
        out.put("token", parsed.token());
        out.put("results", results);
        return out;
    }
}
