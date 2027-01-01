package com.daquv.quvi.dto.query;

/**
 * SQL 결과 캐리어의 컬럼 헤더 — <b>소스가 말한 타입의 충실한 기록</b>.
 *
 * <p>{@code precision}/{@code scale} 은 {@link ColumnType#DECIMAL} 의 의미를 완성한다. <b>소스가 준
 * 값을 그대로 싣는다</b> — 정규화하지 않는다. 특히 Oracle 미지정 {@code NUMBER} 는
 * {@code precision=0}, {@code scale=-127} 로 도착한다. -127 은 정수가 아니라 "소수점 위치 미지정" 이다 —
 * 정수형으로 읽으면 <b>금액 컬럼의 소수부가 잘린다</b>.
 *
 * <p>DECIMAL 이 아닌 타입에서는 null 이 정상이다.
 *
 * @param name      결과 Column Label ({@code ResultSetMetaData.getColumnLabel} — alias 반영)
 * @param type      소스 타입 (표시 타입도, 적재 타입도 아니다 — {@link ColumnType} javadoc)
 * @param precision 전체 자릿수. 모르면 null.
 * @param scale     소수부 자릿수. 모르면 null. Oracle 미지정 NUMBER 는 음수(-127)일 수 있다.
 */
public record ColumnHeader(String name, ColumnType type, Integer precision, Integer scale) {

    public ColumnHeader {
        if (type == null) {
            type = ColumnType.OTHER;
        }
    }

    /** precision/scale 이 의미 없는 타입용 축약 생성자. */
    public ColumnHeader(String name, ColumnType type) {
        this(name, type, null, null);
    }

    /**
     * 타입만 바꾼 사본. reverse code-mapping 이 코드값(숫자)을 라벨(문자열)로 덮어쓴 컬럼을
     * {@link ColumnType#VARCHAR} 로 재선언할 때 쓴다 — 헤더가 값에 대해 거짓말하지 않게 한다
     */
    public ColumnHeader withType(ColumnType newType) {
        return new ColumnHeader(name, newType, null, null);
    }
}
