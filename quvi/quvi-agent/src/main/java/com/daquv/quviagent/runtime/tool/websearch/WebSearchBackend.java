package com.daquv.quviagent.runtime.tool.websearch;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.auth.RequestSigner;

/**
 * SearchWeb 이 부르는 검색 서비스 하나. 메인 모델 연결과 무관하다 — 메인이 검색을 못 하는 모델(vLLM 의 오픈소스 모델)이어도
 * 백엔드만 정하면 검색이 되고, 결과는 그 모델이 읽는다.
 *
 * <p>계약: {@link Result#answer()} 는 백엔드가 답까지 쓰는 경우(모델 내장 검색)에만 차고, 검색 API 처럼 출처만 주는 백엔드는
 * null 로 두고 {@link Source#snippet()} 을 채운다. 실패는 {@link WebSearchException} 으로 던진다 — "찾은 것 없음"은 실패가
 * 아니라 빈 {@code sources} 다.
 */
public interface WebSearchBackend {

    Result search(String query) throws WebSearchException;

    record Result(String answer, List<Source> sources, boolean truncated) {}

    record Source(String title, String url, String snippet) {}

    /**
     * 백엔드가 부를 서버. {@code url} 은 그 서버의 어느 주소여도 된다 — 백엔드가 뿌리를 찾아 자기 경로를 붙인다({@link #serverRoot}).
     *
     * @param servers   운영자가 적은 주소 그대로(이중화면 쉼표·공백으로 이은 후보 목록) — {@code url} 에 닿지 못한 호출은 같은 호출
     *                  안에서 여기 적힌 다음 서버로 간다. {@code url} 은 그중 하나여야 한다
     * @param headers   키 말고 매 요청에 싣는 운영자 헤더(공급자 자격 항목의 {@code headers})
     * @param signer    고정 키 대신 요청마다 만드는 인증 — 보낼 때마다 운영자 헤더 위에 마지막으로 얹힌다. null 이 아니다(없으면
     *                  {@link RequestSigner#NONE})
     * @param maxTokens 0 이하면 백엔드가 상한을 싣지 않는다(상한이 필수인 Claude 는 제외)
     */
    record Connection(String url, String servers, String apiKey, Map<String, String> headers, RequestSigner signer,
                      boolean insecureTls, int maxTokens) {}

    /**
     * 적힌 주소 → 서버 뿌리. 모델 연결 주소는 공급자마다 꼴이 달라({@code …/v1}, {@code …/v1beta/openai},
     * {@code …/v1/chat/completions}, {@code …/v1beta/models/m:generateContent}) 경로 꼬리를 떼어 같은 서버의 다른 경로를 붙인다.
     */
    static String serverRoot(String url) {
        String u = url.trim();
        int models = u.indexOf("/v1beta/models/");
        if (models >= 0) {
            return u.substring(0, models);
        }
        for (String tail : new String[]{"/", "/chat/completions", "/responses", "/messages", "/openai", "/v1beta", "/v1"}) {
            if (u.endsWith(tail)) {
                u = u.substring(0, u.length() - tail.length());
            }
        }
        return u;
    }

    class WebSearchException extends Exception {
        public WebSearchException(String message) {
            super(message);
        }

        public WebSearchException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 검색 도구가 사람의 일(계정 연결)을 요구했다 — 실패가 아니라 그 턴을 그 안내로 끝낸다. 글은 서버가 선언한 것이다. */
    class UserActionRequired extends WebSearchException {
        public UserActionRequired(String message) {
            super(message);
        }
    }
}
