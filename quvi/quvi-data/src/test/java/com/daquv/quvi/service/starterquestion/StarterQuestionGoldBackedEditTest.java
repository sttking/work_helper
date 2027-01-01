package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.universe.UniverseScopeGuard;

import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldCase;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — gold 가 뒷받침하는 Starter Question 의 문구는 Starter Question 화면에서 고치지 않는다. 그 문구는
 * gold 의 발화이고, gold 를 고친 merge 를 따라 바뀐다. 뒷받침이 없는 문항은 그대로 고친다. 뒷받침을 되짚지 못하면 쓰기는 막힌다.
 *
 * Rule: SQ-I13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StarterQuestionGoldBackedEditTest {

    private static final Long UNIVERSE = 3L;

    @Mock private StarterQuestionRepository repository;
    @Mock private SettingService settingService;
    @Mock private UniverseScopeGuard scopeGuard;
    @Mock private GoldEvalCaseLookupService goldEvalCaseLookupService;
    @Mock private UniverseRepository universeRepository;
    @InjectMocks private StarterQuestionService starterQuestionService;

    @BeforeEach
    void setUp() {
        when(repository.save(any(StarterQuestion.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void aBackedQuestionIsNotEditedHere() {
        StarterQuestion backed = stored(1L, "지점별 매출");
        when(goldEvalCaseLookupService.byQuestion(eq(UNIVERSE), any()))
                .thenReturn(Map.of("지점별 매출", new GoldCase(11, 4, "지점별 매출", true)));

        assertThatThrownBy(() -> starterQuestionService.edit(UNIVERSE, 1L, "지점별 매출 알려줘"))
                .isInstanceOf(BusinessException.class);
        assertThat(backed.getQuestion()).isEqualTo("지점별 매출");
    }

    @Test
    void aQuestionWithoutGoldIsEdited() {
        StarterQuestion typed = stored(2L, "직접 적은 질문");
        when(goldEvalCaseLookupService.byQuestion(eq(UNIVERSE), any())).thenReturn(Map.of());

        starterQuestionService.edit(UNIVERSE, 2L, "직접 고친 질문");

        assertThat(typed.getQuestion()).isEqualTo("직접 고친 질문");
    }

    @Test
    void anEditIsRefusedWhenBackingCannotBeChecked() {
        StarterQuestion question = stored(3L, "질문");
        when(goldEvalCaseLookupService.byQuestion(eq(UNIVERSE), any()))
                .thenThrow(new IllegalStateException("text_store 읽기 실패"));

        assertThatThrownBy(() -> starterQuestionService.edit(UNIVERSE, 3L, "고친 질문"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(question.getQuestion()).isEqualTo("질문");
    }

    private StarterQuestion stored(Long id, String body) {
        StarterQuestion entity = StarterQuestion.builder().universeId(UNIVERSE).question(body).sortOrder(0).build();
        ReflectionTestUtils.setField(entity, "starterQuestionId", id);
        when(repository.findById(id)).thenReturn(Optional.of(entity));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(UNIVERSE))
                .thenReturn(List.of(entity));
        return entity;
    }
}
