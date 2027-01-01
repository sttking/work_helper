package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.util.List;

/** 데스크톱 앱 릴리스가 올라오는 곳 — 배포가 고른다(GitHub 저장소 또는 서버의 디렉토리). */
interface ReleaseSource {

    /**
     * 초안·사전 릴리스와 앱의 것이 아닌 릴리스는 뺀 목록. 릴리스가 없으면 빈 목록이다.
     *
     * @throws IOException 출처에 닿지 못했거나 목록이 아닌 것을 답했다 — "릴리스 없음"과 다른 답이다
     */
    List<Release> releases() throws IOException;
}
