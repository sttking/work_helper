package com.daquv.quvi.sqlast.exp;

/** {@code CURRENT_DATE} 처럼 <b>괄호 없이 쓰는 내장 상수</b>. 이름은 컬럼처럼 생겼지만 컬럼이 아니다 — 참조 추출에 올라가면 없는 컬럼으로 카탈로그 검증이 막힌다. */
public abstract class NiladicConstant extends Func {
}
