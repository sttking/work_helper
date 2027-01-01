package com.daquv.quvi.service.sl.retrieval;

/** 실패 case 진단 UI 에 그대로 실린다 — 여기 담기는 문자열은 운영자가 읽는다. */
public record ExpectedItem(long id, String label, String expr) {}
