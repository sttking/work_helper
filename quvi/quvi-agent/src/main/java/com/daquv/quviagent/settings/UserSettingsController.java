package com.daquv.quviagent.settings;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.SettingsApi.AppliedSettings;
import com.daquv.quviagent.contract.SettingsApi.UserSettings;
import com.daquv.quviagent.contract.SettingsApi.UserSettingsResponse;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 계약 {@code web-agent/user-settings} 의 면 — 호출한 사람의 화면 언어·밝기·시간 표시·대화 화면 선호·답 SQL 접기·대화 칸 폭을 읽고 쓴다.
 *
 * <p>사람은 검증한 토큰의 {@code sub}(quring 계정의 user_id) 하나뿐이다 — 본문·경로·쿼리에서 사람을 받지 않는다.
 */
@RestController
class UserSettingsController {

    static final String PATH = "/api/settings";

    private final IdentityVerifier identity;
    private final UserSettingService settings;
    private final DeploymentLanguage deploymentLanguage;
    private final StartAppViewSetting startAppView;
    private final VoiceNameSetting voiceName;
    private final VoiceKeySetting voiceKey;
    private final VoiceWaitingSetting voiceWaiting;

    UserSettingsController(IdentityVerifier identity, UserSettingService settings,
                           DeploymentLanguage deploymentLanguage, StartAppViewSetting startAppView,
                           VoiceNameSetting voiceName, VoiceKeySetting voiceKey,
                           VoiceWaitingSetting voiceWaiting) {
        this.identity = identity;
        this.settings = settings;
        this.deploymentLanguage = deploymentLanguage;
        this.startAppView = startAppView;
        this.voiceName = voiceName;
        this.voiceKey = voiceKey;
        this.voiceWaiting = voiceWaiting;
    }

    @GetMapping(path = PATH)
    ResponseEntity<?> get(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return ResponseEntity.ok(respond(person.get()));
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> post(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody JsonNode body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!body.isObject()) {
            return invalid("body must be an object");
        }
        Map<String, String> changes = new LinkedHashMap<>();
        // 모르는 속성은 무시한다(계약 규칙) — 아는 키의 값만 본다.
        for (String key : UserSettingService.VALUES.keySet()) {
            JsonNode value = body.get(key);
            // 계정의 기본 모델은 모델 목록의 면이 쓴다 — 그 사람에게 열린 모델인지 거기서 가린다. 울리지 않는 시간과 비우는 날은 대화에서만 정한다.
            if (value == null || UserSettingService.LLM_MODEL.equals(key) || UserSettingService.QUIET_HOURS.equals(key)
                    || UserSettingService.AWAY.equals(key)) {
                continue;
            }
            if (value.isNull()) {
                changes.put(key, null);
                continue;
            }
            if (UserSettingService.BOOLEAN_KEYS.contains(key)) {
                if (!value.isBoolean()) {
                    return invalid(key + " must be true, false or null");
                }
                changes.put(key, Boolean.toString(value.booleanValue()));
                continue;
            }
            if (!value.isTextual()) {
                return invalid(key + " must be a string or null");
            }
            changes.put(key, value.asText());
        }
        try {
            settings.save(person.get(), changes);
        } catch (SettingRejectedException e) {
            return invalid(e.getMessage());
        }
        return ResponseEntity.ok(respond(person.get()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON");
    }

    private UserSettingsResponse respond(PersonKey person) {
        Map<String, String> chosen = settings.chosen(person);
        UserSettings out = new UserSettings(chosen.get(UserSettingService.LANGUAGE), chosen.get(UserSettingService.THEME),
                chosen.get(UserSettingService.TIME_DISPLAY), chosen.get(UserSettingService.CLOCK),
                chosen.get(UserSettingService.TIME_ZONE), chosen.get(UserSettingService.CHAT_SIDE),
                chosen.get(UserSettingService.RESULT_PLACE), chosen.get(UserSettingService.FOLLOW_UPS),
                chosen.get(UserSettingService.EFFORT),
                flag(chosen.get(UserSettingService.ANSWER_SQL_FOLDED)),
                chosen.get(UserSettingService.CHAT_PANE_WIDTH),
                flag(chosen.get(UserSettingService.DB_COLUMN_LABELS)), chosen.get(UserSettingService.ORCHESTRATOR),
                chosen.get(UserSettingService.DEFAULT_CHAT), chosen.get(UserSettingService.START_APP_VIEW),
                chosen.get(UserSettingService.RECENT_APPS),
                chosen.get(UserSettingService.VOICE_NAME), chosen.get(UserSettingService.VOICE_KEY),
                chosen.get(UserSettingService.VOICE_LOGO), chosen.get(UserSettingService.VOICE_WHILE_PRESENTING),
                chosen.get(UserSettingService.VOICE_TONE), chosen.get(UserSettingService.VOICE_TAKING_ON),
                chosen.get(UserSettingService.VOICE_STILL_AFTER), chosen.get(UserSettingService.VOICE_STILL_EVERY));
        VoiceWaitingSetting.Words waiting = voiceWaiting.get();
        // 시간대는 채우지 않는다 — 고르지 않은 사람의 시간은 그 브라우저의 시간대로 읽는다. effort 도 채우지 않는다 — 고르지 않은
        // 사람의 새 대화는 모델 자신의 effort 로 답한다. 대화 칸 폭도 — 끌어 본 적 없는 사람에게는 화면의 기본 폭이 선다.
        AppliedSettings applied = new AppliedSettings(
                chosen.getOrDefault(UserSettingService.LANGUAGE, deploymentLanguage.get()),
                chosen.getOrDefault(UserSettingService.THEME, UserSettingService.DEFAULT_THEME),
                chosen.getOrDefault(UserSettingService.TIME_DISPLAY, UserSettingService.DEFAULT_TIME_DISPLAY),
                chosen.getOrDefault(UserSettingService.CLOCK, UserSettingService.DEFAULT_CLOCK),
                chosen.get(UserSettingService.TIME_ZONE),
                chosen.getOrDefault(UserSettingService.CHAT_SIDE, UserSettingService.DEFAULT_CHAT_SIDE),
                chosen.getOrDefault(UserSettingService.RESULT_PLACE, UserSettingService.DEFAULT_RESULT_PLACE),
                chosen.getOrDefault(UserSettingService.FOLLOW_UPS, UserSettingService.DEFAULT_FOLLOW_UPS),
                chosen.get(UserSettingService.EFFORT),
                Boolean.parseBoolean(chosen.get(UserSettingService.ANSWER_SQL_FOLDED)),
                chosen.get(UserSettingService.CHAT_PANE_WIDTH),
                Boolean.parseBoolean(chosen.get(UserSettingService.DB_COLUMN_LABELS)),
                chosen.getOrDefault(UserSettingService.DEFAULT_CHAT, UserSettingService.DEFAULT_DEFAULT_CHAT),
                chosen.containsKey(UserSettingService.START_APP_VIEW)
                        ? chosen.get(UserSettingService.START_APP_VIEW) : startAppView.get(),
                chosen.containsKey(UserSettingService.VOICE_NAME)
                        ? chosen.get(UserSettingService.VOICE_NAME) : voiceName.get(),
                chosen.containsKey(UserSettingService.VOICE_KEY)
                        ? chosen.get(UserSettingService.VOICE_KEY) : voiceKey.get(),
                chosen.getOrDefault(UserSettingService.VOICE_LOGO, UserSettingService.DEFAULT_VOICE_LOGO),
                chosen.getOrDefault(UserSettingService.VOICE_WHILE_PRESENTING,
                        UserSettingService.DEFAULT_VOICE_WHILE_PRESENTING),
                chosen.getOrDefault(UserSettingService.VOICE_TAKING_ON, waiting.takingOn()),
                chosen.getOrDefault(UserSettingService.VOICE_STILL_AFTER, waiting.stillAfter()),
                chosen.getOrDefault(UserSettingService.VOICE_STILL_EVERY, waiting.stillEvery()));
        return new UserSettingsResponse(out, applied);
    }

    private static Boolean flag(String stored) {
        return stored == null ? null : Boolean.valueOf(stored);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON).body(error("auth.required", "identity token required"));
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(error("settings.invalidValue", message));
    }

    private static ErrorEnvelope error(String code, String message) {
        return new ErrorEnvelope(code, message, null, null);
    }
}
