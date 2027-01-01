package com.daquv.quviagent.llmsetting;

import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.ImageInputSupport;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelOutputLimits;
import com.daquv.quviagent.llm.common.ModelOwners;
import com.daquv.quviagent.llm.common.ModelRoots;
import com.daquv.quviagent.llm.common.ModelTokenCalibration;
import com.daquv.quviagent.llm.common.ProviderWindowCache;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.words.Words;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.daquv.quviagent.llm.common.LlmFailures.redactKeys;
import static com.daquv.quviagent.llm.common.LlmFailures.redactPaths;

/**
 * LLM provider 연결 테스트 — quvi-data 의 것을 옮겼다. 등록할(또는 등록한) 공급자·모델로 {@link LlmClient} 를 조립해 provider 에
 * 도달하는지(인증·엔드포인트) 확인한다.
 *
 * <p><b>1차 probe 는 모델 목록 조회</b>({@code GET …/models}) 다 — provider 종류와 무관하게 같은 축의
 * endpoint 가 있어 범용이다. <b>목록에 설정 모델명이 그대로 있을 때만 이걸로
 * 판정을 끝낸다</b> — 그때만 endpoint·인증·모델명이 한 번에 확인된 것이기 때문이다.</p>
 *
 * <p><b>반대로 목록은 실패 근거가 되지 않는다.</b> {@code llm_model_name} 은 운영자가 입력해 정규화 없이
 * 요청 {@code model} 필드로 나가는 값이라, 목록 id 와 문자열이 다르다고 틀린 설정이라 할 근거가 없다
 * (벤더 접두어 관례가 provider 마다 다르다). 그래서 이름이 없으면 실패가 아니라 <b>판정 불충분</b>으로 보고
 * ping 으로 내려간다. 모델명 오류는 우리 추측이 아니라 provider 원문 에러({@code model not found: …})가
 * 말한다.</p>
 *
 * <p>빈 목록도 같은 경로다 — 목록이 0개면 GET 은 모델명에 대해 아무 말도 하지 않은 것이다.
 * 게이트웨이가 {@code GET /models} 에 200 + 빈 목록으로 답하면 연결 테스트는 통과하고
 * 첫 질의가 400({@code Malformed publisher model …})으로 죽는다.</p>
 *
 * <p>목록 endpoint 가 없는 provider(vertex managed/endpoint) 와, 목록은 막혀 있지만 chat 은 되는 배포
 * (게이트웨이가 {@code /models} 만 차단하는 경우)도 같은 <b>실제 호출 1회(ping) fallback</b> 을 탄다.
 * 즉 "목록을 못 읽었다" 만으로 실패로 단정하지 않는다 — 최종 판정은 항상 실제로 붙는지다.</p>
 *
 * <p>연결 테스트는 언제나 토큰 표본 1회를 쓴다 — 모델의 글자/토큰 비율을 재기 위해서다. 목록이 이름을
 * 확인해 줬으면 표본은 측정만 하고 일시 오류(408·425·429·5xx·timeout)로 실패해도 성공이다 — 단 그 밖의 4xx 로
 * 거부되면 연결 실패다. 목록은 이름만 확인하고, 질의와 같은 URL·인증·생성 인자로 나가는 표본이 거부되면 모든
 * 질의가 같은 거부를 받는다(Chat Completions 만 받는 서버에 gpt 로 붙이면 404, temperature 를 거부하는 모델이면
 * 400). ping 으로 내려가면 그 ping 이 표본이다.</p>
 *
 * <p>Agent/node recording 을 타지 않는 단발 호출(genId 는 임시, workflowId=null)이라 provider client
 * 는 profiling/log 에만 이 값을 쓴다. 영속화 없음.</p>
 */
@Slf4j
@Service
public class LlmConnectivityTester {

    private final LlmHttpTransport transport;

    public LlmConnectivityTester(LlmHttpTransport transport) {
        this.transport = transport;
    }

    @Value("${quvi.agent.llm.test-timeout-ms:20000}")
    private long testTimeoutMs;

    // 실제 프롬프트처럼 한글 지시·스키마·SQL·JSON 을 섞는다 — 한 종류만 재면 그 종류의 비율이 된다
    private static final String TOKEN_SAMPLE = """
            아래는 토큰 측정용 표본이다. 내용에 답하지 말고 "OK" 한 단어로만 답하라.

            [지시] 사용자의 질문을 SQL 로 바꿀 때는 등록된 Semantic Layer 의 테이블과 컬럼만 쓴다. 날짜 조건은
            기준일(KST)을 따르고, 금액은 원 단위로 합산한다. 거래처명은 부분 일치로 찾되 동명이인이 있으면
            사업자번호로 구분한다. 결과가 비면 조건을 넓히기 전에 사용자에게 먼저 확인한다.

            [스키마]
            TABLE sales_ledger (ledger_id BIGINT, trade_date DATE, customer_id VARCHAR(20),
            item_code VARCHAR(30), qty NUMERIC(12,2), amount NUMERIC(18,2), branch_code CHAR(4))
            TABLE customer (customer_id VARCHAR(20), customer_name VARCHAR(200), biz_reg_no CHAR(10),
            region VARCHAR(50), grade CHAR(1))

            [예시 SQL]
            SELECT c.customer_name, SUM(s.amount) AS total_amount, COUNT(*) AS trade_cnt
            FROM sales_ledger s JOIN customer c ON c.customer_id = s.customer_id
            WHERE s.trade_date BETWEEN DATE '2026-01-01' AND DATE '2026-03-31' AND c.region = '서울'
            GROUP BY c.customer_name ORDER BY total_amount DESC FETCH FIRST 10 ROWS ONLY;

            [도구 결과]
            {"columns":["customer_name","total_amount","trade_cnt"],"rows":[["(주)다큐브",152340000,48],["한빛상사",98120500,31],["Seoul Trading Co.",45000000,12]],"rowCount":3,"truncated":false}

            지난 분기 서울 지역 매출 상위 거래처는 (주)다큐브, 한빛상사, Seoul Trading Co. 순이며
            상위 3곳이 전체 매출의 약 62%를 차지한다. Revenue concentration rose quarter over quarter.
            """;

    /** @param config 조립할 config. 던지거나 null 이면(설정이 불완전) 실패로 판정한다 */
    public ConnectivityTestResult test(Supplier<LlmConfig> config) {
        long start = System.nanoTime();

        LlmConfig base;
        try {
            base = config.get();
        } catch (Exception e) {
            log.info("LLM 설정 조립 실패: {}", redactKeys(e.toString()));
            return ConnectivityTestResult.fail(screenMessage(e), ConnectivityTestResult.elapsedMs(start));
        }
        if (base == null) {
            return ConnectivityTestResult.fail(
                    Words.say("llm.incomplete"),
                    ConnectivityTestResult.elapsedMs(start));
        }

        LlmClient client;
        try {
            client = NodeLlmConfigFactory.resolveNodeLlmClient(base, null, transport);
        } catch (Exception e) {
            log.info("LLM 클라이언트 조립 실패 (model={}): {}", base.getModelName(), redactKeys(e.toString()));
            return ConnectivityTestResult.fail(screenMessage(e), ConnectivityTestResult.elapsedMs(start));
        }

        if (!client.supportsModelListing()) {
            // vertex 계열 — 목록 endpoint 자체가 없다. 실제 호출로만 판정.
            return ping(client, base, start, null, null, null, false);
        }

        List<ModelInfo> models;
        try {
            models = client.listModels();
        } catch (Exception e) {
            // /models 가 막혔거나(게이트웨이) 인증이 틀렸다 — 어느 쪽인지는 실제 호출이 가른다.
            log.info("LLM 모델 목록 조회 실패 (model={}): {} — 실제 호출로 재확인",
                    base.getModelName(), redactKeys(e.toString()));
            // 목록이 막혀도 창은 단건 조회로 나올 수 있고, 못 읽었으면 그 사실이 설정 화면에 남아야 한다
            String windowNote = client.supportsContextWindowFetch()
                    ? recordContextWindow(base, client.fetchContextWindow()) : "";
            // provider 원문(HTTP 상태 등)은 실패로 끝났을 때만 화면에 싣는다 — 성공 줄 앞머리에 서면 성패를 끝까지 읽고 따져야 한다
            return ping(client, base, start,
                    Words.say("llm.listFailed", "error", screenMessage(e)),
                    Words.say("llm.noList") + windowNote, e, false);
        }

        // 조회한 김에 모델의 뿌리·주인을 심는다.
        // 이름 매칭 실패는 여기서 조용히 넘어간다 — 판정은 아래에서 따로 한다.
        String windowNote = primeContextWindow(client, base, models);

        if (ModelInfo.find(models, base.getModelName()).isEmpty()) {
            // 목록에 없는 이름은 틀린 이름이 아니라 "이 GET 으로는 모를 이름" 이다 — 실제 호출이 가른다.
            log.info("LLM 모델 목록에 설정 모델이 없음 (model={}, 목록 {}개) — 실제 호출로 확인",
                    base.getModelName(), models.size());
            return ping(client, base, start,
                    Words.say("llm.notListedCalling", "count", models.size(), "model", base.getModelName()),
                    Words.say("llm.notListed", "count", models.size(), "model", base.getModelName(), "window", windowNote), null, true);
        }

        String listed = Words.say("llm.listed", "count", models.size(), "model", base.getModelName(), "window", windowNote);
        TokenSample sample = measureTokens(client, base);
        if (sample.refusal() != null) {
            return ConnectivityTestResult.fail(listed + " → " + sample.refusal(),
                    ConnectivityTestResult.elapsedMs(start));
        }
        log.info("✅ LLM 연결 테스트 성공 (모델 목록) - model: {}, 목록 {}개",
                base.getModelName(), models.size());
        return ConnectivityTestResult.ok(listed + sample.note() + checkImageInput(client, base)
                        + checkDecodingProcessor(client, base),
                ConnectivityTestResult.elapsedMs(start));
    }

    /**
     * @param note    성공 메시지 뒤에 붙일 문구(앞 구분자 포함)
     * @param refusal provider 가 표본을 거부했을 때의 실패 문구, 아니면 null
     */
    private record TokenSample(String note, String refusal) {}

    /**
     * 표본 한 번을 보내 이 모델의 글자/토큰 비율을 잰다 — 첫 질의가 고정 비율로 출력 상한을 잡지 않게 한다.
     * 일시 오류는 측정 실패일 뿐 판정을 뒤집지 않는다. 4xx 거부는 설정이 틀렸다는 뜻이라 따로 알린다.
     */
    private TokenSample measureTokens(LlmClient client, LlmConfig base) {
        try {
            LlmRequest sample = LlmRequest.ofUser(TOKEN_SAMPLE);
            LlmResponse response = awaitReply(client.callLLM("connectivity-token-sample", sample,
                    UUID.randomUUID().toString(), null));
            return new TokenSample(describeTokens(base, sample, response), null);
        } catch (Exception e) {
            log.info("토큰 비율 측정 실패 (model={}): {}", base.getModelName(), redactKeys(e.toString()));
            Integer status = httpStatusOf(e);
            if (status != null && refusesTheSetting(status)) {
                String providerMessage = screenMessage(e);
                String refusal = status == 404 || status == 405
                        ? Words.say("llm.missingEndpoint", "reason", missingEndpointMessage(base, status), "answer", providerMessage)
                        : Words.say("llm.callRefused", "status", status, "answer", providerMessage);
                return new TokenSample(null, refusal);
            }
            return new TokenSample(Words.say("llm.ratioFailed"), null);
        }
    }

    // 기다리다 끊긴(timeout·인터럽트) 호출은 취소한다 — 안 그러면 느린 endpoint 로 간 호출이 백그라운드에 쌓인다.
    // 인터럽트 상태는 호출부의 catch (Exception) 이 삼키지 못하게 여기서 되살린다
    private LlmResponse awaitReply(CompletableFuture<LlmResponse> reply) throws Exception {
        try {
            return reply.get(testTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            reply.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        } catch (TimeoutException e) {
            reply.cancel(true);
            throw e;
        }
    }

    // 테스트할 때마다 다시 묻는다 — 같은 이름 그대로 vLLM 에 다른 모델을 올렸으면 여기서 답이 바뀐다
    private static String checkImageInput(LlmClient client, LlmConfig base) {
        ImageInputSupport.Verdict verdict = ImageInputSupport.probeAndRecord(base, client::probeImageInput);
        return switch (verdict) {
            case ACCEPTS -> Words.say("llm.imagesTaken");
            case REFUSES -> Words.say("llm.imagesRefused");
            case UNKNOWN -> Words.say("llm.imagesUnknown");
        };
    }

    // 이미지 입력과 같은 까닭으로 테스트마다 다시 묻는다 — 같은 주소에 processor 를 새로 올렸거나 내렸으면 여기서 답이 바뀐다
    private static String checkDecodingProcessor(LlmClient client, LlmConfig base) {
        if (!"vllm".equalsIgnoreCase(base.getModelType())) {
            return "";
        }
        DecodingProcessorSupport.Verdict verdict =
                DecodingProcessorSupport.probeAndRecord(base, client::probeDecodingProcessor);
        return switch (verdict) {
            case RUNS -> Words.say("llm.decodingThere");
            case ABSENT -> Words.say("llm.decodingAbsent");
            case UNKNOWN -> Words.say("llm.decodingUnknown");
        };
    }

    private static Integer httpStatusOf(Throwable e) {
        return httpFailureOf(e).map(LlmHttpException::getStatusCode).orElse(null);
    }

    // 기다리면 풀리는 4xx(408·425·429)는 설정이 틀렸다는 근거가 못 된다
    private static boolean refusesTheSetting(int status) {
        return status >= 400 && status < 500 && !LlmRetryPolicy.isKey(String.valueOf(status));
    }

    private static String missingEndpointMessage(LlmConfig base, int status) {
        // 다른 공급자 꼴의 주소가 남았으면 vllm 을 권하지 않는다 — 같은 주소라 vllm 으로 바꿔도 또 404 다
        if ("gpt".equalsIgnoreCase(base.getModelType()) && !LlmUrlForms.unfits("gpt", base.getUrlSpec())) {
            return Words.say("llm.noResponsesApi", "status", status);
        }
        String form = LlmUrlForms.expected(base.getModelType());
        if (form == null) {
            return Words.say("llm.noEndpoint", "status", status);
        }
        return Words.say("llm.badUrl", "type", base.getModelType(), "status", status, "form", form);
    }

    // callLLM 이 이미 ModelTokenCalibration 에 반영했다 — 여기선 이 표본 한 번의 값만 보여 준다
    private static String describeTokens(LlmConfig base, LlmRequest sample, LlmResponse response) {
        TokenUsage usage = response != null ? response.getUsage() : null;
        if (usage == null || usage.getInputTokens() <= 0) {
            return Words.say("llm.noUsage");
        }
        int chars = ModelTokenCalibration.requestChars(base, sample);
        return Words.say("llm.tokens", "chars", chars, "tokens", usage.getInputTokens(),
                "ratio", String.format("%.1f", (double) chars / usage.getInputTokens()));
    }

    // 목록이 실어 온 모델의 뿌리·주인을 심는다 — vllm 의 생각 수준 계열(LLM-A8)을 이름 대신 뿌리로 고른다.
    //
    // @return 창을 가져오지 못했을 때 성공 줄에 붙일 문구(앞 구분자 포함), 아니면 빈 문자열
    private String primeContextWindow(LlmClient client, LlmConfig base, List<ModelInfo> models) {
        if (!client.supportsContextWindowFetch()) {
            return "";
        }
        ModelRoots.record(base, ModelInfo.resolveRoot(models, base.getModelName()));
        ModelOwners.record(base, ModelInfo.resolveOwner(models, base.getModelName()));
        ModelOutputLimits.record(base, ModelInfo.resolveOutputLimit(models, base.getModelName()));
        // 목록에 창이 없으면 provider 가 아는 다른 길(단건 조회)로 한 번 더 묻는다
        Optional<Integer> window = ModelInfo.resolveContextWindow(models, base.getModelName());
        return recordContextWindow(base, window.isPresent() ? window : client.fetchContextWindow());
    }

    // 조회 결과(실패 포함)를 설정 화면이 읽는 캐시에 남긴다. 반환은 primeContextWindow 와 같다
    private static String recordContextWindow(LlmConfig base, Optional<Integer> resolved) {
        ProviderWindowCache.shared().prime(base, resolved);
        return resolved.isPresent() || base.getContextWindowTokens() != null
                ? "" : Words.say("llm.noWindow");
    }

    /**
     * 실제 호출 1회(ping) fallback. 목록 probe 가 불가/불충분할 때만 탄다.
     *
     * <p>실 NL2SQL 질의와 동일한 structured 경로(LlmRequest → callLLM)로 probe 한다 — 실제로 붙는
     * 설정이 Test 에서만 실패하는 걸 방지.</p>
     *
     * @param note        목록 probe 에서 나온 단서(nullable) — 실패 메시지 앞에 붙여 원인 추적을 돕는다
     * @param okNote      같은 단서의 성공 줄용 짧은 부기(nullable) — 성공 메시지 뒤에 붙는다. 성공 줄은 확인한 것이 앞선다
     * @param listFailure 목록 조회가 던진 예외(nullable) — 실제 호출이 같은 원문으로 막혔는지 가린다
     * @param listedHost  목록이 같은 주소에서 답했는가 — 그렇다면 404 는 주소가 아니라 모델 이름 쪽이라 주소 탓으로 말하지 않는다
     */
    private ConnectivityTestResult ping(LlmClient client, LlmConfig base, long start, String note, String okNote,
                                        Throwable listFailure, boolean listedHost) {
        try {
            String genId = UUID.randomUUID().toString();
            // ping 을 토큰 표본으로 보낸다 — 붙는지 보는 김에 비율도 재서 왕복을 한 번으로 끝낸다
            LlmRequest sample = LlmRequest.ofUser(TOKEN_SAMPLE);
            LlmResponse response = awaitReply(client.callLLM("connectivity-test", sample, genId, null));

            String reply = response != null ? response.getContent() : null;
            if (reply == null || reply.isBlank()) {
                return ConnectivityTestResult.fail(withNote(note, Words.say("llm.emptyAnswer")),
                        ConnectivityTestResult.elapsedMs(start));
            }
            log.info("✅ LLM 연결 테스트 성공 (실제 호출) - model: {}", base.getModelName());
            return ConnectivityTestResult.ok(Words.say("llm.callOk", "note", (okNote == null ? "" : " · " + okNote), "tokens", describeTokens(base, sample, response), "images", checkImageInput(client, base), "decoding", checkDecodingProcessor(client, base)),
                    ConnectivityTestResult.elapsedMs(start));
        } catch (Exception e) {
            log.info("LLM 연결 테스트 실패 (model={}): {}", base.getModelName(), redactKeys(e.toString()));
            Integer status = httpStatusOf(e);
            if (!listedHost && status != null && (status == 404 || status == 405)) {
                // 목록 단서는 싣지 않는다 — 목록도 같은 주소에서 404 였으면 provider 문장이 두 번 서고 고칠 것이 그 뒤에 묻힌다.
                // 모델 이름은 확인되지 않은 채라 없는 모델의 404 일 수도 있다 — 주소를 먼저, 그다음 이름을 보게 한다.
                return ConnectivityTestResult.fail(Words.say("llm.checkModel", "reason", missingEndpointMessage(base, status), "model", base.getModelName(), "answer", screenMessage(e)),
                        ConnectivityTestResult.elapsedMs(start));
            }
            String message = screenMessage(e);
            if (sameRefusal(listFailure, e)) {
                // 같은 원문을 단서와 결과에 두 번 싣지 않는다 — 단서를 앞에 두면 실제 호출은 성공했다는 듯 읽힌다.
                return ConnectivityTestResult.fail(Words.say("llm.sameFailure", "reason", message),
                        ConnectivityTestResult.elapsedMs(start));
            }
            return ConnectivityTestResult.fail(withNote(note, message), ConnectivityTestResult.elapsedMs(start));
        }
    }

    // 로그는 원인 그대로(키만 가린) 남기고, 화면에는 서버 파일 경로까지 가린 것을 보낸다
    private static String screenMessage(Throwable e) {
        return redactPaths(redactKeys(ConnectivityTestResult.rootMessage(e)));
    }

    // 목록(GET)과 실제 호출은 같은 provider 원문에도 앞머리("HTTP GET request failed" / "HTTP request failed")가 달라 문자열로는 안 맞는다 — 상태와 본문으로 견준다
    private static boolean sameRefusal(Throwable listFailure, Throwable callFailure) {
        if (listFailure == null) return false;
        Optional<LlmHttpException> listed = httpFailureOf(listFailure);
        Optional<LlmHttpException> called = httpFailureOf(callFailure);
        if (listed.isEmpty() || called.isEmpty()) {
            return screenMessage(listFailure).equals(screenMessage(callFailure));
        }
        String body = listed.get().getResponseBody();
        return listed.get().getStatusCode() == called.get().getStatusCode()
                && body != null && !body.isBlank() && body.equals(called.get().getResponseBody());
    }

    private static Optional<LlmHttpException> httpFailureOf(Throwable e) {
        for (Throwable cur = e; cur != null; cur = cur.getCause() == cur ? null : cur.getCause()) {
            if (cur instanceof LlmHttpException http) {
                return Optional.of(http);
            }
        }
        return Optional.empty();
    }

    private static String withNote(String note, String message) {
        return note == null ? message : note + " → " + message;
    }
}
