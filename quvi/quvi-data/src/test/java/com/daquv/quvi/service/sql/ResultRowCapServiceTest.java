package com.daquv.quvi.service.sql;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — a DB Source's result row cap is unlimited by default; a value below 1 is refused with nothing
 * stored; unlimited is an explicit null, and a request that does not name the cap is refused rather than read as
 * unlimited.
 *
 * Rule: DB-C12
 */
class ResultRowCapServiceTest {

    private final Map<Long, DbSource> rows = new HashMap<>();
    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private final ResultRowCapService service = new ResultRowCapService(repository);
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        rows.put(1L, DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).build());
        lenient().when(repository.findById(any()))
                .thenAnswer(inv -> Optional.ofNullable(rows.get((Long) inv.getArgument(0))));
        lenient().when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("기본은 무제한이고, 건 상한은 다음 읽기에 보이며, null 이 다시 무제한으로 돌린다")
    void roundTrip() {
        assertThat(service.current(1L)).isNull();

        service.save(1L, 1_000_000L);
        assertThat(service.current(1L)).isEqualTo(1_000_000L);

        service.save(1L, null);
        assertThat(service.current(1L)).isNull();
    }

    @Test
    @DisplayName("1 보다 작은 상한은 거부하고 저장하지 않는다 — 0 이 무제한으로 읽히지 않는다")
    void belowOneStoresNothing() {
        assertThatThrownBy(() -> service.save(1L, 0L)).isInstanceOf(BusinessException.class);

        verify(repository, never()).save(any());
        assertThat(service.current(1L)).isNull();
    }

    @Test
    @DisplayName("상한을 밝히지 않은 요청은 무제한으로 읽지 않고 거부한다")
    void requestWithoutTheCapIsRefused() throws Exception {
        rows.get(1L).applyResultRowCap(500L);
        DbSourceController controller = new DbSourceController(mock(DbSourceService.class),
                mock(UniverseService.class), null, null, null, null, service);
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        assertThatThrownBy(() -> controller.saveResultRowCap(1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.saveResultRowCap(1L, json.readTree("{}")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.saveResultRowCap(1L, json.readTree("{\"cap\": \"many\"}")))
                .isInstanceOf(BusinessException.class);
        assertThat(service.current(1L)).isEqualTo(500L);

        controller.saveResultRowCap(1L, json.readTree("{\"cap\": null}"));
        assertThat(service.current(1L)).isNull();
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId("tester").userPwd("x").userNm("tester").build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
