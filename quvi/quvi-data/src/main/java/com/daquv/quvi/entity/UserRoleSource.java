package com.daquv.quvi.entity;

/** 역할이 어디서 왔는가. */
public enum UserRoleSource {
    /** 운영자가 화면에서 준 것. */
    DIRECT,
    /** 로그인 때 IdP 가 실어 온 값을 매핑으로 옮긴 것 — 로그인마다 갈아 끼워진다. */
    IDP
}
