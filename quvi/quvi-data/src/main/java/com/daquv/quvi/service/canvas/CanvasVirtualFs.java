package com.daquv.quvi.service.canvas;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.util.JsonMappers;

import lombok.extern.slf4j.Slf4j;

/**
 * Report 의 가상 filesystem — path → content.
 *
 * <p>파일 트리:
 * <ul>
 *   <li>{@code index.html} — 베이스 골격 (head + body, script/style 태그는 서버가 자동 inject)</li>
 *   <li>{@code styles.css} — CSS (선택)</li>
 *   <li>{@code data/*.js} — 데이터 폴더. dataset 접근 / 비즈니스 로직 / config / helpers /
 *       {@code window.<AppName>Data = { ... }} expose</li>
 *   <li>{@code ui/*.js} — UI 폴더. DOM 생성 / event handler / 위 expose 만 읽음</li>
 * </ul>
 *
 * <p>구조적 격리 — ui 파일을 마음대로 수정해도 data 파일은 별도 스토리지라서 영향 없음.
 */
@Slf4j
public class CanvasVirtualFs {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final TypeReference<LinkedHashMap<String, String>> MAP_TYPE =
            new TypeReference<LinkedHashMap<String, String>>() {};

    /** alphabetical 순회 보장을 위해 TreeMap 사용. */
    private final TreeMap<String, String> files = new TreeMap<>();

    private CanvasVirtualFs() {}

    /** 빈 VFS 생성. */
    public static CanvasVirtualFs empty() {
        return new CanvasVirtualFs();
    }

    /**
     * 저장 포맷은 JSON {@code {"path": "content", ...}}. 옛 단일 HTML 문자열({@code <} 로 시작)은
     * {@code {"index.html": original}} 로 감싸 복원한다.
     */
    public static CanvasVirtualFs fromSerialized(String serialized) {
        CanvasVirtualFs vfs = new CanvasVirtualFs();
        if (serialized == null || serialized.isBlank()) return vfs;
        String trimmed = serialized.trim();
        if (trimmed.startsWith("{")) {
            try {
                Map<String, String> parsed = MAPPER.readValue(trimmed, MAP_TYPE);
                for (Map.Entry<String, String> e : parsed.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    vfs.files.put(e.getKey(), e.getValue());
                }
                return vfs;
            } catch (Exception ex) {
                // 옛 단일 HTML 은 '<' 로 시작하므로 여기 온 것은 손상된 JSON 이다 — index.html 로 감싸면 data/ui 파일이 사라진다.
                log.warn("VFS 역직렬화 실패 — 원문을 index.html 로 감싼다 (length={}): {}", trimmed.length(), ex.toString());
            }
        }
        vfs.files.put("index.html", serialized);
        return vfs;
    }

    /** 저장용 JSON 직렬화. */
    public String serialize() {
        try {
            return MAPPER.writeValueAsString(files);
        } catch (Exception e) {
            // "{}" 는 다시 읽으면 빈 VFS 로 복원된다 — 이 값이 저장되면 그 보고서의 파일이 모두 사라지므로 조용히 넘기면 원인을 못 짚는다.
            log.warn("VFS 직렬화 실패 — 빈 VFS 로 저장된다 (files={}): {}", files.size(), e.toString());
            return "{}";
        }
    }

    public boolean isEmpty() {
        return files.isEmpty();
    }

    public String read(String path) {
        return files.get(path);
    }

    public void write(String path, String content) {
        files.put(path, content != null ? content : "");
    }

    /** 렌더링·분석용 전체 사본 (path → content, 알파벳 순). 사본이라 수정해도 VFS 에 반영되지 않는다. */
    public Map<String, String> snapshot() {
        return new LinkedHashMap<>(files);
    }
}
