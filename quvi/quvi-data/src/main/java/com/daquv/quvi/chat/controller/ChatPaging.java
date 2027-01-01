package com.daquv.quvi.chat.controller;

/** 채팅 표면 목록 조회의 page·size 를 받아들일 범위로 접는다. */
final class ChatPaging {

    private static final int MAX_PAGE_SIZE = 200;

    private ChatPaging() {
    }

    static int page(int page) {
        return Math.max(0, page);
    }

    static int size(int size) {
        return Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    }
}
