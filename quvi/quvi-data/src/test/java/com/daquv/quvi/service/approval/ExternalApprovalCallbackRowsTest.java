package com.daquv.quvi.service.approval;

import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.util.StandardWebhooks;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 바깥 승인 시스템의 되부름은 서명이 맞고 시각이 5분 안이며 처음 온 것일 때만 신청에 닿고, 닿은 뒤에는 바깥 것이고 아직
 * PENDING 인 신청에, 신청자가 아닌 사람이 낸 승인 또는 거절만 받아들인다. 거절은 상태와 이름({@code code}) 말고 아무것도 돌려주지
 * 않고 신청을 바꾸지 않으며, 받은 일과 거절한 일은 각각 Audit Log 한 줄을 남긴다.
 *
 * Rule: AP-C2, AP-A1, AP-I9
 */
class ExternalApprovalCallbackRowsTest extends ApprovalIntegrationTest {

    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(secretBytes());

    private static final ExternalApprovalGateway ENABLED = new ExternalApprovalGateway() {
        @Override public boolean available() { return true; }
        @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
            return Optional.empty();
        }
        @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
    };

    private record Pending(String requester, ApprovalRequestView request) {
    }

    private static byte[] secretBytes() {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i * 5 + 1);
        return bytes;
    }

    private ExternalApprovalCallback callback() {
        return new ExternalApprovalCallback(requestService(ANY_RESULT, ENABLED), ENABLED, audit, SECRET, clock);
    }

    private Pending pending(int maxDays, int asked) {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, maxDays);
        String requester = person(universeId);
        return new Pending(requester, requestService(ANY_RESULT, ENABLED).request(requester, WORKFLOW, ITEM, "why", asked));
    }

    private long now() {
        return clock.millis() / 1000;
    }

    private ExternalApprovalCallback.Answer send(ExternalApprovalCallback callback, Object requestId, String body,
                                                 String webhookId, long timestamp, String secret) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String stamp = String.valueOf(timestamp);
        return callback.receive(String.valueOf(requestId), bytes, webhookId, stamp,
                StandardWebhooks.sign(secret, webhookId, stamp, bytes));
    }

    private ExternalApprovalCallback.Answer send(ExternalApprovalCallback callback, Object requestId, String body) {
        return send(callback, requestId, body, "msg_" + Math.abs(body.hashCode()) + requestId, now(), SECRET);
    }

    private static String decision(String decision, String approver) {
        return "{\"decision\":\"" + decision + "\",\"approver\":\"" + approver + "\"}";
    }

    private ApprovalRequest stored(Long id) {
        return requests.findById(id).orElseThrow();
    }

    private List<AuditLog> lines(String actor, String action) {
        return auditLinesOf(actor).stream().filter(l -> l.getAction().equals(action)).toList();
    }

    // 서명이 서기 전의 줄은 모두 같은 행위자 이름으로 남고 Audit Log 는 시험의 rollback 에도 남으므로, 신청 번호로 좁힌다.
    private List<AuditLog> receiveLinesOf(Long requestId) {
        return lines(ApprovalAuditTrail.ACTOR_EXTERNAL, "approval.receive").stream()
                .filter(l -> l.getTarget().equals("approval-request:" + requestId)).toList();
    }

    @Test
    void row1_aDeploymentWithNoExternalEndpointTakesNothingEvenWithAGoodSignature() {
        Pending p = pending(30, 5);
        ExternalApprovalCallback withoutEndpoint = new ExternalApprovalCallback(
                requestService(ANY_RESULT, new DisabledExternalApprovalGateway()), new DisabledExternalApprovalGateway(),
                audit, SECRET, clock);

        ExternalApprovalCallback.Answer answer = send(withoutEndpoint, p.request().id(), decision("APPROVED", "ext-boss"));

        assertThat(answer.status()).isEqualTo(409);
        assertThat(answer.code()).isEqualTo(ApprovalRefusal.EXTERNAL_UNAVAILABLE.name());
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(receiveLinesOf(p.request().id())).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getReason()).isEqualTo(ApprovalRefusal.EXTERNAL_UNAVAILABLE.name());
        });
    }

    @Test
    void row2_aSignatureThatDoesNotVerifyIsRefusedBeforeTheRequestIsTouched() {
        Pending p = pending(30, 5);
        ExternalApprovalCallback callback = callback();
        String body = decision("APPROVED", "ext-boss");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String stamp = String.valueOf(now());
        String good = StandardWebhooks.sign(SECRET, "msg_a", stamp, bytes);
        String otherSecret = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);

        List<ExternalApprovalCallback.Answer> refused = List.of(
                callback.receive(String.valueOf(p.request().id()), bytes, "msg_a", stamp, good.replace("v1,", "v1,A")),
                callback.receive(String.valueOf(p.request().id()), bytes, "msg_a", stamp, null),
                callback.receive(String.valueOf(p.request().id()), bytes, null, stamp, good),
                callback.receive(String.valueOf(p.request().id()), bytes, "msg_a", null, good),
                callback.receive(String.valueOf(p.request().id()), bytes, "msg_other", stamp, good),
                callback.receive(String.valueOf(p.request().id()), (body + " ").getBytes(StandardCharsets.UTF_8), "msg_a",
                        stamp, good),
                send(callback, p.request().id(), body, "msg_b", now(), otherSecret));

        assertThat(refused).allSatisfy(a -> {
            assertThat(a.status()).isEqualTo(401);
            assertThat(a.code()).isEqualTo(ApprovalRefusal.BAD_SIGNATURE.name());
        });
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(receiveLinesOf(p.request().id())).hasSize(refused.size())
                .allSatisfy(l -> assertThat(l.isAllowed()).isFalse());
    }

    @Test
    void row2_aTimestampMoreThanFiveMinutesOffIsRefusedInBothDirections() {
        Pending p = pending(30, 5);
        ExternalApprovalCallback callback = callback();
        String body = decision("APPROVED", "ext-boss");

        assertThat(send(callback, p.request().id(), body, "msg_old", now() - 301, SECRET).code())
                .isEqualTo(ApprovalRefusal.BAD_SIGNATURE.name());
        assertThat(send(callback, p.request().id(), body, "msg_future", now() + 301, SECRET).code())
                .isEqualTo(ApprovalRefusal.BAD_SIGNATURE.name());
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);

        assertThat(send(callback, p.request().id(), body, "msg_edge", now() - 299, SECRET).code())
                .isEqualTo(ExternalApprovalCallback.OK);
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    void row2_anyOneOfSeveralSignaturesInTheHeaderMayVerify() {
        Pending p = pending(30, 5);
        byte[] bytes = decision("REJECTED", "ext-boss").getBytes(StandardCharsets.UTF_8);
        String stamp = String.valueOf(now());
        String header = "v1,AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA= " + StandardWebhooks.sign(SECRET, "msg_r", stamp, bytes);

        ExternalApprovalCallback.Answer answer = callback().receive(String.valueOf(p.request().id()), bytes, "msg_r", stamp, header);

        assertThat(answer.code()).isEqualTo(ExternalApprovalCallback.OK);
    }

    @Test
    void aMessageIdAlreadyTakenIsNotTakenAgainEvenForAnotherRequest() {
        Pending first = pending(30, 5);
        Pending second = pending(30, 5);
        ExternalApprovalCallback callback = callback();
        String body = decision("REJECTED", "ext-boss");

        assertThat(send(callback, first.request().id(), body, "msg_same", now(), SECRET).code())
                .isEqualTo(ExternalApprovalCallback.OK);
        ExternalApprovalCallback.Answer replay = send(callback, first.request().id(), body, "msg_same", now(), SECRET);
        ExternalApprovalCallback.Answer elsewhere = send(callback, second.request().id(), body, "msg_same", now(), SECRET);

        assertThat(replay.status()).isEqualTo(409);
        assertThat(replay.code()).isEqualTo(ApprovalRefusal.REPLAY.name());
        assertThat(elsewhere.code()).isEqualTo(ApprovalRefusal.REPLAY.name());
        assertThat(stored(second.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(stored(first.request().id()).getState()).isEqualTo(ApprovalState.REJECTED);
    }

    @Test
    void row3_aRequestThatDoesNotExistIsNotExternalOrIsNoLongerPendingIsRefused() {
        Pending p = pending(30, 5);
        ExternalApprovalCallback callback = callback();
        Long builtInUniverse = universe();
        rule(builtInUniverse, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestView builtIn = requestService().request(person(builtInUniverse), WORKFLOW, ITEM, "why", 5);

        ExternalApprovalCallback.Answer missing = send(callback, 987_654_321L, decision("APPROVED", "ext-boss"));
        ExternalApprovalCallback.Answer notNumber = send(callback, "abc", decision("APPROVED", "ext-boss"));
        ExternalApprovalCallback.Answer notExternal = send(callback, builtIn.id(), decision("APPROVED", "ext-boss"));

        assertThat(List.of(missing, notNumber, notExternal)).allSatisfy(a -> {
            assertThat(a.status()).isEqualTo(404);
            assertThat(a.code()).isEqualTo(ApprovalRefusal.NO_SUCH_REQUEST.name());
        });
        assertThat(stored(builtIn.id()).getState()).isEqualTo(ApprovalState.PENDING);

        assertThat(send(callback, p.request().id(), decision("APPROVED", "ext-boss")).code())
                .isEqualTo(ExternalApprovalCallback.OK);
        ExternalApprovalCallback.Answer decided = send(callback, p.request().id(), decision("REJECTED", "ext-other"));
        assertThat(decided.status()).isEqualTo(409);
        assertThat(decided.code()).isEqualTo(ApprovalRefusal.NOT_PENDING.name());
        assertThat(stored(p.request().id()).getDecidedBy()).isEqualTo("ext-boss");
    }

    @Test
    void row3_aRequestThatWaitedPastTheLimitIsNoLongerPending() {
        Pending p = pending(30, 5);
        clock.advance(Duration.ofDays(15));

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(), decision("APPROVED", "ext-boss"));

        assertThat(answer.code()).isEqualTo(ApprovalRefusal.NOT_PENDING.name());
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(permitService().holdsMaskingRelease(p.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void row3_aBodyNamingAnotherRequestThanThePathIsRefused() {
        Pending p = pending(30, 5);
        Pending other = pending(30, 5);

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(),
                "{\"requestId\":" + other.request().id() + ",\"decision\":\"APPROVED\",\"approver\":\"ext-boss\"}");

        assertThat(answer.code()).isEqualTo(ApprovalRefusal.NO_SUCH_REQUEST.name());
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(stored(other.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void row4_aDeciderEqualToTheRequestersAccountIdIsRefused() {
        Pending p = pending(30, 5);

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(), decision("APPROVED", p.requester()));

        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.code()).isEqualTo(ApprovalRefusal.SELF_DECISION.name());
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(lines(p.requester(), "approval.receive")).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getReason()).isEqualTo(ApprovalRefusal.SELF_DECISION.name());
        });
    }

    @Test
    void row5_anApprovalMakesAPermitThatNeverPassesWhatWasAskedOrTheRulesCapAndLeavesALineUnderTheDecidersOwnName() {
        Pending p = pending(7, 30);

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(),
                "{\"decision\":\"APPROVED\",\"approver\":\"Approval Desk / Lee\",\"days\":60,\"note\":\"fine\",\"ref\":\"EXT-5\"}");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.code()).isEqualTo(ExternalApprovalCallback.OK);
        ApprovalRequest saved = stored(p.request().id());
        assertThat(saved.getState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(saved.getDecidedBy()).isEqualTo("Approval Desk / Lee");
        assertThat(saved.getExternalRef()).isEqualTo("EXT-5");
        assertThat(saved.getPermitUntil()).isEqualTo(saved.getDecidedAt().plusDays(7));
        assertThat(permitService().holdsMaskingRelease(p.requester(), WORKFLOW, ITEM)).isTrue();
        assertThat(lines("Approval Desk / Lee", "approval.receive")).singleElement()
                .satisfies(l -> assertThat(l.isAllowed()).isTrue());
    }

    @Test
    void row6_aRejectionEndsTheRequestWithoutAPermit() {
        Pending p = pending(30, 5);

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(),
                "{\"decision\":\"rejected\",\"approver\":\"ext-boss\",\"note\":\"not now\"}");

        assertThat(answer.code()).isEqualTo(ExternalApprovalCallback.OK);
        assertThat(stored(p.request().id()).getState()).isEqualTo(ApprovalState.REJECTED);
        assertThat(permitService().holdsMaskingRelease(p.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void row7_anythingElseIsRefusedAndChangesNothing() {
        Pending p = pending(30, 5);
        ExternalApprovalCallback callback = callback();

        List<String> bodies = List.of("{\"decision\":\"MAYBE\",\"approver\":\"ext-boss\"}", "{\"approver\":\"ext-boss\"}",
                "{\"decision\":\"APPROVED\"}", "{\"decision\":\"APPROVED\",\"approver\":\"  \"}",
                "{\"decision\":\"APPROVED\",\"approver\":\"ext-boss\",\"days\":\"many\"}",
                "[]", "not json", "");
        for (String body : bodies) {
            ExternalApprovalCallback.Answer answer = send(callback, p.request().id(), body);
            assertThat(answer.status()).as(body).isEqualTo(400);
            assertThat(answer.code()).as(body).isEqualTo(ApprovalRefusal.INVALID_DECISION.name());
        }

        // 정해진 일수는 1 이상이어야 한다 — 0 이 "정하지 않음" 으로 읽혀 아무도 정하지 않은 길이로 Permit 가 서지 않는다.
        assertThat(send(callback, p.request().id(),
                "{\"decision\":\"APPROVED\",\"approver\":\"ext-boss\",\"days\":0}").code())
                .isEqualTo(ApprovalRefusal.DAYS_OUT_OF_RANGE.name());

        ApprovalRequest saved = stored(p.request().id());
        assertThat(saved.getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(saved.getDecidedBy()).isNull();
    }

    @Test
    void theAnswerOfARefusalCarriesTheNameAndNothingElse() {
        Pending p = pending(30, 5);

        ExternalApprovalCallback.Answer answer = send(callback(), p.request().id(), decision("APPROVED", p.requester()));

        assertThat(answer).isEqualTo(new ExternalApprovalCallback.Answer(403, "SELF_DECISION"));
    }
}
