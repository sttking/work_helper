package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.expr.SqlExprNormalizer;

/**
 * editExpression·editJoin 의 name·expr 인자를 저장본과 비교한 결과와 no-op 거부 문구. 두 도구가 이 한 곳을 쓴다 —
 * 한쪽만 어긋나면 그 도구에서 같은 편집 무한 재제출이 돌아온다.
 *
 * @param newName 비었거나 공백뿐인 인자는 null — 바꾸지 않는다는 뜻
 * @param newExpr 비었거나 공백뿐인 인자는 null — 바꾸지 않는다는 뜻
 */
record ExprEditDiff(String newName, String newExpr, boolean nameChanged, boolean exprChanged) {

    static ExprEditDiff of(String argName, String argExpr, String beforeName, String beforeExpr) {
        String newName = (argName != null && !argName.isBlank()) ? argName.trim() : null;
        String newExpr = (argExpr != null && !argExpr.isBlank()) ? argExpr.trim() : null;
        boolean nameChanged = newName != null && !SemanticIdentityHelper.nameEquals(newName, beforeName);
        // expr 은 SqlExprNormalizer 를 거쳐 비교한다 — 주석 글자는 정규형에도 남아 주석만 고친 편집도 변경으로 본다.
        boolean exprChanged = newExpr != null
                && !SqlExprNormalizer.normalize(newExpr).equals(SqlExprNormalizer.normalize(beforeExpr));
        return new ExprEditDiff(newName, newExpr, nameChanged, exprChanged);
    }

    /**
     * 현재 저장된 name·expr 을 그대로 보여줘 LLM 이 "내 제출 == 저장본"임을 확인하게 한다. 추가/제거하려던 문구가 아래
     * 현재 값에 없으면 다른 대상을 편집 중이거나 이미 올바른 상태이므로, 같은 편집을 재제출하지 말고 다른 곳을 조사하도록
     * 유도한다.
     *
     * @param kind 메시지에 그대로 쓰이는 대상 이름 — {@code "expression"} 또는 {@code "join"}
     */
    static String noOpMessage(String kind, String currentName, String currentExpr) {
        return "No change applied — the submitted values already match the registered " + kind + " "
                + "(nothing was written). If the text you intend to add/remove is not present "
                + "below, you are likely editing a different " + kind + ". If it is already correct, do NOT "
                + "re-submit the same edit — investigate elsewhere (other expressions/joins, or the "
                + "generated SQL itself).\n"
                + "--- current name ---\n" + currentName + "\n"
                + "--- current expr ---\n" + currentExpr;
    }
}
