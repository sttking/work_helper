package com.daquv.quvi.service.eval;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.eval.EvalProfileDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Eval Profile 은 실행 때 채우지 못하고 남을 값(역슬래시·제어문자)과 표기만 달라 한 이름으로
 * 접히는 두 Request Attribute 를 저장할 때 거부하고, 저장한 값은 실행 때 같은 Request Attribute 로 읽힌다. Eval Case 가
 * Profile 을 가리키지 않으면 실행한 사람의 Request Attribute 로 돌고, 없는 Profile 을 가리키면 실행 전에 거부된다.
 *
 * Rule: AS-A4, TI-I85
 */
class EvalProfileValuesTest {

    private static final Long UNIVERSE = 10L;

    @Test
    @DisplayName("값 하나는 문자열, 여럿은 목록, null 은 빈 목록으로 저장되고 실행 때 같은 값으로 읽힌다")
    void savedValuesReadBackAsTheSameRequestAttributes() {
        Map<String, String> store = new LinkedHashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> store.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.EVAL_PROFILE), eq("10"), anyString(), anyString());
        when(textStore.readByFieldPrefix(TextStoreEntityType.EVAL_PROFILE, "10", "")).thenAnswer(inv -> store);
        EvalProfileService service = new EvalProfileService(textStore, mock(EvalCaseRepository.class),
                mock(LayerVersionRepository.class));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("deptCd", 215);
        raw.put("branches", List.of("B10", "C10"));
        raw.put("groups", null);

        EvalProfileDto saved = service.save(UNIVERSE, "teacher_a", raw);

        assertThat(saved.attributes()).containsEntry("deptCd", "215")
                .containsEntry("branches", List.of("B10", "C10"))
                .containsEntry("groups", List.of());
        RequestAttributes attributes = service.load(UNIVERSE).get("teacher_a");
        assertThat(attributes.values("dept_cd")).containsExactly("215");
        assertThat(attributes.values("branches")).containsExactly("B10", "C10");
        // 빈 목록과 없음은 다르다 — 앞은 0행, 뒤는 fail-closed.
        assertThat(attributes.has("groups")).isTrue();
        assertThat(attributes.values("groups")).isEmpty();
    }

    @Test
    @DisplayName("실행 때 채우지 못할 값과 한 이름으로 접히는 두 이름은 저장할 때 거부한다")
    void rejectsWhatCouldNotBeFilledAtRunTime() {
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(Map.of("emp", "12\\' OR 1=1 --")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(Map.of("emp", "12\n34")))
                .isInstanceOf(BusinessException.class);
        Map<String, Object> collide = new LinkedHashMap<>();
        collide.put("deptCd", "A");
        collide.put("dept_cd", "B");
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(collide))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(Map.of("{{dept}}", "A")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(Map.of("dept", Map.of("a", "b"))))
                .isInstanceOf(BusinessException.class);
        Map<String, Object> nullInList = new HashMap<>();
        nullInList.put("dept", Arrays.asList("A", null));
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(nullInList))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalProfileService.normalizeAttributes(Map.of()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("가리키지 않으면 실행한 사람의 것으로, 없는 Profile 을 가리키면 실행 전에 거부")
    void resolvesOnlyRegisteredProfiles() {
        Map<String, RequestAttributes> profiles = Map.of("teacher_a", RequestAttributes.of(Map.of("dept", "A")));

        assertThat(EvalProfileService.resolve(profiles, null)).isEqualTo(EvalProfileService.Resolved.NONE);
        assertThat(EvalProfileService.resolve(profiles, " ").attributes()).isNull();
        assertThat(EvalProfileService.resolve(profiles, "teacher_a").attributes().values("dept"))
                .containsExactly("A");
        assertThatThrownBy(() -> EvalProfileService.resolve(profiles, "teacher_b"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("Eval Case 편집에서 null 은 손대지 않음, 빈 값은 지움, 이름은 등록된 것만")
    void caseReferenceIsTriState() {
        Set<String> registered = Set.of("teacher_a");

        assertThat(EvalProfileService.normalizeCaseProfile(registered, null)).isNull();
        assertThat(EvalProfileService.normalizeCaseProfile(registered, "  ")).isEmpty();
        assertThat(EvalProfileService.normalizeCaseProfile(registered, " teacher_a ")).isEqualTo("teacher_a");
        assertThatThrownBy(() -> EvalProfileService.normalizeCaseProfile(registered, "teacher_x"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("이름은 영문·숫자·_ 30자 이내 — text_store field 길이를 넘는 이름은 저장되지 않는다")
    void profileNameFitsTheStorageField() {
        EvalProfileService service = new EvalProfileService(mock(TextStoreService.class),
                mock(EvalCaseRepository.class), mock(LayerVersionRepository.class));

        assertThatThrownBy(() -> service.save(UNIVERSE, "a".repeat(31), Map.of("dept", "A")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save(UNIVERSE, "교사A", Map.of("dept", "A")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.delete(UNIVERSE, "bad name"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("살아 있는 version 의 Eval Case 가 가리키는 Profile 은 지우지 않고, 지나간 version 의 사본은 막지 않는다")
    void deleteIsRefusedOnlyWhileALiveCasePointsAtIt() {
        TextStoreService textStore = mock(TextStoreService.class);
        EvalCaseRepository tests = mock(EvalCaseRepository.class);
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        LayerVersion live = version(7L, LayerVersionStatus.ACTIVE);
        LayerVersion merged = version(6L, LayerVersionStatus.MERGED);
        when(versions.findByUniverseIdOrderByVersionDesc(UNIVERSE)).thenReturn(List.of(live, merged));
        when(tests.countByVersionIdAndEvalProfile(7L, "teacher_a")).thenReturn(1L);
        EvalProfileService service = new EvalProfileService(textStore, tests, versions);

        assertThatThrownBy(() -> service.delete(UNIVERSE, "teacher_a"))
                .isInstanceOf(BusinessException.class);
        service.delete(UNIVERSE, "teacher_b");
        verify(textStore).deleteByField(TextStoreEntityType.EVAL_PROFILE, "10", "teacher_b");
        verify(textStore, never()).deleteByField(TextStoreEntityType.EVAL_PROFILE, "10", "teacher_a");
        verify(tests, never()).countByVersionIdAndEvalProfile(eq(6L), any());
    }

    private static LayerVersion version(Long id, LayerVersionStatus status) {
        LayerVersion v = mock(LayerVersion.class);
        when(v.getVersionId()).thenReturn(id);
        when(v.getStatus()).thenReturn(status);
        return v;
    }
}
