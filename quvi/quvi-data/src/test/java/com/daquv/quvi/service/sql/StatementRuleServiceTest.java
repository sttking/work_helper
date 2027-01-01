package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.rule.StatementRule;

/**
 * Purpose: invariant — 제품이 정의하지 않은 키가 하나라도 든 요청은 아무것도 저장하지 않고 거부된다. 기본은 빈 집합이고, 빈 목록은 모두 끈다.
 *
 * Rule: DB-C11
 */
class StatementRuleServiceTest {

    private final Map<Long, DbSource> rows = new HashMap<>();
    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private final StatementRuleService service = new StatementRuleService(repository);

    @BeforeEach
    void setUp() {
        rows.put(1L, DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).build());
        lenient().when(repository.findById(any()))
                .thenAnswer(inv -> Optional.ofNullable(rows.get((Long) inv.getArgument(0))));
        lenient().when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("기본은 빈 집합이고, 켠 집합은 다음 읽기에 보이며, 빈 목록은 모두 끈다")
    void roundTrip() {
        assertThat(service.current(1L)).isEmpty();

        service.save(1L, List.of("select-star"));
        assertThat(service.current(1L)).containsExactly(StatementRule.SELECT_STAR);
        assertThat(rows.get(1L).getStatementRules()).isEqualTo("select-star");

        service.save(1L, List.of());
        assertThat(service.current(1L)).isEmpty();
        assertThat(rows.get(1L).getStatementRules()).isNull();
    }

    @Test
    @DisplayName("모르는 키가 섞이면 거부하고 저장하지 않는다 — 켜진 줄 알았던 규칙이 없는 일이 없다")
    void unknownKeyStoresNothing() {
        assertThatThrownBy(() -> service.save(1L, List.of("select-star", "no-such-rule")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("no-such-rule");

        verify(repository, never()).save(any());
        assertThat(service.current(1L)).isEmpty();
    }

    @Test
    @DisplayName("없는 DB Source 는 읽으면 빈 집합이고 쓰면 거부된다")
    void missingSource() {
        assertThat(service.current(99L)).isEmpty();
        assertThatThrownBy(() -> service.save(99L, List.of("select-star"))).isInstanceOf(BusinessException.class);
    }
}
