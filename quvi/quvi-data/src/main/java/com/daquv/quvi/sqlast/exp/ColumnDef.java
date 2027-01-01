package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * CREATE TABLE 의 컬럼 정의. 이름 뒤(타입·제약)는 원문 조각 {@code constraints} 이고, {@code references} 는 그 안의
 * {@code REFERENCES} 가 가리킨 테이블이다.
 */
public final class ColumnDef extends Expression {
}
