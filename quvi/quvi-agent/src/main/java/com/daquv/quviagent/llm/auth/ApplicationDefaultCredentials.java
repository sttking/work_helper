package com.daquv.quviagent.llm.auth;

import java.io.IOException;
import java.util.List;

import lombok.extern.slf4j.Slf4j;

import com.google.auth.oauth2.GoogleCredentials;

/**
 * 서버 계정(ADC — GCE 메타데이터 서버, {@code GOOGLE_APPLICATION_CREDENTIALS} 등 Google 기본 탐색)으로 받는 Google Cloud
 * 자격 증명. key 파일이 없어 project 를 거기서 읽지 못하므로 공급자의 자격 항목이 {@code project} 로 적는다.
 */
@Slf4j
public final class ApplicationDefaultCredentials {

    /** Google 기본 탐색 — 단위 시험이 메타데이터 서버 없이 바꿔 끼운다. */
    @FunctionalInterface
    public interface Source {
        GoogleCredentials find() throws IOException;
    }

    public static final Source GOOGLE_DEFAULT = GoogleCredentials::getApplicationDefault;

    private ApplicationDefaultCredentials() {
    }

    /** 던지는 예외의 메시지는 연결 시험 응답까지 가므로 탐색 실패의 원인은 서버 로그에만 남긴다. */
    public static GoogleCredentials load(Source source, String project, String scope) {
        if (project == null || project.isBlank()) {
            throw new IllegalStateException(
                    "서버 계정(ADC)으로 Google Cloud 를 부르려면 공급자의 자격 항목에 project 가 필요합니다");
        }
        try {
            return source.find().createScoped(List.of(scope));
        } catch (IOException e) {
            log.warn("서버 계정(ADC) 자격 증명을 찾지 못했다", e);
            throw new IllegalStateException(
                    "서버 계정(ADC) 자격 증명을 찾지 못했습니다 — 서버에 Google Cloud 서비스 계정이 붙어 있는지 확인하세요");
        }
    }
}
