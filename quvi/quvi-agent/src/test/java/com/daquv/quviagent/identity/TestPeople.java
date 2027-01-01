package com.daquv.quviagent.identity;

import java.net.URI;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * 시험의 사람 — {@code Bearer <아무 글>|<user_id>} 꼴의 헤더를 그 user_id 로 읽고(그 꼴이 아니면 검증 실패), 소문자로만 된 id 를
 * 쓸 수 있는 계정으로 본다. 발급자를 세우지 않는 시험이 quring 의 신원 자리를 채운다.
 */
public final class TestPeople {

    private static final Pattern USABLE = Pattern.compile("[a-z]+");
    /** 시험의 grant 가 내는 토큰의 모양 — {@code minted|<user_id>}. 요청에 실린 토큰과 다르다. */
    public static final String MINTED = "minted|";
    /** {@link #mcpTokens} 가 grant 가 없는 사람에게 내는 동의 주소. */
    public static final String CONSENT_URL = "https://quring.example/api/mcp-oauth/authorize?ticket=t";

    private TestPeople() {
    }

    /**
     * {@code @Import} 로 붙이는, 사람을 이 모양으로 읽는 컨텍스트. 같은 것을 시험마다 자기 클래스 안에 두면 내용이 같아도 컨텍스트를
     * 따로 띄운다 — 이것 하나를 붙인 시험들은 한 JVM 에서 컨텍스트 하나를 나눠 쓴다. 그래서 DB 도 함께 쓴다: 읽는 표를 먼저 비운다.
     */
    @TestConfiguration
    public static class Identity {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return verifier();
        }
    }

    public static IdentityVerifier verifier() {
        return authorization -> {
            if (authorization == null || !authorization.startsWith("Bearer ") || !authorization.contains("|")) {
                return Optional.empty();
            }
            String id = idOf(authorization);
            return id.isBlank() ? Optional.empty() : Optional.of(new PersonKey(id, id));
        };
    }

    /** 헤더의 사람 id — 저장소가 쓰는 값. */
    public static String idOf(String authorization) {
        return authorization.substring(authorization.indexOf('|') + 1);
    }

    public static PersonRuns runs() {
        return new PersonRuns() {
            @Override
            public boolean startRun(String userId) {
                return isUsable(userId);
            }

            @Override
            public boolean isUsable(String userId) {
                return TestPeople.usable(userId);
            }
        };
    }

    /** 쓸 수 있지만 아직 어느 서버에도 동의하지 않은 사람 — 넣은 시험이 비운다. */
    public static final Set<String> UNCONNECTED = ConcurrentHashMap.newKeySet();

    /** 쓸 수 있는 사람은 {@link #UNCONNECTED} 가 아니면 어느 서버에든 동의해 두었다 — 그 밖의 사람은 동의를 요구받는다. */
    public static PersonMcpTokens mcpTokens() {
        return new PersonMcpTokens() {
            @Override
            public String token(String person, URI server) {
                if (!usable(person) || UNCONNECTED.contains(person)) {
                    throw new McpConsentRequired(server.getHost(), CONSENT_URL);
                }
                return MINTED + person;
            }
        };
    }

    private static boolean usable(String userId) {
        return userId != null && USABLE.matcher(userId).matches();
    }
}
