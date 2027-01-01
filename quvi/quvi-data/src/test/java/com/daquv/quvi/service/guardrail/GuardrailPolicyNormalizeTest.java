package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 저장 문서가 어떤 탐지기에서도 같은 모양이 되도록 규칙을 정리하고, 말이 안 되는 조합은 저장 전에 거절한다.
 *
 * Rule: GR-I3, GR-I5, GR-I12
 */
class GuardrailPolicyNormalizeTest {

    private static GuardrailRule rule(GuardrailRule.Direction d, GuardrailRule.Detector det, GuardrailRule.Action a,
                                      Integer limit, Integer window, List<String> patterns, List<String> kinds) {
        return new GuardrailRule(d, det, a, true, List.of(" AskData ", "AskData", ""), null, limit, window, patterns, null, kinds);
    }

    @Test
    void unusedFieldsAreClearedAndListsAreTrimmed() {
        GuardrailRule n = GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.HIDDEN_CONTENT, GuardrailRule.Action.FLAG, 99, 99, List.of("x"), List.of("PHONE")));
        assertThat(n.limit()).isNull();
        assertThat(n.windowSeconds()).isNull();
        assertThat(n.patterns()).isEmpty();
        assertThat(n.kinds()).isEmpty();
        assertThat(n.tools()).containsExactly("AskData");
        assertThat(n.fields()).isEmpty();
    }

    @Test
    void rateRuleIsInboundOnlyAndNeverMasks() {
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.OUTBOUND,
                GuardrailRule.Detector.RATE, GuardrailRule.Action.BLOCK, 5, 60, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.RATE, GuardrailRule.Action.MASK, 5, 60, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.RATE,
                GuardrailRule.Action.BLOCK, 5, null, null, null)).windowSeconds()).isEqualTo(60);
    }

    @Test
    void sqlStatementRuleNamesOnlyPersonInputToolsAndIsInboundAndNeverMasks() {
        GuardrailRule.Direction in = GuardrailRule.Direction.INBOUND;
        GuardrailRule.Detector sql = GuardrailRule.Detector.SQL_STATEMENT;
        GuardrailRule.Action block = GuardrailRule.Action.BLOCK;
        // tools 가 비면 agent 의 ExecuteSql 인자도 걸린다 — 넓은 이름도 같다.
        for (List<String> tools : List.of(List.<String>of(), List.of("*"), List.of("User*"), List.of("UserInput", "ExecuteSql"))) {
            assertThatThrownBy(() -> GuardrailPolicyService.normalize(new GuardrailRule(in, sql, block, true, tools, null,
                    null, null, null, null, null))).isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(new GuardrailRule(in, sql, GuardrailRule.Action.MASK, true,
                List.of("UserInput"), null, null, null, null, null, null))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(new GuardrailRule(GuardrailRule.Direction.OUTBOUND, sql,
                block, true, List.of("UserInput"), null, null, null, null, null, null))).isInstanceOf(BusinessException.class);

        GuardrailRule saved = GuardrailPolicyService.normalize(new GuardrailRule(in, sql, block, true,
                List.of("userinput", "quvi:AskData"), null, 9, 9, List.of("x"), "L", List.of("RRN")));
        assertThat(saved.tools()).containsExactly("userinput", "quvi:AskData");
        assertThat(saved.limit()).isNull();
        assertThat(saved.patterns()).isEmpty();
        assertThat(GuardrailPolicyService.starterRules().values())
                .noneMatch(r -> r.detector() == GuardrailRule.Detector.SQL_STATEMENT);
    }

    @Test
    void outboundSizeRuleNeverMasks() {
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.OUTBOUND,
                GuardrailRule.Detector.SIZE, GuardrailRule.Action.MASK, 4000, null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.OUTBOUND, GuardrailRule.Detector.SIZE,
                GuardrailRule.Action.BLOCK, 4000, null, null, null)).limit()).isEqualTo(4000);
        assertThat(GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.SIZE,
                GuardrailRule.Action.MASK, 4000, null, null, null)).limit()).isEqualTo(4000);
    }

    @Test
    void sizeNeedsALimit_denyNeedsAValidPattern_piiKindsMustBeKnown() {
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.SIZE, GuardrailRule.Action.FLAG, null, null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.DENY_PATTERN, GuardrailRule.Action.BLOCK, null, null, List.of("(bad"), null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.PII, GuardrailRule.Action.FLAG, null, null, null, List.of("PASSPORT"))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void labelBelongsToDenyPatternOnly_andIsCleaned() {
        GuardrailRule deny = new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.DENY_PATTERN,
                GuardrailRule.Action.MASK, true, List.of(), List.of(), null, null, List.of("\\d{3}-\\d{2}-\\d{6}"), " 계좌번호 ",
                List.of());
        assertThat(GuardrailPolicyService.normalize(deny).label()).isEqualTo("계좌번호");

        GuardrailRule pii = new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII,
                GuardrailRule.Action.MASK, true, List.of(), List.of(), null, null, List.of(), "계좌번호", List.of());
        assertThat(GuardrailPolicyService.normalize(pii).label()).isNull();

        GuardrailRule reserved = new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.DENY_PATTERN,
                GuardrailRule.Action.MASK, true, List.of(), List.of(), null, null, List.of("abc"), "SIZE", List.of());
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(reserved)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aRegexThatBlowsUpOnLongInputIsRefusedAtSave() {
        assertThatThrownBy(() -> GuardrailPolicyService.normalize(rule(GuardrailRule.Direction.INBOUND,
                GuardrailRule.Detector.DENY_PATTERN, GuardrailRule.Action.BLOCK, null, null, List.of("(a+)+$"), null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void starterRulesAreAllFlagSoTheyChangeNoCall() {
        assertThat(GuardrailPolicyService.starterRules().values())
                .allMatch(r -> r.action() == GuardrailRule.Action.FLAG)
                .anyMatch(r -> r.direction() == GuardrailRule.Direction.OUTBOUND
                        && r.detector() == GuardrailRule.Detector.HIDDEN_CONTENT)
                // injection is judged on the model server's reading of the prompt, not by a phrase list (GR-I13)
                .anyMatch(r -> r.detector() == GuardrailRule.Detector.PREFILL_JUDGE);
    }
}
