package com.daquv.quviagent.nativeapp;

import java.util.List;

/**
 * 출처가 말하는 릴리스 하나 — {@code version} 은 앞부분을 뗀 글자이고 올바른 버전인지는 읽는 쪽이 본다. 휴대폰 앱의 릴리스만
 * {@link #PHONE_TAG} 를 뗀 적 없는 글자 그대로다: 두 앱은 버전이 따로 간다.
 *
 * @param files 그 릴리스의 파일 전부(설치 파일·갱신 색인·blockmap)
 */
record Release(String version, List<ReleaseFile> files) {

    /** 휴대폰 앱 릴리스의 태그 앞부분 — quvi-mobile 릴리스 workflow 가 이 이름으로 올린다. */
    static final String PHONE_TAG = "mobile-v";

    /**
     * @param handle 출처가 그 파일을 다시 찾는 열쇠 — 출처 밖에서는 뜻이 없는 글자다
     */
    record ReleaseFile(String handle, String name, long size) {
    }
}
