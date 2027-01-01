package com.daquv.quvi.sqlast.exp;

/** {@code a <=> b} · {@code a IS NOT DISTINCT FROM b} — 양쪽이 NULL 이어도 참이다. */
public final class NullSafeEQ extends Binary implements Predicate {
}
