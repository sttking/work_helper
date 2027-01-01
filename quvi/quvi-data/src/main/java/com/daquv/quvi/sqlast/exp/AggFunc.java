package com.daquv.quvi.sqlast.exp;

/** 집계 함수. GROUP BY 유무 판정과 semi-join 재작성 안전성 판단이 이 타입에 걸린다. */
public abstract class AggFunc extends Func {
}
