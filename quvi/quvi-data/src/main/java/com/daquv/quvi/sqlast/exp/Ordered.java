package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/** ORDER BY 의 한 항목. `desc`·`nulls_first` 가 없으면 방언 기본값이라는 뜻이고, 그 기본값은 방언마다 다르다 — 여기서 채워 넣지 않는다. */
public final class Ordered extends Expression {
}
