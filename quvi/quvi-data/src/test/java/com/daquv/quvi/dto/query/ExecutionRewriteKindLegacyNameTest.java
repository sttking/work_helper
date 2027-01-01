package com.daquv.quvi.dto.query;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-31 {@code Kind} 이름 변경(EXPAND→SL, INJECT→RLS), 2026-09-07 domain
 * 개명(RLS→ACCESS_RULE).
 *
 * <p>{@code kind} 는 run 결과 JSON 에 <b>이름으로</b> 박혀 {@code quvi_text_store} 에 남는다.
 * 2026-07-31~08-31 사이에 저장된 행은 INJECT 를, 2026-09-07 이전 행은 RLS 를 들고 있고, 그걸 못 읽으면 목록 파싱이 통째로
 * 실패해 그 run 의 변형 주석이 사라진다(값 하나가 아니라 전부 — 파서가 리스트 단위로 죽는다).
 *
 * Rule: AS-A13
 */
@DisplayName("옛 이름으로 저장된 변형 목록도 계속 읽힌다")
class ExecutionRewriteKindLegacyNameTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @Test
    @DisplayName("EXPAND → SL, INJECT·RLS → ACCESS_RULE 로 받아 준다")
    void legacyNames_mapToCurrent() {
        assertThat(ExecutionRewrite.Kind.from("EXPAND")).isEqualTo(ExecutionRewrite.Kind.SL);
        assertThat(ExecutionRewrite.Kind.from("INJECT")).isEqualTo(ExecutionRewrite.Kind.ACCESS_RULE);
        assertThat(ExecutionRewrite.Kind.from("RLS")).isEqualTo(ExecutionRewrite.Kind.ACCESS_RULE);
    }

    @Test
    @DisplayName("현재 이름은 그대로 — 별칭이 새 이름을 가리지 않는다")
    void currentNames_unchanged() {
        for (ExecutionRewrite.Kind kind : ExecutionRewrite.Kind.values()) {
            assertThat(ExecutionRewrite.Kind.from(kind.name())).isEqualTo(kind);
        }
    }

    @Test
    @DisplayName("옛 이름이 섞인 저장 JSON 이 목록 전체로 복원된다")
    void legacyJson_deserializesWholeList() throws Exception {
        // text_store 에 실제로 남아 있는 모양 — 그때의 필드 이름 그대로.
        String stored = """
                [{"kind":"EXPAND","from":"주문요약","to":"TB_ORDER"},
                 {"kind":"CODE","from":"정기예적금","to":"004528","target":"ACCT_DV"},
                 {"kind":"INJECT","to":"DEPT_CD = '01'","target":"TB_ORDER"},
                 {"kind":"RLS","to":"DEPT_CD = '02'","target":"TB_ORDER"}]
                """;

        List<ExecutionRewrite> restored = MAPPER.readValue(stored, new TypeReference<>() {});

        assertThat(restored).extracting(ExecutionRewrite::kind).containsExactly(
                ExecutionRewrite.Kind.SL, ExecutionRewrite.Kind.CODE, ExecutionRewrite.Kind.ACCESS_RULE,
                ExecutionRewrite.Kind.ACCESS_RULE);
        assertThat(restored.get(0).to()).isEqualTo("TB_ORDER");
        assertThat(restored.get(2).from()).isNull();
    }

    @Test
    @DisplayName("비었거나 모르는 종류는 그 원소의 kind 만 잃고 목록 나머지는 복원된다")
    void unknownOrBlankKind_losesOnlyThatKind() throws Exception {
        // 새 빌드가 쓴 뒤 롤백된 값, 빈 값 — 여기서 던지면 목록 전체가 실패한다.
        String stored = """
                [{"kind":"FUTURE_KIND","from":"a","to":"b"},
                 {"kind":"","to":"DEPT_CD = '01'","target":"TB_ORDER"},
                 {"kind":"CODE","from":"정기예적금","to":"004528","target":"ACCT_DV"}]
                """;

        List<ExecutionRewrite> restored = MAPPER.readValue(stored, new TypeReference<>() {});

        assertThat(restored).extracting(ExecutionRewrite::kind)
                .containsExactly(null, null, ExecutionRewrite.Kind.CODE);
        assertThat(restored.get(0).to()).isEqualTo("b");
        assertThat(restored.get(1).target()).isEqualTo("TB_ORDER");
    }

    @Test
    @DisplayName("직렬화는 새 이름으로만 나간다 — 옛 이름을 다시 쓰지 않는다")
    void serialization_usesCurrentNames() throws Exception {
        String json = MAPPER.writeValueAsString(List.of(
                ExecutionRewrite.sl("주문요약", "TB_ORDER", null),
                ExecutionRewrite.accessRule("DEPT_CD = '01'", "TB_ORDER")));

        assertThat(json).contains("\"SL\"").contains("\"ACCESS_RULE\"");
        assertThat(json).doesNotContain("EXPAND").doesNotContain("INJECT").doesNotContain("\"RLS\"");
    }
}
