package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessRuleSourceLocator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 셰이핑 엔진 호출이 예외로 실패해도 미리보기 응답의 {@code error} 에는 예외의 클래스명·메시지가
 * 실리지 않는다(내부 경로가 섞일 수 있다). 상세는 로그에만 남는다.
 */
class AccessRulePreviewEngineFailureTest {

    private static final String INTERNAL_DETAIL = "/opt/quvi/internal/manifest.json";

    @BeforeEach
    void standAsEditor() {
        User user = User.builder().userId("rule-editor").userPwd("").userNm("rule-editor").build();
        QuviUserDetails details = new QuviUserDetails(user, Set.of(QuviRole.SL_EDITOR));
        SecurityContextImpl context = new SecurityContextImpl();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 엔진_예외의_클래스명과_메시지는_응답_error_에_실리지_않는다() {
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        UniverseService universeService = mock(UniverseService.class);
        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        AccessRuleSourceLocator locator = mock(AccessRuleSourceLocator.class);
        AccessShaper shaper = mock(AccessShaper.class);
        DbSource source = mock(DbSource.class);

        SemanticTable table = SemanticTable.builder().versionId(1L).universeSourceId(2L)
                .name("Orders").tableName("orders").build();
        when(tableRepository.findById(any())).thenReturn(Optional.of(table));
        when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(source));
        when(source.resolveDialect()).thenReturn("postgres");
        when(serializer.serialize(any())).thenReturn(new HashMap<>());
        when(factory.createAccessShaper(any(), anyString(), anyString(), any(SemanticService.class))).thenReturn(shaper);
        when(shaper.previewAccessRules(anyString(), any(), any(), any()))
                .thenThrow(new IllegalStateException(INTERNAL_DETAIL));

        SemanticAccessRuleService service = new SemanticAccessRuleService(null, tableRepository, null, null,
                universeService, null, null, serializer, factory, mock(SemanticService.class), null, null,
                locator, null);

        Map<String, Object> out = service.preview(1L, 1L, List.of(SlAccessRuleDto.Rule.builder()
                .type("where").enforcement("mandatory").expression("region = 'A'").build()),
                List.of("SELECT * FROM orders"));

        assertThat(out.get("valid")).isEqualTo(false);
        assertThat(String.valueOf(out.get("error")))
                .doesNotContain(INTERNAL_DETAIL)
                .doesNotContain("IllegalStateException");
    }
}
