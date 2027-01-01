package com.daquv.quviagent.llm.vertex;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Collections;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.auth.ApplicationDefaultCredentials;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;

/**
 * Vertex AI 호출용 OAuth2 토큰 공급자 — Service Account JSON key file, 또는 서버 계정(ADC).
 *
 * <p>자격 증명을 한 번만 로드하고,
 * 매 호출 시 {@code refreshIfExpired()} 로 short-lived access token(기본 1시간)을 갱신한다.
 * {@link com.daquv.quviagent.llm.LlmClient} 가 modelType 과 무관하게 모든 client 를 즉시 생성하므로,
 * credentials 로드는 <b>lazy</b> 하게 첫 호출 시점에 수행한다 (vertex 가 아닌 설정에서 생성자 실패 방지).</p>
 *
 * <p>project ID 는 key file 이면 SA json 의 {@code project_id}, ADC 면 자격 항목이 적은 {@code project} 다.</p>
 *
 * <p>thread-safe — {@link com.daquv.quviagent.llm.common.LlmHttpTransport#keyFileScoped} 가 key file 하나에 하나를 두고
 * 모든 client 가 나눠 쓴다.</p>
 */
@Slf4j
public class VertexCredentialsProvider {

    private static final String CLOUD_PLATFORM_SCOPE = "https://www.googleapis.com/auth/cloud-platform";

    private record Loaded(GoogleCredentials credentials, String projectId) {
    }

    private final String jsonKeyFile;
    /** null 이면 key file 경로. */
    private final ApplicationDefaultCredentials.Source adcSource;
    private final String adcProject;
    private volatile Loaded loaded;

    public VertexCredentialsProvider(String jsonKeyFile) {
        this.jsonKeyFile = jsonKeyFile;
        this.adcSource = null;
        this.adcProject = null;
    }

    private VertexCredentialsProvider(ApplicationDefaultCredentials.Source adcSource, String project) {
        this.jsonKeyFile = null;
        this.adcSource = adcSource;
        this.adcProject = project;
    }

    public static VertexCredentialsProvider applicationDefault(ApplicationDefaultCredentials.Source source, String project) {
        return new VertexCredentialsProvider(source, project);
    }

    /** Vertex endpoint URL 의 {@code projects/{project}} 세그먼트에 사용. */
    public String projectId() {
        return loaded().projectId();
    }

    /** 만료 시 갱신된 Bearer access token. */
    public String accessToken() {
        try {
            GoogleCredentials creds = loaded().credentials();
            creds.refreshIfExpired();
            return creds.getAccessToken().getTokenValue();
        } catch (IOException e) {
            throw new IllegalStateException("Vertex AI access token 갱신 실패: " + e.getMessage(), e);
        }
    }

    private Loaded loaded() {
        Loaded c = loaded;
        if (c == null) {
            synchronized (this) {
                c = loaded;
                if (c == null) {
                    c = adcSource != null
                            ? new Loaded(ApplicationDefaultCredentials.load(adcSource, adcProject, CLOUD_PLATFORM_SCOPE),
                                    adcProject)
                            : load();
                    loaded = c;
                }
            }
        }
        return c;
    }

    private Loaded load() {
        if (jsonKeyFile == null || jsonKeyFile.isEmpty()) {
            throw new IllegalStateException(
                    "Vertex AI(modelType=vertex) 는 jsonKeyFile(Service Account) 설정이 필요합니다");
        }
        try (FileInputStream fis = new FileInputStream(jsonKeyFile)) {
            ServiceAccountCredentials loaded = (ServiceAccountCredentials) ServiceAccountCredentials
                    .fromStream(fis)
                    .createScoped(Collections.singletonList(CLOUD_PLATFORM_SCOPE));
            log.info("Vertex AI credentials loaded (Project: {})", loaded.getProjectId());
            return new Loaded(loaded, loaded.getProjectId());
        } catch (IOException e) {
            // 원인(파일 읽기 예외는 경로를 단다)과 경로는 서버 로그에만 남긴다 — 던지는 예외는 연결 시험 응답까지 가므로 둘 다 싣지 않는다.
            log.warn("Vertex AI Service Account key file 로드 실패 (key 파일: {})", jsonKeyFile, e);
            throw new IllegalStateException("Vertex AI Service Account key file 을 읽지 못했습니다");
        }
    }
}
