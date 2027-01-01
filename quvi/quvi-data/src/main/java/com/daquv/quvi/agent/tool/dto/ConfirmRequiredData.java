package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.dto.decision.DecisionEarlierExchangeDto;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.service.analysisreview.AnalysisReview;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.i18n.UiLanguage;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 실행 전 확인 요구 — 화면이 확인창을 띄우는 자리에서 첫 호출이 돌려주는 한 모양. 아무것도 저장하지 않았고, 콘솔은
 * impact 와 함께 확인 카드를 세운다. 쓰는 것은 그 카드를 누른 사람뿐이고 agent 는 다시 불러 적용할 수 없다.
 * 확인을 받는 도구는 모두 이것을 쓴다 — Column Label 저장소 쓰기도.
 *
 * @param card 카드의 [적용] 이 그 사람으로 다시 실행할 호출. 카드를 그릴 화면이 없는 표면(MCP)이면 null
 * @param secretFields 사람이 카드의 입력창에서 값을 넣어야 [적용] 이 서는 비밀 칸. 없으면 null — 값은 카드 인자에 실리지 않는다
 * @param warning 누르기 전에 사람이 읽어야 하는 경고 — 화면이 저장 전에 묻는 확인과 같은 말이다. 없으면 null
 * @param previews 누르면 될 값이 표본에 어떻게 걸리는지 — 저장도 실행도 하지 않고 본 것. 없으면 null
 * @param affectedTests 삭제가 닿는 Eval Case — 편집 응답의 그것과 같은 판정이다. 가리지 못했거나 삭제가 아니면 null
 * @param issues [적용]이 발급해 누른 사람에게만 한 번 보이는 비밀의 이름. 없으면 null
 * @param onBranch 설정 영역 카드가 쓰는 값이 Version 의 값인가 — 그러면 [적용] 은 대화의 Branch 에 쓰고 main 은 병합해야 바뀐다.
 *                 설정 영역 카드가 아니면 null
 * @param leftOut 사람이 골랐지만 [적용] 이 건드리지 않는 Column Label 저장소 행 — 카드가 까닭과 함께 보인다. 없으면 null
 * @param lead    누르면 무엇을 하는지 한 문장 — 카드의 첫 줄이고, 누를 사람의 언어다
 * @param says    그 뒤에 서는 말. 누를 사람의 언어다
 * @param secretNames 비밀 칸의 이름을 사람이 읽는 말로 — 칸 이름 → 말
 */
public record ConfirmRequiredData(
        String message,
        boolean applied,
        boolean confirmRequired,
        List<String> targets,
        @JsonInclude(JsonInclude.Include.NON_NULL) String newName,
        @JsonInclude(JsonInclude.Include.NON_NULL) String newLabel,
        Impact impact,
        @JsonInclude(JsonInclude.Include.NON_NULL) ConfirmCard card,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReviewPreview review,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Change> changes,
        @JsonInclude(JsonInclude.Include.NON_NULL) PickPreview picks,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> secretFields,
        @JsonInclude(JsonInclude.Include.NON_NULL) String warning,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Preview> previews,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> issues,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean onBranch,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<LeftOut> leftOut,
        String lead,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> says,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> secretNames) {

    private static final String SL_SCREEN = "Semantic Layer screen";
    private static final String CONVERSATION_SCREEN = "console conversation screen";

    private static ConfirmRequiredData asking(CardSpeech speech, String message, List<String> targets, Impact impact,
                                              ConfirmCard card, List<Change> changes) {
        return new ConfirmRequiredData(message, false, true, targets, null, null, impact, card, null, changes, null,
                null, speech.warning() == null ? null : speech.warning().here(), null, null, null, null, null,
                speech.lead().here(), speech.says(), null);
    }

    private ConfirmRequiredData naming(String newerName, String newerLabel) {
        return new ConfirmRequiredData(message, applied, confirmRequired, targets, newerName, newerLabel, impact, card,
                review, changes, picks, secretFields, warning, previews, affectedTests, issues, onBranch, leftOut, lead,
                says, secretNames);
    }

    private ConfirmRequiredData previewing(List<Preview> shown, AffectedTests tests) {
        return new ConfirmRequiredData(message, applied, confirmRequired, targets, newName, newLabel, impact, card,
                review, changes, picks, secretFields, warning, shown, tests, issues, onBranch, leftOut, lead, says,
                secretNames);
    }

    private ConfirmRequiredData judging(ReviewPreview reviewed, PickPreview picked) {
        return new ConfirmRequiredData(message, applied, confirmRequired, targets, newName, newLabel, impact, card,
                reviewed, changes, picked, secretFields, warning, previews, affectedTests, issues, onBranch, leftOut,
                lead, says, secretNames);
    }

    private static final Impact NO_IMPACT = new Impact(null, null, null, null, null, null);

    /**
     * 표본 하나하나에 누르면 될 값을 건 결과 — 사람이 [적용] 전에 본다.
     *
     * @param title 무엇을 어디에 걸어 봤는지, 그리고 몇 건 중 몇 건을 보이는지
     * @param rows  표본마다 {@code from} 이 지금, {@code to} 가 누른 뒤
     */
    public record Preview(String title, List<Change> rows) {}

    /**
     * Semantic Layer 정의 중 카드로만 바뀌는 칸(Access Rule·Masking·키 이름) — Branch 에 쓰고, 바뀌는 칸마다 지금 값과 누르면 될
     * 값이 {@code changes} 에, 표본에 걸어 본 결과가 {@code previews} 에 든다.
     */
    public static ConfirmRequiredData forDefinition(String target, List<Change> changes, List<Preview> previews,
                                                    CardSpeech speech, ToolState state, String toolName, Object args) {
        return screenCard(speech, List.of(target), changes, SL_SCREEN, state, toolName, args).previewing(previews, null);
    }

    // 영향 갈래가 없는 카드 — 바뀌는 것은 표가 다 말한다.
    private static ConfirmRequiredData screenCard(CardSpeech speech, List<String> targets, List<Change> changes,
                                                  String screen, ToolState state, String toolName, Object args) {
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(speech, message(NO_IMPACT, speech.english(), card, screen), targets, NO_IMPACT, card, changes);
    }

    /**
     * 분석 답변 리뷰 카드가 보이는 것 — 어느 turn 에 무엇이 남는지, 그리고 갈아 끼워지는 앞 기록.
     *
     * @param question 그 turn 의 질문 앞부분. 읽지 못하면 null
     * @param replaces 이 turn 에 이미 있는 기록 — 카드를 누르면 이것이 이 기록으로 바뀐다. 없으면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewPreview(String workflowId, String question, AnalysisReview review, AnalysisReview replaces) {}

    /**
     * 빈 갈래는 null 이라 응답에서 빠진다 — 빈 목록을 단 갈래는 agent 가 "무언가 지워진다" 고 읽는다.
     *
     * @param accessRules 숨기는 컬럼을 쓰는 Access Rule — 고치지 않고 남아, 고칠 때까지 규칙 결함이 된다
     * @param unanalyzed  참조를 분석하지 못했는데 본문이 대상 이름을 담은 expression·join — 지우거나 고치지 않는다
     * @param columnLabels Column Label 저장소 쓰기가 거절하거나(내림) 새 라벨 뒤로 미는(지정) 그 열의 ACTIVE 라벨
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Impact(Group deleted, Group rewritten, Group kept, List<String> accessRules,
                         List<String> unanalyzed, List<ColumnLabelRow> columnLabels) {}

    /** descriptions 는 설명이 붙은 자리다 — {@code TABLE TB_A}·{@code COLUMN TB_A.COL}·{@code EXPRESSION <name>}. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Group(List<String> expressions, List<String> joins, List<String> descriptions) {}

    /**
     * 숨김 — 함께 지워지는 expression·join 은 deleted, 대상을 인용한 설명은 고치지 않고 kept.
     *
     * @param speech {@code forAgent} 는 deleted 가 있을 때만 message 에 붙는다
     */
    public static ConfirmRequiredData forHide(List<String> targets, List<Change> changes, CascadeDeletePreviewDto preview,
                                              CardSpeech speech, ToolState state, String toolName, Object args) {
        Impact impact = deleteImpact(preview);
        CardSpeech said = impact.deleted() != null ? speech : speech.forAgent(null);
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(said, message(impact, said.english(), card, SL_SCREEN), targets, impact, card, changes);
    }

    /**
     * 삭제 — 함께 지워지는 것과, 그 삭제가 닿는 Eval Case.
     *
     * @param speech {@code forAgent} 는 deleted 가 있을 때만 message 에 붙는다
     * @param tests  가리지 못했으면 null — message 가 전체를 돌라고 말한다
     */
    public static ConfirmRequiredData forDelete(List<String> targets, CascadeDeletePreviewDto preview,
                                                AffectedTests tests, CardSpeech speech, ToolState state,
                                                String toolName, Object args) {
        Impact impact = deleteImpact(preview);
        CardSpeech said = impact.deleted() != null ? speech : speech.forAgent(null);
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(said, message(impact, joined(said.english(), testsNote(tests)), card, SL_SCREEN), targets, impact,
                card, targets.stream().map(Change::deleted).toList()).previewing(null, tests);
    }

    /**
     * semantic table 삭제 — 함께 지워지는 것이 없어도 선다. 그 table 자체가 지워지므로 {@code speech} 는 늘 message 에 다 붙는다.
     *
     * @param tests 가리지 못했으면 null — message 가 전체를 돌라고 말한다
     */
    public static ConfirmRequiredData forTableDelete(String target, CascadeDeletePreviewDto preview, AffectedTests tests,
                                                     CardSpeech speech, ToolState state, String toolName, Object args) {
        Impact impact = deleteImpact(preview);
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(speech, message(impact, joined(speech.english(), testsNote(tests)), card, SL_SCREEN),
                List.of(target), impact, card, List.of(Change.deleted(target))).previewing(null, tests);
    }

    // 삭제는 Eval Case 를 고치지 않는다 — 그 Gold SQL 이 지운 것을 쓰면 답이 바뀌거나 실패하고, 그것을 고칠지 지울지는 사람이
    // 정한다. 그래서 agent 에게는 누른 뒤 돌릴 범위를 말한다. 비어 있으면 말할 것이 없다.
    private static String testsNote(AffectedTests tests) {
        if (tests == null) {
            return "Which Eval Cases this deletion reaches could not be told, so affectedTests is absent: once it is"
                    + " applied, run every case.";
        }
        if (tests.evalCaseIds().isEmpty()) return null;
        return "The Eval Cases in affectedTests have Gold SQL that uses what this deletes; the deletion does not change"
                + " them, but their results may change, and one whose Gold SQL names a deleted table or column fails"
                + " until someone fixes it. Once it is applied, run them.";
    }

    private static String joined(String a, String b) {
        if (a == null) return b;
        return b == null ? a : a + " " + b;
    }

    private static Impact deleteImpact(CascadeDeletePreviewDto preview) {
        List<String> rules = accessRules(preview.getAccessRules());
        return new Impact(
                group(names(preview.getExpressions()), names(preview.getJoins()), List.of()),
                null,
                group(List.of(), List.of(), describedBy(preview.getDescriptions())),
                rules.isEmpty() ? null : rules,
                unanalyzed(preview), null);
    }

    /** rename — 이름을 쓴 expression·join 과 인용한 설명이 모두 새 이름으로 다시 쓰인다. */
    public static ConfirmRequiredData forRename(String target, String newName, CascadeDeletePreviewDto preview,
                                                ToolState state, String toolName, Object args) {
        Impact impact = new Impact(null,
                group(names(preview.getExpressions()), names(preview.getJoins()),
                        describedBy(preview.getDescriptions())),
                null, null, unanalyzed(preview), null);
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(CardSpeech.of(Said.of("lead.rename", "target", target, "name", newName)),
                message(impact, null, card, SL_SCREEN), List.of(target), impact, card,
                List.of(Change.of("name", target, newName))).naming(newName, null);
    }

    /**
     * Column Label 저장소 쓰기 — Branch 가 없어 Universe 전체에 바로 반영된다. 지정이 운영자가 앞서 세운 행의 문구를 고쳐
     * 쓰면 그 행은 {@code changes} 에 지금 문구 → 새 문구로 서고, 새 라벨 뒤로 밀리는 행만 impact.columnLabels 에 남는다.
     *
     * @param newLabel null 이면 쓰는 라벨을 내린다
     * @param reworded 지정이 문구를 고쳐 쓸 행({@code ColumnLabelManagementService#pinTarget}). 새 행을 더하거나 내리면 null
     * @param displayType 더할 새 행의 Display Type. 앞선 행의 것을 이어받거나 새 행을 더하지 않으면 null
     */
    public static ConfirmRequiredData forColumnLabel(String column, String newLabel, List<ColumnLabelRow> active,
                                                     ColumnLabelRow reworded, String displayType, ToolState state,
                                                     String toolName, Object args) {
        List<ColumnLabelRow> aside = reworded == null ? active
                : active.stream().filter(r -> !reworded.id().equals(r.id())).toList();
        List<Change> changes = new ArrayList<>();
        Impact impact = new Impact(null, null, null, null, null, aside.isEmpty() ? null : aside);
        Said lead;
        Said effect;
        if (newLabel == null) {
            lead = Said.of("lead.columnLabel.takeDown", "column", column);
            effect = Said.of("effect.columnLabel.takeDown");
            active.forEach(r -> changes.add(Change.of("columnLabel", r.label(), CardValue.word("value.takenDown"))));
        } else {
            lead = Said.of("lead.columnLabel.set", "column", column, "label", newLabel);
            effect = Said.of(reworded != null ? "effect.columnLabel.reworded" : "effect.columnLabel.set");
            changes.add(Change.of("columnLabel", reworded == null ? null : reworded.label(), newLabel));
            if (displayType != null) {
                changes.add(Change.of("displayType", null, CardValue.code("displayType", displayType)));
            }
        }
        CardSpeech speech = CardSpeech.of(lead, effect).forAgent(impact.columnLabels() == null ? null : newLabel == null
                ? "impact.columnLabels lists the ACTIVE labels it rejects."
                : "It goes ahead of the ACTIVE labels in impact.columnLabels.");
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        return asking(speech, message(impact, speech.english(), card, "Column Label screen"), List.of(column), impact,
                card, changes).naming(null, newLabel);
    }

    /**
     * Column Label 저장소 행의 일괄 승인·거절·비활성 — 영향 갈래가 없고, 바뀌는 행마다 지금 상태와 누르면 될 상태가
     * {@code changes} 에, 바뀌지 않는 행과 id 가 {@code leftOut} 에 든다.
     */
    public static ConfirmRequiredData forColumnLabelBulk(List<String> columns, List<Change> changes,
                                                         List<LeftOut> untouched, CardSpeech speech,
                                                         ToolState state, String toolName, Object args) {
        ConfirmRequiredData c = screenCard(speech, columns, changes, "Column Label screen", state, toolName, args);
        return new ConfirmRequiredData(c.message, false, true, c.targets, null, null, c.impact, c.card, null, c.changes,
                null, null, c.warning, null, null, null, null, untouched, c.lead, c.says, null);
    }

    /**
     * 일괄 연산이 그대로 두는 id 하나.
     *
     * @param target 그 행의 column · 문구. 이 Universe 의 행이 아니면 null
     * @param status 그 연산이 받지 않는 지금 상태. 이 Universe 의 행이 아니면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LeftOut(Long id, String target, String status) {}

    /**
     * 분석 답변 리뷰 기록 — Version 이 아니라 turn 에 남아서 영향 갈래가 없다. 이미 기록이 있으면 갈아 끼우는 것이 카드에 보인다.
     */
    public static ConfirmRequiredData forAnalysisReview(String workflowId, String question, AnalysisReview review,
                                                        AnalysisReview replaces, ToolState state,
                                                        String toolName, Object args) {
        CardSpeech speech = CardSpeech.of(Said.of("lead.analysisReview"), replaces == null ? null
                : Said.of("effect.analysisReview.replaces", "reviewer", replaces.reviewer(), "at",
                        replaces.recordedAt()));
        return screenCard(speech, List.of(workflowId), null, CONVERSATION_SCREEN, state, toolName, args)
                .judging(new ReviewPreview(workflowId, question, review, replaces), null);
    }

    /**
     * 카드의 표 한 줄 — 무엇이, 지금 값에서, 어떤 값으로. {@code target}·{@code from}·{@code to} 는 agent 가 읽는 저장된 그대로의 값이고
     * 사람에게는 {@code shown} 이 선다.
     *
     * @param from 지금 값. 없으면 null
     * @param kept 바뀌지 않는 줄 — 카드가 접어 싣는다. 아니면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Change(String target, String from, String to, Shown shown, Boolean kept) {

        public Change {
            Objects.requireNonNull(shown, "a row a person reads needs its words");
        }

        /**
         * @param item 바뀌는 칸 — 이름은 {@code item.<item>} 이 말한다
         * @param from 지금 값 — {@link CardValue#of} 가 받는 것. 없으면 null
         * @throws IllegalArgumentException 그 칸의 이름이 문구 파일에 없다
         */
        public static Change of(String item, Object from, Object to) {
            return named(item, Said.of("item." + item), from, to);
        }

        /** 사람이 읽는 이름을 따로 주는 줄 — 고객의 것(질문·Column·사람)이 항목이거나, 이름에 그것이 끼는 자리. */
        public static Change named(Said name, Object from, Object to) {
            return named(name.english(), name, from, to);
        }

        /** @param target agent 가 읽는 칸 이름 — 영역의 필드 이름이거나 {@code name} 의 영어다 */
        public static Change named(String target, Said name, Object from, Object to) {
            return named(target, name, from, to, CardWords.language());
        }

        /** @param language 카드를 읽을 사람의 언어를 부르는 쪽이 이미 아는 자리 */
        public static Change named(String target, Said name, Object from, Object to, UiLanguage language) {
            CardValue was = CardValue.of(from);
            CardValue will = CardValue.of(to);
            return new Change(target, was.raw(), will.raw(), new Shown(name.in(language), was.in(language),
                    will.in(language), was.coded() ? was.raw() : null, will.coded() ? will.raw() : null), null);
        }

        public static Change deleted(String target) {
            return named(Said.data(target), CardValue.word("value.exists"), CardValue.word("value.deleted"));
        }

        public Change unchanged() {
            return new Change(target, from, to, shown, true);
        }
    }

    /**
     * 표 한 줄을 사람이 읽는 말로 — 카드를 읽을 사람의 언어로 이미 옮겼다.
     *
     * @param rawFrom {@code from} 이 가린 저장된 값. 가린 것이 없으면 null
     * @param rawTo   {@code to} 가 가린 저장된 값. 가린 것이 없으면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Shown(String name, String from, String to, String rawFrom, String rawTo) {}

    /**
     * 답 고르기 카드 — 사람이 예제마다 선택지를 고른다. {@code proposed} 가 null 인 행은 고른 것 없이 열린다.
     *
     * @param choices 이 node 의 선택지 — 카드의 고르는 칸
     * @param turn    차 있으면 그 turn 의 후보 모두를 한꺼번에 답하는 카드다 — 행마다 「고른 것 없음」이 없고, 첫 선택지로 두지 않은 후보는
     *                둘째를 받는다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PickPreview(String node, List<String> choices, List<PickRow> rows, String turn) {}

    /**
     * @param input    판정 입력 — 사람이 답을 고르는 근거라 카드에 함께 보인다. 읽지 못하면 null
     * @param reference 그 turn 이 낸 판정 — 답을 고르기 전 가리는 예제는 null
     * @param proposed agent 가 제안한 답. 가리는 예제는 늘 null
     * @param earlierExchanges ANALYSIS_INTENT 만 — Training Run 이 그 예제 앞에 붙이는 앞 교환, 빈 목록이면 질문만으로 그린다. 그 밖은 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PickRow(Long id, String itemName, String source, String current, String reference, String proposed,
                          Object input, List<DecisionEarlierExchangeDto> earlierExchanges) {}

    /**
     * Decision Training 의 확인 — 답 고르기·head 두기·판정 방식·head 지우기. 영향 갈래가 없고, 바뀌는 값은 {@code changes} 나
     * {@code picks} 가 든다.
     */
    public static ConfirmRequiredData forDecision(List<String> targets, List<Change> changes, PickPreview picks,
                                                  CardSpeech speech, ToolState state, String toolName, Object args) {
        return screenCard(speech, targets, changes, CONVERSATION_SCREEN, state, toolName, args).judging(null, picks);
    }

    /** Universe 자체의 연산 — Version 밖이라 영향 갈래가 없고, 바뀌는 값은 {@code changes} 가 든다. */
    public static ConfirmRequiredData forUniverse(List<String> targets, List<Change> changes, CardSpeech speech,
                                                  ToolState state, String toolName, Object args) {
        return screenCard(speech, targets, changes, "Universes screen", state, toolName, args);
    }

    /** Detection 처리 — Version 밖이라 영향 갈래가 없고, 바뀌는 상태는 {@code changes} 가 든다. */
    public static ConfirmRequiredData forDetection(String target, List<Change> changes, CardSpeech speech,
                                                   ToolState state, String toolName, Object args) {
        return screenCard(speech, List.of(target), changes, "Prospector screen", state, toolName, args);
    }

    /** Query Guard 의 연산 — DB Source 의 행이라 영향 갈래가 없고, 바뀌는 값은 {@code changes} 가 든다. */
    public static ConfirmRequiredData forQueryGuard(List<String> targets, List<Change> changes, CardSpeech speech,
                                                    ToolState state, String toolName, Object args) {
        return screenCard(speech, targets, changes, "Query Guard screen", state, toolName, args);
    }

    /** Issue 의 답·댓글 — Version 밖이라 영향 갈래가 없고, 바뀌는 것은 {@code changes} 가 든다. */
    public static ConfirmRequiredData forIssue(String target, List<Change> changes, CardSpeech speech,
                                               ToolState state, String toolName, Object args) {
        return screenCard(speech, List.of(target), changes, "Issue screen", state, toolName, args);
    }

    /** Version 의 설정 — 영향 갈래가 없고, 바뀌는 칸마다 지금 값과 누르면 될 값이 {@code changes} 에 든다. */
    public static ConfirmRequiredData forSettings(List<Change> changes, CardSpeech speech, ToolState state,
                                                  String toolName, Object args) {
        return screenCard(speech, changes.stream().map(Change::target).toList(), changes, "Settings screen", state,
                toolName, args);
    }

    /**
     * 설정 영역 하나의 바꿈 — 영향 갈래가 없고, 바뀌는 칸마다 지금 값과 누르면 될 값이 {@code changes} 에, 사람이 넣을 비밀 칸이
     * {@code secretFields} 에 든다.
     *
     * @param issues   [적용]이 발급해 누른 사람에게만 보이는 비밀 — 그 카드는 MCP 에서 링크로 열린다
     * @param onBranch 영역의 값이 Version 의 값이라 [적용] 이 대화의 Branch 에 쓰는가
     */
    public static ConfirmRequiredData forSettingArea(String target, List<Change> changes, List<String> secretFields,
                                                     List<String> issues, CardSpeech speech, String screen,
                                                     boolean onBranch, ToolState state, String toolName, Object args) {
        ConfirmCard card = ConfirmCard.of(state, toolName, args);
        String hint = speech.english();
        if (!secretFields.isEmpty()) {
            hint = joined(hint, "The card also asks the person to type " + String.join(", ", secretFields) + " into its "
                    + "own input; you never see or pass those values, and Apply stays off until they are in.");
        }
        if (!issues.isEmpty()) {
            hint = joined(hint, "Applying issues " + String.join(", ", issues) + ", shown once to the person on the "
                    + "card; you learn only that it was issued.");
        }
        Map<String, String> names = new LinkedHashMap<>();
        Stream.concat(secretFields.stream(), issues.stream()).forEach(f -> names.put(f, Said.of("item." + f).here()));
        ConfirmRequiredData c = asking(speech, message(NO_IMPACT, hint, card, screen, !state.hasScreenForCards()),
                List.of(target), NO_IMPACT, card, changes);
        return new ConfirmRequiredData(c.message, false, true, c.targets, null, null, c.impact, card, null, changes, null,
                secretFields.isEmpty() ? null : secretFields, c.warning, null, null, issues.isEmpty() ? null : issues,
                onBranch, null, c.lead, c.says, names);
    }

    /**
     * 화면 하나의 연산 — 영향 갈래가 없고, 바뀌는 값은 {@code changes} 가 든다.
     *
     * @param screen 카드를 그릴 화면이 없는 표면에서 사람이 대신 할 화면
     */
    public static ConfirmRequiredData forScreenOperation(List<String> targets, List<Change> changes, CardSpeech speech,
                                                         String screen, ToolState state, String toolName,
                                                         Object args) {
        return screenCard(speech, targets, changes, screen, state, toolName, args);
    }

    /**
     * Physical Table 을 들이는 것 — DB·DDL 에서 Semantic Table 여럿을 대화의 Branch 에. 영향 갈래가 없고, 무엇이 더해지고 바뀌고 함께
     * 지워지는지는 {@code changes} 가 든다.
     */
    public static ConfirmRequiredData forTableImport(List<String> targets, List<Change> changes, CardSpeech speech,
                                                     ToolState state, String toolName, Object args) {
        return screenCard(speech, targets, changes, SL_SCREEN, state, toolName, args);
    }

    // message 는 있는 갈래만 말한다 — 빈 갈래를 말하면 운영자는 지워지지 않을 것이 지워진다고 듣는다.
    private static String message(Impact impact, String hint, ConfirmCard card, String screen) {
        return message(impact, hint, card, screen, false);
    }

    /** @param unattended 사람 없이 연 turn — 그래도 선 카드는 누를 사람이 대화를 열 때까지 기다린다 */
    private static String message(Impact impact, String hint, ConfirmCard card, String screen, boolean unattended) {
        StringBuilder sb = new StringBuilder(
                "Not applied — nothing in this call was saved, including the other values passed.");
        if (impact.deleted() != null) {
            sb.append(" Applying it also deletes the expressions and joins in impact.deleted.");
        }
        if (impact.rewritten() != null) {
            sb.append(" Applying it rewrites the expressions, joins and descriptions in impact.rewritten to use the"
                    + " new name.");
        }
        if (impact.kept() != null) {
            sb.append(" The descriptions in impact.kept cite the target as [[...]] and stay as written; fix those"
                    + " citations after applying if they should change.");
        }
        if (impact.accessRules() != null) {
            sb.append(" The Access Rules in impact.accessRules use these columns and are not changed: until someone"
                    + " fixes them, a mandatory or column rule makes every query on the table refused as a rule"
                    + " defect, and a best_effort rule is skipped.");
        }
        if (impact.unanalyzed() != null) {
            sb.append(" The expressions and joins in impact.unanalyzed could not be analyzed and name the target"
                    + " somewhere in their body: whether they reference it is unknown, so applying it neither deletes"
                    + " nor rewrites them. The operator has to check and fix them by hand.");
        }
        if (hint != null) sb.append(' ').append(hint);
        if (card != null && unattended) {
            sb.append(" Nobody is present in this turn, so the card waits in this conversation until a person who may"
                    + " apply it opens the conversation and presses Apply — you cannot apply it. Do not call again to"
                    + " apply it: say in your result what the card changes and that it waits there, and do not report"
                    + " it as applied.");
        } else if (card != null) {
            sb.append(" A card with this impact now stands in front of the operator, and only their press on it applies"
                    + " it — you cannot. Do not call again to apply it and do not ask for agreement in words: tell them"
                    + " what the card changes and that they apply or cancel it there. What they chose, and what came of"
                    + " it, comes back to you as their next message; do not report it as applied before then.");
        } else {
            sb.append(" This channel has no screen for the confirmation card, so it cannot be applied from here: a"
                    + " person applies it on the " + screen + ". Do not call again to apply it.");
        }
        return sb.toString();
    }

    private static Group group(List<String> expressions, List<String> joins, List<String> descriptions) {
        if (expressions.isEmpty() && joins.isEmpty() && descriptions.isEmpty()) return null;
        return new Group(expressions, joins, descriptions);
    }

    private static List<String> describedBy(List<CascadeDeletePreviewDto.DependentEntity> deps) {
        if (deps == null) return List.of();
        return deps.stream().map(d -> d.getKind() + " " + d.getName()).toList();
    }

    private static List<String> accessRules(List<CascadeDeletePreviewDto.AffectedAccessRule> rules) {
        if (rules == null) return List.of();
        return rules.stream().map(r -> r.getType() + " " + r.getEnforcement() + ": " + r.getExpression()).toList();
    }

    private static List<String> unanalyzed(CascadeDeletePreviewDto preview) {
        List<String> out = describedBy(preview.getUnanalyzed());
        return out.isEmpty() ? null : out;
    }

    private static List<String> names(List<CascadeDeletePreviewDto.DependentEntity> deps) {
        if (deps == null) return List.of();
        return deps.stream().map(CascadeDeletePreviewDto.DependentEntity::getName).toList();
    }
}
