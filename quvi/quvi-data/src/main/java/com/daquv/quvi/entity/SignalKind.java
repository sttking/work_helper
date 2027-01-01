package com.daquv.quvi.entity;

/**
 * {@link SignalEvent} 로 쌓이는 사건의 종류. <b>부호와 자기부담 여부를 이 값이 소유한다</b> — 둘 다 컬럼이 아니다.
 * 해석은 코드가 바꿀 수 있어야 하고 이미 적힌 사건은 바뀌면 안 되기 때문이다.
 *
 * <p>계약: <b>값을 지우거나 이름을 바꾸지 않는다.</b> {@code SignalEvent} 는 과거 사건이라 옛 행이 못 읽히게 된다.
 * 더 이상 세지 않기로 한 종류는 정책의 가중치 표에서 빼는 것으로 은퇴시킨다.
 */
public enum SignalKind {

    // 은퇴 — 기록하는 경로가 없고 세지도 않는다. 검수자의 판정은 신호가 아니다. 옛 행이 있을 수 있어 값만 남긴다.
    OPERATOR_APPROVED(SignalPolarity.POSITIVE, false),
    OPERATOR_REJECTED(SignalPolarity.NEGATIVE, false),
    OPERATOR_RECLASSIFIED(SignalPolarity.NEGATIVE, false),

    /** 사용자가 그 turn 의 SQL 을 <b>그대로</b> 이름 붙여 저장했다. */
    SAVED_SQL(SignalPolarity.POSITIVE, true),

    /**
     * 사용자가 그 turn 의 SQL 을 <b>고쳐서</b> 저장했다 — 부정은 기계가 낸 문장에 대한 것이고,
     * 고친 문장 자체는 신호가 아니라 저장물(Saved SQL)에 실물로 있다.
     */
    SAVED_SQL_EDITED(SignalPolarity.NEGATIVE, true),

    /** 사용자가 그 turn 의 결과를 <b>그대로</b> 보고서 데이터셋으로 실어 갔다. */
    REPORT_DATASET(SignalPolarity.POSITIVE, true),

    /** 사용자가 그 turn 의 SQL 을 고쳐서 보고서 데이터셋으로 실어 갔다. */
    REPORT_DATASET_EDITED(SignalPolarity.NEGATIVE, true);

    private final SignalPolarity polarity;
    private final boolean selfBorne;

    SignalKind(SignalPolarity polarity, boolean selfBorne) {
        this.polarity = polarity;
        this.selfBorne = selfBorne;
    }

    /** 저장 SQL 신호 — 편집 여부가 부호를 가른다. */
    public static SignalKind savedSql(boolean sqlEdited) {
        return sqlEdited ? SAVED_SQL_EDITED : SAVED_SQL;
    }

    /** 보고서 데이터셋 신호 — 편집 여부가 부호를 가른다. */
    public static SignalKind reportDataset(boolean sqlEdited) {
        return sqlEdited ? REPORT_DATASET_EDITED : REPORT_DATASET;
    }

    public SignalPolarity polarity() {
        return polarity;
    }

    /**
     * 이 신호가 사용자의 일에서 <b>부수적으로</b> 남았나. 판정하러 온 사람이 남긴 것은 거짓이다 —
     * "누가 냈나" 가 아니라 "무엇을 하다 남았나" 를 묻는 축이다. 부호가 음수인 것과 겹쳐
     * "사용자가 우리 문장을 고쳐서 가져갔다" 를 유도하고, 그 사실이 재검토 표식이 된다.
     */
    public boolean selfBorne() {
        return selfBorne;
    }
}
