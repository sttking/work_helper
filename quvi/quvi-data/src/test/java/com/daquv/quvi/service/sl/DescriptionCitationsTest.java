package com.daquv.quvi.service.sl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — rename 은 설명 속 인용의 이름 자리만 고쳐 쓰고 인용 밖의 글은 건드리지 않는다. 컬럼 rename 은
 *          그 테이블의 컬럼 인용만 고치고 다른 테이블의 같은 이름 컬럼 인용은 그대로 둔다. 인용 괄호를 벗긴 글에는
 *          이름만 남는다.
 *
 * Rule: SL-I32, SL-I38
 */
class DescriptionCitationsTest {

    @Test
    @DisplayName("model rename 은 테이블 인용과 테이블.컬럼 인용의 테이블 자리만 바꾸고, 인용 밖의 같은 글자는 두고 간다")
    void renameTable_rewritesCitationsOnly() {
        String text = "[[TB_A]] 의 [[tb_a.COL]] 로 센다. TB_A 원문 명칭은 그대로. [[TB_AB.COL]] 는 다른 테이블";

        String renamed = DescriptionCitations.renameTable(text, "TB_A", "Deposit");

        assertThat(renamed).isEqualTo(
                "[[Deposit]] 의 [[Deposit.COL]] 로 센다. TB_A 원문 명칭은 그대로. [[TB_AB.COL]] 는 다른 테이블");
    }

    @Test
    @DisplayName("element rename 은 그 테이블(이름·물리 이름 어느 쪽으로 인용했든)의 컬럼만 바꾸고 다른 테이블의 동명 컬럼은 둔다")
    void renameColumn_scopedToOwnerTable() {
        String text = "[[Deposit.ICN]]·[[TB_A.icn]] 은 [[TB_B.ICN]] 과 잇는다";

        String renamed = DescriptionCitations.renameColumn(text, List.of("Deposit", "TB_A"), "ICN", "CONTRACT_NO");

        assertThat(renamed).isEqualTo("[[Deposit.CONTRACT_NO]]·[[TB_A.CONTRACT_NO]] 은 [[TB_B.ICN]] 과 잇는다");
    }

    @Test
    @DisplayName("괄호를 벗기면 이름만 남는다")
    void strip_leavesNames() {
        assertThat(DescriptionCitations.strip("[[TB_A]] 의 [[ TB_A.COL ]] 합계"))
                .isEqualTo("TB_A 의 TB_A.COL 합계");
        assertThat(DescriptionCitations.strip("인용 없음 [x]")).isEqualTo("인용 없음 [x]");
        assertThat(DescriptionCitations.strip(null)).isNull();
    }

    @Test
    @DisplayName("인용 판정은 테이블 자리·컬럼 자리를 대소문자 없이 본다")
    void cites_matchesCaseInsensitively() {
        String text = "[[tb_a.col]] 기준";

        assertThat(DescriptionCitations.citesTable(text, List.of("TB_A"))).isTrue();
        assertThat(DescriptionCitations.citesTable(text, List.of("TB_AB"))).isFalse();
        assertThat(DescriptionCitations.citesColumn(text, List.of("TB_A"), List.of("COL"))).isTrue();
        assertThat(DescriptionCitations.citesColumn(text, List.of("TB_B"), List.of("COL"))).isFalse();
    }
}
