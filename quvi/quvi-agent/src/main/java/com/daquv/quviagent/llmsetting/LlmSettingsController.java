package com.daquv.quviagent.llmsetting;

import java.util.Optional;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * LLM 설정의 면 — System Admin 이 공급자·모델·기본 모델·받아쓰기 모델·호출 정책을 등록하고 연결을 시험한다. 사람은 자기에게 열린 모델과 계정의 기본을
 * 읽고 고른다. 이 면은 신원을 읽고 결과를 HTTP 로 옮길 뿐이고, 문·검증·감사는 {@link LlmSettingsOperations} 가 한다 — 대화의 설정 도구도
 * 같은 서비스를 부른다.
 */
@RestController
class LlmSettingsController {

    private static final String ADMIN = "/api/admin/llm";
    private static final String MODELS = "/api/llm/models";

    private final IdentityVerifier identity;
    private final LlmSettingsOperations operations;

    LlmSettingsController(IdentityVerifier identity, LlmSettingsOperations operations) {
        this.identity = identity;
        this.operations = operations;
    }

    // ===== System Admin =====

    @GetMapping(ADMIN)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.view(person.userId())));
    }

    @PostMapping(path = ADMIN + "/providers", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> createProvider(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @RequestBody LlmSettingsApi.ProviderSave body) {
        return asPerson(auth, person -> ok(operations.createProvider(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/providers/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> updateProvider(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id, @RequestBody LlmSettingsApi.ProviderSave body) {
        return asPerson(auth, person -> ok(operations.updateProvider(person.userId(), id, body)));
    }

    @PostMapping(path = ADMIN + "/providers/{id}/delete")
    ResponseEntity<?> deleteProvider(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id) {
        return asPerson(auth, person -> ok(operations.deleteProvider(person.userId(), id)));
    }

    @PostMapping(path = ADMIN + "/models", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> createModel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestBody LlmSettingsApi.ModelSave body) {
        return asPerson(auth, person -> ok(operations.createModel(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/models/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> updateModel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestBody LlmSettingsApi.ModelSave body) {
        return asPerson(auth, person -> ok(operations.updateModel(person.userId(), id, body)));
    }

    @PostMapping(path = ADMIN + "/models/{id}/delete")
    ResponseEntity<?> deleteModel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id) {
        return asPerson(auth, person -> ok(operations.deleteModel(person.userId(), id)));
    }

    @PostMapping(path = ADMIN + "/default", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> setDefault(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestBody LlmSettingsApi.DefaultModel body) {
        return asPerson(auth, person -> ok(operations.setDefault(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/dictation-model", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> setDictationModel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @RequestBody LlmSettingsApi.DictationModel body) {
        return asPerson(auth, person -> ok(operations.setDictationModel(person.userId(), body)));
    }

    /** 저장하지 않는다 — 고칠 값을 저장 전에 시험한다. 자격을 보내지 않으면 그 공급자에 저장된 자격으로 한다. */
    @PostMapping(path = ADMIN + "/test", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> test(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody LlmSettingsApi.TestRequest body) {
        return asPerson(auth, person -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(operations.test(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/call-policy", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> saveCallPolicy(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @RequestBody LlmSettingsApi.CallPolicySave body) {
        return asPerson(auth, person -> ok(operations.saveCallPolicy(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/call-policy/delete")
    ResponseEntity<?> restoreCallPolicy(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.restoreCallPolicy(person.userId())));
    }

    @PostMapping(path = ADMIN + "/loop", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> saveLoopTuning(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @RequestBody LlmSettingsApi.LoopTuningSave body) {
        return asPerson(auth, person -> ok(operations.saveLoopTuning(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/loop/delete")
    ResponseEntity<?> restoreLoopTuning(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.restoreLoopTuning(person.userId())));
    }

    // ===== 사람 =====

    @GetMapping(MODELS)
    ResponseEntity<?> offered(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.offered(person.userId())));
    }

    /** 계정의 기본 모델을 고른다 — 그 사람에게 열린 모델만. null 이면 고르지 않은 것으로 되돌린다. */
    @PostMapping(path = MODELS + "/mine", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> chooseMine(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestBody LlmSettingsApi.DefaultModel body) {
        return asPerson(auth, person -> ok(operations.chooseMine(person.userId(), body == null ? null : body.modelId())));
    }

    private ResponseEntity<?> asPerson(String auth, Function<PersonKey, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return action.apply(person.get());
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (LlmRegistry.Rejected | SettingRejectedException e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
