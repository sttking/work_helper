package com.daquv.quvi.sqlast.exp;

/** {@code a IS DISTINCT FROM b} — 한쪽만 NULL 이면 참이다. */
public final class NullSafeNEQ extends Binary implements Predicate {
}
