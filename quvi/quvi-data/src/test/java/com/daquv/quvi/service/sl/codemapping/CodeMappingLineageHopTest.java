package com.daquv.quvi.service.sl.codemapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier.Evidence;

/**
 * Purpose: invariant — <b>조립 결과의 컬럼은 적재 계보를 한 홉 더 타고 원래 물리 컬럼의 Code Mapping 으로 라벨이 붙는다.</b>
 *
 * <p>결과 컬럼의 trace 는 적재 컬럼에서 멈추므로, 계보 홉이 없으면 코드값이 라벨로 덮이지 않고 사용자에게
 * 코드 그대로 나간다. 정방향에는 이 홉이 없다 — 조립 SQL 은 agent 가 쓴 그대로 실행되고 치환되지 않는다.
 *
 * Rule: CM-I19
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingLineageHopTest {

    private static final Long VERSION_ID = 10L;

    @Mock
    private CodeMappingLoader codeMappingLoader;

    @InjectMocks
    private ReverseCodeMappingApplier reverseApplier;

    /** 적재 {@code 주문} 의 컬럼 {@code 은행} 은 물리 {@code bank_code} 에서 왔다. */
    private static final CodeMappingKeyResolver.LineageHop LINEAGE =
            (loadName, column) -> "은행".equalsIgnoreCase(column) ? "bank_code" : null;

    @Test
    void resultColumnFromAssembly_isRelabeledThroughLineage() {
        when(codeMappingLoader.loadCodeMapping(VERSION_ID))
                .thenReturn(Map.of("bank_code", Map.of("004528", "카카오뱅크")));
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("은행", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"004528"}));
        // 라벨링 자체는 loader 가 하므로, 여기서는 "계보를 타고 columnHint 를 찾아 loader 까지
        // 도달했는가"를 그 호출 인자로 확인한다.
        when(codeMappingLoader.applyCodeMapping(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.argThat(m -> m != null && "bank_code".equals(m.get("은행")))))
                .thenReturn(Set.of(0));

        Set<Integer> mapped =
                reverseApplier.apply("u1", VERSION_ID, new Evidence(null, null, LINEAGE), rows);

        assertThat(mapped).containsExactly(0);
    }
}
