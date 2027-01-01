package com.daquv.quviagent.sandbox;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.SandboxProfilesApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * 샌드박스 프로필 — System Admin 이 이름 붙여 등록한 컨테이너 환경(이미지와 환경변수)과 대화의 고름. 설정 화면의 컨트롤러와 대화의
 * 설정 도구가 같은 이 서비스를 부른다. 어떤 언어·도구도 여기 없다: 이미지는 배포자가 만들어 참조만 등록한다.
 *
 * <p>계약: 쓰기는 모두 {@link SystemAdmins#require} 로 시작한다 — {@link SystemAdmins.Refused}, {@link Rejected} 를 던질 수 있다. 대화의
 * 고름({@link #choose})은 그 대화를 만든 사람의 일이라 부르는 쪽(대화 서비스)이 가린다. 값은 평문으로 저장된다 — 비밀을 두지 않는다.
 */
@Service
public class SandboxProfiles implements SandboxProfileSource {

    static final String ONLY_SYSTEM_ADMIN = "only a System Admin changes the sandbox profiles";
    static final int MAX_ENV = 32;
    private static final int MAX_VALUE = 1000;
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9._-]{0,62}");
    // 이미지 참조는 docker run 의 인자다 — 첫 글자가 '-' 이면 옵션이 되므로 영숫자로 시작해야 한다.
    private static final Pattern IMAGE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/@-]{0,254}");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    // 에이전트가 컨테이너에 직접 정하는 것(작업 공간)과 docker 클라이언트·이 제품의 이름은 프로필이 덮지 못한다.
    private static final List<String> RESERVED_PREFIXES = List.of("DOCKER_", "QUVI_");
    private static final List<String> RESERVED_NAMES = List.of("HOME");

    /** 저장할 값이 받아들여지지 않았다 — 글은 화면에 보여도 되는 말이다. */
    public static final class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }

    private final SystemAdmins admins;
    private final QuringSandboxProfileRepository profiles;
    private final QuringSandboxProfileEnvRepository envs;
    private final QuringSandboxProfileChoiceRepository choices;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    SandboxProfiles(SystemAdmins admins, QuringSandboxProfileRepository profiles, QuringSandboxProfileEnvRepository envs,
                    QuringSandboxProfileChoiceRepository choices, AuditLog audit,
                    PlatformTransactionManager transactionManager) {
        this.admins = admins;
        this.profiles = profiles;
        this.envs = envs;
        this.choices = choices;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = Clock.systemUTC();
    }

    // ===== System Admin =====

    public boolean mayChange(String person) {
        return admins.holds(person);
    }

    public SandboxProfilesApi.Admin view(String person) {
        admins.require(person, ONLY_SYSTEM_ADMIN);
        return admin();
    }

    public SandboxProfilesApi.Admin create(String person, SandboxProfilesApi.ProfileSave body) {
        admins.require(person, ONLY_SYSTEM_ADMIN);
        Valid valid = valid(body, null);
        String id = UUID.randomUUID().toString();
        LocalDateTime now = now();
        tx.executeWithoutResult(status -> {
            profiles.save(QuringSandboxProfile.builder().profileId(id).profileName(valid.name())
                    .description(valid.description()).image(valid.image()).createdBy(person).createdAt(now).build());
            saveEnv(id, valid);
        });
        record(person, id, "created");
        return admin();
    }

    public SandboxProfilesApi.Admin update(String person, String id, SandboxProfilesApi.ProfileSave body) {
        admins.require(person, ONLY_SYSTEM_ADMIN);
        Valid valid = valid(body, id);
        tx.executeWithoutResult(status -> {
            QuringSandboxProfile row = profiles.findById(id).orElseThrow(() -> new Rejected("no such profile"));
            row.change(valid.name(), valid.description(), valid.image(), person, now());
            profiles.save(row);
            envs.deleteByProfileId(id);
            envs.flush();
            saveEnv(id, valid);
        });
        record(person, id, "changed");
        return admin();
    }

    /** 프로필과 그것을 고른 대화의 고름을 지운다 — 그 대화는 다음 호출에서 배포의 기본 이미지로 돌아온다. */
    public SandboxProfilesApi.Admin delete(String person, String id) {
        admins.require(person, ONLY_SYSTEM_ADMIN);
        tx.executeWithoutResult(status -> {
            if (!profiles.existsById(id)) {
                throw new Rejected("no such profile");
            }
            choices.deleteByProfileId(id);
            envs.deleteByProfileId(id);
            profiles.deleteById(id);
        });
        record(person, id, "deleted");
        return admin();
    }

    // ===== 대화 =====

    /** 사람에게 열린 것 — 이름과 쓰임뿐이다(이미지와 환경변수는 System Admin 의 것). */
    public SandboxProfilesApi.Offered offered(String sessionId) {
        List<SandboxProfilesApi.Option> options = profiles.findAll().stream()
                .sorted(Comparator.comparing(QuringSandboxProfile::getProfileName))
                .map(p -> new SandboxProfilesApi.Option(p.getProfileName(), p.getDescription())).toList();
        String chosen = sessionId == null ? null : profileOf(sessionId).map(SandboxProfile::name).orElse(null);
        return new SandboxProfilesApi.Offered(options, chosen);
    }

    /**
     * 대화가 쓸 프로필을 바꾼다 — 그 대화의 컨테이너는 다음 호출에서 그 환경으로 바뀐다(볼륨은 유지).
     *
     * @param name null 이거나 비면 고름을 거둔다 — 배포의 기본 이미지다
     */
    public void choose(String sessionId, String name) {
        String wanted = name == null ? "" : name.strip();
        if (wanted.isEmpty()) {
            choices.deleteById(sessionId);
            return;
        }
        QuringSandboxProfile profile = profiles.findByProfileName(wanted)
                .orElseThrow(() -> new Rejected("no such sandbox profile"));
        QuringSandboxProfileChoice row = choices.findById(sessionId)
                .orElseGet(() -> new QuringSandboxProfileChoice(sessionId, profile.getProfileId(), now()));
        row.setProfileId(profile.getProfileId());
        row.setChosenAt(now());
        choices.save(row);
    }

    @Override
    public Optional<SandboxProfile> profileOf(String sessionId) {
        return choices.findById(sessionId).flatMap(c -> profiles.findById(c.getProfileId())).map(this::toProfile);
    }

    @Override
    public void forget(String sessionId) {
        choices.deleteById(sessionId);
    }

    // ===== 읽기·검증 =====

    private SandboxProfilesApi.Admin admin() {
        List<SandboxProfilesApi.Profile> out = new ArrayList<>();
        profiles.findAll().stream().sorted(Comparator.comparing(QuringSandboxProfile::getProfileName)).forEach(row -> {
            SandboxProfile p = toProfile(row);
            out.add(new SandboxProfilesApi.Profile(p.id(), p.name(), p.description(), p.image(), p.env(), p.mirrorEnv(),
                    (int) choices.countByProfileId(p.id()), row.getUpdatedBy(),
                    row.getUpdatedAt().toInstant(ZoneOffset.UTC)));
        });
        return new SandboxProfilesApi.Admin(out);
    }

    private SandboxProfile toProfile(QuringSandboxProfile row) {
        Map<String, String> always = new LinkedHashMap<>();
        Map<String, String> mirror = new LinkedHashMap<>();
        for (QuringSandboxProfileEnv e : envs.findByProfileId(row.getProfileId())) {
            // 모르는 범위의 줄은 넣지 않는다 — 언제나 넣는 것으로 읽으면 좁혀 둔 값이 모든 명령에 간다.
            if (QuringSandboxProfileEnv.MIRROR.equals(e.getScope())) {
                mirror.put(e.getEnvName(), e.getEnvValue());
            } else if (QuringSandboxProfileEnv.ALWAYS.equals(e.getScope())) {
                always.put(e.getEnvName(), e.getEnvValue());
            }
        }
        return new SandboxProfile(row.getProfileId(), row.getProfileName(), row.getDescription(), row.getImage(), always,
                mirror);
    }

    private record Valid(String name, String description, String image, Map<String, String> env,
                         Map<String, String> mirrorEnv) {
    }

    private Valid valid(SandboxProfilesApi.ProfileSave body, String id) {
        if (body == null) {
            throw new Rejected("nothing to save");
        }
        String name = body.name() == null ? "" : body.name().strip();
        if (!NAME.matcher(name).matches()) {
            throw new Rejected("the name is 1 to 63 characters of lower-case letters, digits, '.', '_' and '-', "
                    + "starting with a letter or digit");
        }
        profiles.findByProfileName(name).filter(p -> !p.getProfileId().equals(id)).ifPresent(p -> {
            throw new Rejected("a profile with that name exists");
        });
        String image = body.image() == null ? "" : body.image().strip();
        if (!IMAGE.matcher(image).matches()) {
            throw new Rejected("the image is a container image reference (letters, digits, '.', '_', '-', ':', '/', '@'), "
                    + "not starting with a symbol");
        }
        String description = body.description() == null ? "" : body.description().strip();
        if (description.length() > 500) {
            throw new Rejected("the description is at most 500 characters");
        }
        Map<String, String> env = envOf(body.env(), "env");
        Map<String, String> mirrorEnv = envOf(body.mirrorEnv(), "mirrorEnv");
        if (env.size() + mirrorEnv.size() > MAX_ENV) {
            throw new Rejected("at most " + MAX_ENV + " environment variables in all");
        }
        mirrorEnv.keySet().stream().filter(env::containsKey).findFirst().ifPresent(n -> {
            throw new Rejected("'" + n + "' is in both env and mirrorEnv");
        });
        return new Valid(name, description, image, env, mirrorEnv);
    }

    private static Map<String, String> envOf(Map<String, String> given, String field) {
        Map<String, String> out = new LinkedHashMap<>();
        if (given == null) {
            return out;
        }
        given.forEach((rawName, rawValue) -> {
            String name = rawName == null ? "" : rawName.strip();
            if (!ENV_NAME.matcher(name).matches()) {
                throw new Rejected(field + " names are letters, digits and '_' (at most 64), not starting with a digit");
            }
            if (RESERVED_NAMES.contains(name) || RESERVED_PREFIXES.stream().anyMatch(name::startsWith)) {
                throw new Rejected("'" + name + "' is set by the agent and cannot be set by a profile");
            }
            String value = rawValue == null ? "" : rawValue;
            if (value.length() > MAX_VALUE || value.chars().anyMatch(c -> c == 0 || c == '\n' || c == '\r')) {
                throw new Rejected("the value of '" + name + "' is one line of at most " + MAX_VALUE + " characters");
            }
            out.put(name, value);
        });
        return out;
    }

    private void saveEnv(String id, Valid valid) {
        List<QuringSandboxProfileEnv> rows = new ArrayList<>();
        valid.env().forEach((n, v) -> rows.add(new QuringSandboxProfileEnv(UUID.randomUUID().toString(), id, n, v,
                QuringSandboxProfileEnv.ALWAYS)));
        valid.mirrorEnv().forEach((n, v) -> rows.add(new QuringSandboxProfileEnv(UUID.randomUUID().toString(), id, n, v,
                QuringSandboxProfileEnv.MIRROR)));
        envs.saveAll(rows);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private void record(String person, String id, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.SETTING_CHANGED,
                "setting:sandbox-profile:" + id, null, code, null, null));
    }
}
