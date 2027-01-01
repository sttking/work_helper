package com.daquv.quvi.dto.notification;

/** Universe 의 메일 서식 — 칸마다 inline CSS 선언들. 비거나 null 인 칸은 기본 서식으로 돌린다. */
public record NotificationMailStyleRequest(String table, String header, String cell, String text, String title) {
}
