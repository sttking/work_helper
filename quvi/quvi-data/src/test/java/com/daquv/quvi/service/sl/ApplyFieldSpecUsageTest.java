package com.daquv.quvi.service.sl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-04-24 `Joins.description` 급 silent field 누락 버그 재발 차단.
 *          `SlVersionDiffApplyService.apply*Diff` 가 필드명을 문자열 리터럴로 하드코딩하면
 *          (예: `findDiffChange(entry, "description")`) 타입 시스템이 오타/필드 rename 을
 *          못 잡아 prod 에서 그 필드만 silent 하게 안 반영됨.
 *            (1) 소스 파일을 정규식으로 스캔, 필드명을 인자로 받는 lookup 4종
 *                (`findDiffChange` / `getDiffNewValue` / `hasDiffField` / `DiffEntry.newValueOf`) 의 리터럴 인자를 모두
 *                violation 으로 보고. **새 lookup helper 추가 시 이 목록에 넣을 것** — 빠뜨리면
 *                그 경로로 리터럴이 다시 새어 들어온다.
 *            (2) `ALLOWED_PSEUDO_FIELDS` whitelist (자식 테이블 투영 같이 FieldSpec 에 안 잡히는
 *                pseudo-field 만) 만 예외 허용.
 *            (3) `applyServiceSourceExists` — 소스 경로 자체가 ArchUnit 룰의 *전제* 라
 *                파일 이동 시 silent skip 안 되도록 명시 가드.
 *          ArchUnit (`ArchitectureRulesTest`) 으로는 메서드 호출 + 특정 문자열 인자 조합을 직접
 *          잡기 어려워서 소스 정규식으로 보강한 invariant. 향후 새 apply 메서드 추가 시 같은
 *          패턴 따라야 함.
 */
@DisplayName("Apply 경로 FieldSpec 사용 강제 — 리터럴 필드명 금지")
class ApplyFieldSpecUsageTest {

    private static final Path APPLY_SERVICE =
            Paths.get("src/main/java/com/daquv/quvi/service/sl/SlVersionDiffApplyService.java");

    /**
     * 자식 테이블 투영용 pseudo-field. @Column 이나 FieldSpec 에 대응하지 않으므로 리터럴 허용.
     * 추가 시 해당 pseudo-field 의 정당성(자식 테이블 / 복합 키 / text_store) 을 주석으로 남길 것.
     */
    private static final List<String> ALLOWED_PSEUDO_FIELDS = List.of();

    @Test
    void applyServiceDoesNotUseStringLiteralFieldNames() throws IOException {
        String src = Files.readString(APPLY_SERVICE);

        // findDiffChange/getDiffNewValue/hasDiffField(<anything>, "literal") 와 entry.newValueOf("literal") 패턴.
        // 허용: findDiffChange(entry, spec.name()) 이나 SemanticColumn.DESCRIPTION_FIELD 같은 비-리터럴 인자.
        Pattern badCall = Pattern.compile(
                "\\b(findDiffChange|getDiffNewValue|hasDiffField)\\s*\\(\\s*[^,]+,\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*\\)"
                        + "|\\.(newValueOf)\\s*\\(\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*\\)");

        List<String> violations = new ArrayList<>();
        Matcher m = badCall.matcher(src);
        while (m.find()) {
            String method = m.group(1) != null ? m.group(1) : m.group(3);
            String fieldName = m.group(1) != null ? m.group(2) : m.group(4);
            if (ALLOWED_PSEUDO_FIELDS.contains(fieldName)) continue;
            // 메서드 정의 자체는 제외 (파라미터 이름이 매칭될 여지는 없지만 혹시 모름)
            int lineStart = src.lastIndexOf('\n', m.start()) + 1;
            int lineEnd = src.indexOf('\n', m.end());
            String line = src.substring(lineStart, lineEnd < 0 ? src.length() : lineEnd).trim();
            if (line.startsWith("private ") || line.startsWith("public ")) continue;
            violations.add(method + "(..., \"" + fieldName + "\") — " + line);
        }

        assertThat(violations)
                .as("apply 경로에서 필드명 리터럴 사용 금지. FieldSpec.name() 경유(applyScalarFields)로 바꾸거나 " +
                        "pseudo-field 이면 ApplyFieldSpecUsageTest.ALLOWED_PSEUDO_FIELDS 에 추가 필요.")
                .isEmpty();
    }

    @Test
    void applyServiceSourceExists() throws IOException {
        assertThat(Files.exists(APPLY_SERVICE))
                .as("테스트가 올바른 경로를 참조하는지 확인 — 소스 이동 시 테스트도 갱신 필요")
                .isTrue();
    }
}
