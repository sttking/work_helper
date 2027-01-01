package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.AltGoldSql;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 이유 없이 저장된 기존 대체 gold(문자열 배열)는 그대로 읽히고, 새 모양({sql, reason})은
 *          이유를 함께 든다. 저장 순서가 변형 인덱스다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I80
 */
class AltGoldSqlShapeTest {

    @Test
    void legacyStringArray_isReadWithoutReason() {
        List<AltGoldSql> alts = EvalCrudService.parseAltGoldSqls(1, "[\"SELECT 1\", \"SELECT 2\"]");
        assertThat(alts).extracting(AltGoldSql::getSql).containsExactly("SELECT 1", "SELECT 2");
        assertThat(alts).extracting(AltGoldSql::getReason).containsOnlyNulls();
    }

    @Test
    void objectArray_carriesReason_andShapesMayMix() {
        List<AltGoldSql> alts = EvalCrudService.parseAltGoldSqls(1, 
                "[{\"sql\":\"SELECT 1\",\"reason\":\"원계열\"}, \"SELECT 2\"]");
        assertThat(alts).hasSize(2);
        assertThat(alts.get(0).getReason()).isEqualTo("원계열");
        assertThat(alts.get(1).getSql()).isEqualTo("SELECT 2");
        assertThat(alts.get(1).getReason()).isNull();
    }

    @Test
    void unreadable_isNoAlternates() {
        assertThat(EvalCrudService.parseAltGoldSqls(1, "{not an array}")).isEmpty();
        assertThat(EvalCrudService.parseAltGoldSqls(1, null)).isEmpty();
    }
}
