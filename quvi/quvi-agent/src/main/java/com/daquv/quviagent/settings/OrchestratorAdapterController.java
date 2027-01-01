package com.daquv.quviagent.settings;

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
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 설정 화면의 어댑터 모델 — 어댑터가 쓸 모델 이름 하나와 제품 기본값으로 되돌리기다. 잘못 넣은 모델로 대화가 서지 않을 때 대화 없이
 * 고치는 자리라 이 둘만 있다. effort 와 제한 시간은 대화의 설정 도구가 고친다.
 */
@RestController
class OrchestratorAdapterController {

    private static final String PATH = "/api/admin/orchestrator-adapters";

    private final IdentityVerifier identity;
    private final SystemAdmins admins;
    private final OrchestratorAdapterOperations operations;

    OrchestratorAdapterController(IdentityVerifier identity, SystemAdmins admins,
                                  OrchestratorAdapterOperations operations) {
        this.identity = identity;
        this.admins = admins;
        this.operations = operations;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asConfigurer(auth, person -> ok(new DeploymentSettingsApi.AdapterModels(
                OrchestratorAdapterSettingsService.ADAPTERS.stream().map(id -> shown(operations.view(id))).toList())));
    }

    @PostMapping(path = PATH + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> save(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody DeploymentSettingsApi.AdapterModelSave body) {
        return asConfigurer(auth, person -> {
            OrchestratorAdapterSettingsService.Request now = operations.view(id).values();
            return ok(shown(operations.save(person, id, new OrchestratorAdapterSettingsService.Request(body.model(),
                    now.effort(), now.requestTimeoutSeconds(), now.openTimeoutSeconds()))));
        });
    }

    @PostMapping(PATH + "/{id}/delete")
    ResponseEntity<?> restore(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        return asConfigurer(auth, person -> ok(shown(operations.restore(person, id))));
    }

    private static DeploymentSettingsApi.AdapterModel shown(OrchestratorAdapterSettingsService.View view) {
        return new DeploymentSettingsApi.AdapterModel(view.adapter(), view.values().model());
    }

    private ResponseEntity<?> asConfigurer(String auth, Function<String, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        try {
            admins.require(person.get().userId(), SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE,
                    "you may not configure the orchestrator adapters");
            return action.apply(person.get().userId());
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (SettingRejectedException e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
    }

    private static ResponseEntity<?> ok(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
