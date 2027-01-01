package com.daquv.quvi.service.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.config.bootstrap.SeedManifest;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/**
 * 이 도구 이름을 실행할 코드가 있는가.
 *
 * <p><b>함정</b>: {@link ToolName#canonicalNames()} 로 대조하면 안 된다. legacy alias
 * (예: {@code listModel} → {@code ListTables})는 배포된 행 호환을 위해 일부러 남긴 이름이라
 * canonical 집합엔 없지만 핸들러는 멀쩡히 처리한다 — canonical 만 보면 정상 도구를 미처리로 지목한다.
 * 물어야 할 것은 "canonical 인가" 가 아니라 "이 이름을 처리하는 핸들러가 있는가" 다.
 *
 * <p>판정이 참이라고 그 행이 틀린 것은 아니다 — 운영자가 만든 도구도 같은 형상이다. 판단은 사람이
 * 하고 여기서는 사실만 말한다.
 */
@Component
public class NativeToolCoverage {

    // 기동 맞추기가 version 마다 도구 행 하나씩 묻는다 — 부를 때마다 만들지 않는다.
    private final Set<String> seeded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    public NativeToolCoverage() {
        this(SeedManifest.readSeededToolNames());
    }

    NativeToolCoverage(Collection<String> seededNames) {
        seeded.addAll(seededNames);
    }

    /** 이 이름을 처리할 코드가 없다. */
    public boolean isUnhandled(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        for (ToolName t : ToolName.values()) {
            if (t.matches(toolName)) {
                return false;
            }
        }
        // 표준값이 아는 이름은 제품이 의도한 도구다 — 기동 대조가 그 이름이 코드에 있음을 이미 강제한다.
        // 그 대조가 꺼진 배포에서도 표준값에 있는 이름을 미처리로 부르지 않도록 여기서 함께 본다.
        return !seeded.contains(toolName);
    }

    public Set<String> unhandledAmong(Collection<String> toolNames) {
        Set<String> out = new TreeSet<>();
        for (String name : toolNames) {
            if (isUnhandled(name)) {
                out.add(name);
            }
        }
        return out;
    }
}
