package com.daquv.quvi.service.universe;


import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;

/**
 * Purpose: invariant — 범위 Assignment Condition 이 배정을 대신 누르는 계약.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>조건이 <b>정확히 하나</b> 참일 때만 옮긴다. 0개여도 복수여도 그 사람은 지금 선 자리에 남는다 —
 *       권한과 달리 범위는 닫을 것이 없고 잘못 고르면 엉뚱한 데이터를 본다.</li>
 *   <li>이미 그 범위면 아무것도 안 한다(멱등) — 앞단 인증은 매 요청 부른다. 배정 없이 기본 범위에
 *       선 사람에게는 기본 범위가 "이미 선 자리"다.</li>
 *   <li>속성이 없으면 아무것도 안 한다.</li>
 *   <li>같은 대상·같은 사유로 거절되는 배정은 감사에 한 번만 남는다 — 오래가는 거절(비활성 소스)이 매 요청 같은
 *       줄을 쌓으면 안 된다. 대상·사유가 바뀌거나 그 사이 다른 판정을 거치면 다시 남는다.</li>
 *   <li>컬럼을 쓴 조건은 저장되지 않는다 — 판정 시점에 연결이 없다.</li>
 *   <li>해체 중이거나 없는 범위에는 조건을 쓰지도 내리지도 않는다 — 해체가 지나간 자리에 행이 다시 생긴다.</li>
 *   <li>값이 다른 범위의 조건과 겹치면 저장이 거부된다 — 런타임에 "복수라 안 옮김" 으로 나타나는
 *       것보다 쓰는 순간 보이는 편이 낫다. 속성 이름은 판정처럼 정규화해 맞춘다.</li>
 * </ul>
 *
 * Rule: UNI-A4, UNI-C9, UNI-C10, UNI-I11, UNI-I12, UNI-I15
 */
@ExtendWith(MockitoExtension.class)
@Isolated
class UniverseAssignmentConditionTest {

    @Mock
    private UniverseConfigRepository universeConfigRepository;
    @Mock
    private UniverseRepository universeRepository;
    @Mock
    private UniverseCrudService universeCrudService;
    @Mock
    private UniverseScopeGuard scopeGuard;
    @Mock
    private SettingService settingService;
    @Mock
    private AuditLogService auditLogService;

    @Mock
    private CheckpointVersionService versions;

    @InjectMocks
    private UniverseAssignmentService service;

    private final Map<Long, String> stored = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        lenient().when(universeRepository.findAll()).thenAnswer(inv -> {
            List<Universe> universes = new ArrayList<>();
            stored.keySet().forEach(id -> universes.add(universeWithId(id)));
            return universes;
        });
        lenient().when(universeConfigRepository.findById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            return stored.containsKey(id)
                    ? Optional.of(UniverseConfig.builder().universeId(id).assignmentCondition(stored.get(id)).build())
                    : Optional.empty();
        });
        lenient().when(universeConfigRepository.findByAssignmentConditionIsNotNull()).thenAnswer(inv -> {
            List<UniverseConfig> rows = new ArrayList<>();
            stored.forEach((id, condition) -> rows.add(
                    UniverseConfig.builder().universeId(id).assignmentCondition(condition).build()));
            return rows;
        });
        lenient().when(universeConfigRepository.save(any())).thenAnswer(inv -> {
            UniverseConfig row = inv.getArgument(0);
            if (row.getAssignmentCondition() == null) {
                stored.remove(row.getUniverseId());
            } else {
                stored.put(row.getUniverseId(), row.getAssignmentCondition());
            }
            return row;
        });
        // 행이 없을 때 editRow 가 세운 첫 행 — 칸이 모두 비어 있다.
        lenient().when(universeConfigRepository.lockById(any())).thenAnswer(inv -> Optional.of(
                UniverseConfig.builder().universeId(inv.getArgument(0)).build()));
        lenient().doCallRealMethod().when(universeConfigRepository).editRow(any(), any());
        lenient().when(universeRepository.findById(any()))
                .thenAnswer(inv -> Optional.of(universeWithId(inv.getArgument(0))));
    }

    @Test
    void 조건을_읽는_일은_Universe_수만큼_왕복하지_않고_한_번에_읽는다() {
        // 요청마다 도는 재배정이 Universe 마다 설정 행을 읽으면 비용이 Universe 수에 곱해진다.
        stored.put(11L, "{{deptCd}} IN ('2100')");
        stored.put(12L, "   ");
        stored.put(13L, "{{deptCd}} IN ('0215')");

        Map<Long, String> conditions = service.conditions();

        assertThat(conditions).containsOnlyKeys(11L, 13L);
        verify(universeConfigRepository, times(1)).findByAssignmentConditionIsNotNull();
        verify(universeConfigRepository, never()).findById(any());
    }

    /** {@code universeId} 는 생성자가 안 받는다 — 목록 판정에만 쓰이므로 리플렉션으로 세운다. */
    private static Universe universeWithId(Long id) {
        Universe universe = Universe.builder().name("u" + id).build();
        try {
            var field = Universe.class.getDeclaredField("universeId");
            field.setAccessible(true);
            field.set(universe, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return universe;
    }

    @Test
    void 조건이_정확히_하나_참이면_옮긴다() {
        stored.put(11L, "{{deptCd}} IN ('2100')");
        stored.put(12L, "{{deptCd}} IN ('0215','0301')");
        when(settingService.universeIdOf("hong")).thenReturn(11L);

        Long moved = service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0301")));

        assertThat(moved).isEqualTo(12L);
        verify(universeCrudService).assignInternal("hong", 12L);
    }

    @Test
    void 아무_조건도_안_걸리면_안_옮긴다() {
        stored.put(11L, "{{deptCd}} IN ('2100')");

        assertThat(service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "9999")))).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
    }

    @Test
    void 조건이_둘_걸리면_안_옮긴다() {
        // 저장 시점에 다 잡지 못하는 모양(AND·OR 가 섞인 조건)이 여기로 온다.
        stored.put(11L, "{{deptCd}} IN ('0215') OR {{rankCd}} = '01'");
        stored.put(12L, "{{deptCd}} IN ('0215','0301')");

        assertThat(service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0215")))).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
    }

    @Test
    void 이미_그_범위면_아무것도_안_한다() {
        stored.put(12L, "{{deptCd}} IN ('0215')");
        when(settingService.universeIdOf("hong")).thenReturn(12L);

        assertThat(service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0215")))).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
    }

    @Test
    void 배정_없이_기본_범위에_서_있으면_기본_범위_조건으로_옮기지도_남기지도_않는다() {
        stored.put(7L, "{{deptCd}} IN ('0215')");
        when(settingService.universeIdOf("hong")).thenReturn(7L);

        assertThat(service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0215")))).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void 여럿_걸려도_기본_범위에_서_있는_사람은_남기지_않는다() {
        stored.put(7L, "{{deptCd}} IN ('0215')");
        stored.put(12L, "{{deptCd}} IN ('0215','0301')");
        when(settingService.universeIdOf("hong")).thenReturn(7L);

        assertThat(service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0215")))).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void 여럿_걸린_안정된_상태는_매_요청_경고를_남기지_않고_못_옮긴_경우만_남긴다() {
        Logger logger = (Logger) LoggerFactory.getLogger(UniverseAssignmentService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            stored.put(7L, "{{deptCd}} IN ('0215')");
            stored.put(12L, "{{deptCd}} IN ('0215','0301')");

            // 이미 걸린 범위(7)에 서 있다 — 요청마다 도는 판정이라 경고가 쌓이면 안 된다.
            when(settingService.universeIdOf("hong")).thenReturn(7L);
            service.reassign("hong", RequestAttributes.of(Map.of("deptCd", "0215")));
            assertThat(appender.list).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));

            // 걸린 범위 밖(9)에 서 있다 — 못 옮긴 것이 실제로 걸려 있으니 남긴다.
            when(settingService.universeIdOf("kim")).thenReturn(9L);
            service.reassign("kim", RequestAttributes.of(Map.of("deptCd", "0215")));
            assertThat(appender.list).anyMatch(e -> e.getLevel() == Level.WARN);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void 같은_사유로_거절되는_배정은_매_요청_감사에_쌓이지_않는다() {
        stored.put(12L, "{{deptCd}} IN ('0215')");
        stored.put(13L, "{{deptCd}} IN ('0301')");
        when(settingService.universeIdOf("hong")).thenReturn(11L);
        RequestAttributes to12 = RequestAttributes.of(Map.of("deptCd", "0215"));
        RequestAttributes to13 = RequestAttributes.of(Map.of("deptCd", "0301"));
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "비활성 소스"))
                .when(universeCrudService).assignInternal("hong", 12L);
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "비활성 소스"))
                .when(universeCrudService).assignInternal("hong", 13L);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.reassign("hong", to12)).isInstanceOf(BusinessException.class);
        }
        verify(auditLogService, times(1)).recordAs(eq(AuditLogService.ACTOR_ASSIGNMENT_CONDITION),
                eq(AuditLogService.ACTION_UNIVERSE_ASSIGN), eq("hong"), eq(false), any(), eq("universeId=12"));

        // 대상이 바뀌면 다시 남는다.
        assertThatThrownBy(() -> service.reassign("hong", to13)).isInstanceOf(BusinessException.class);
        verify(auditLogService, times(1)).recordAs(eq(AuditLogService.ACTOR_ASSIGNMENT_CONDITION),
                eq(AuditLogService.ACTION_UNIVERSE_ASSIGN), eq("hong"), eq(false), any(), eq("universeId=13"));

        // 사유가 바뀌면 다시 남는다.
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "해체 중"))
                .when(universeCrudService).assignInternal("hong", 13L);
        assertThatThrownBy(() -> service.reassign("hong", to13)).isInstanceOf(BusinessException.class);
        verify(auditLogService, times(2)).recordAs(eq(AuditLogService.ACTOR_ASSIGNMENT_CONDITION),
                eq(AuditLogService.ACTION_UNIVERSE_ASSIGN), eq("hong"), eq(false), any(), eq("universeId=13"));

        // 그 사이 옮겨졌다가 다시 같은 거절을 만나면 새 일이다.
        doNothing().when(universeCrudService).assignInternal("hong", 12L);
        assertThat(service.reassign("hong", to12)).isEqualTo(12L);
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "비활성 소스"))
                .when(universeCrudService).assignInternal("hong", 12L);
        assertThatThrownBy(() -> service.reassign("hong", to12)).isInstanceOf(BusinessException.class);
        verify(auditLogService, times(2)).recordAs(eq(AuditLogService.ACTOR_ASSIGNMENT_CONDITION),
                eq(AuditLogService.ACTION_UNIVERSE_ASSIGN), eq("hong"), eq(false), any(), eq("universeId=12"));
    }

    @Test
    void 속성이_없으면_아무것도_안_한다() {
        stored.put(12L, "{{deptCd}} IN ('0215')");

        assertThat(service.reassign("hong", RequestAttributes.empty())).isNull();
        verify(universeCrudService, never()).assignInternal(anyString(), any());
    }

    @Test
    void 컬럼을_쓴_조건은_저장되지_않는다() {
        assertThatThrownBy(() -> service.save(12L, "dept_cd = '0215'"))
                .isInstanceOf(BusinessException.class);
        assertThat(stored).doesNotContainKey(12L);
    }

    @Test
    void 값이_겹치는_조건은_저장되지_않는다() {
        stored.put(11L, "{{deptCd}} IN ('0215','2100')");

        assertThatThrownBy(() -> service.save(12L, "{{deptCd}} IN ('0215')"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 다른 Universe 의 Assignment Condition 에");
        assertThat(stored).doesNotContainKey(12L);
    }

    @Test
    void 표기만_다른_속성_이름도_같은_속성으로_겹침을_본다() {
        // 판정은 정규화한 이름으로 읽는다 — {{deptCd}} 와 {{dept_cd}} 는 같은 속성이다.
        stored.put(11L, "{{deptCd}} IN ('0215')");

        assertThatThrownBy(() -> service.save(12L, "{{dept_cd}} = '0215'"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 다른 Universe 의 Assignment Condition 에");
        assertThat(stored).doesNotContainKey(12L);
    }

    @Test
    void 겹치지_않는_조건은_저장된다() {
        stored.put(11L, "{{deptCd}} IN ('2100')");

        service.save(12L, "{{deptCd}} IN ('0215','0301')");

        assertThat(stored).containsEntry(12L, "{{deptCd}} IN ('0215','0301')");
    }

    @Test
    void 빈_조건은_조건을_내린다() {
        stored.put(12L, "{{deptCd}} IN ('0215')");

        service.save(12L, "  ");

        assertThat(stored).doesNotContainKey(12L);
    }

    @Test
    void 해체_중인_Universe_에는_조건을_쓰지_않는다() {
        Universe dissolving = universeWithId(12L);
        dissolving.markDeleting();
        when(universeRepository.findById(12L)).thenReturn(Optional.of(dissolving));

        assertThatThrownBy(() -> service.save(12L, "{{deptCd}} IN ('0215')"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("해체 중인 Universe");
        assertThatThrownBy(() -> service.save(12L, ""))
                .isInstanceOf(BusinessException.class);
        verify(universeConfigRepository, never()).save(any());
    }

    @Test
    void 없는_Universe_에는_조건을_쓰지_않는다() {
        when(universeRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.save(99L, "{{deptCd}} IN ('0215')"))
                .isInstanceOf(BusinessException.class);
        assertThat(stored).doesNotContainKey(12L);
    }

    @Test
    void 조건을_쓰는_게이트는_배정과_같다() {
        service.save(12L, "{{deptCd}} IN ('0215')");

        verify(scopeGuard).requireAssigner(12L);
    }
}
