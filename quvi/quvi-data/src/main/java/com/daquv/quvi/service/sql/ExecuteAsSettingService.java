package com.daquv.quvi.service.sql;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.TextStoreOwnedColumnsMigration;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * DB Source 의 Execute as subject 설정 — 켜진 연결에서 누구를 어떤 롤 이름으로 부를지.
 *
 * <p>켤 수 있는 조합은 저장 시점에 거른다. 전환 수단이 없는 방언에서 켜면 모든 실행이 거부되는데 그것은 설정
 * 시점에 알아야 하는 사실이지 첫 실행에서 알아도 되는 사실이 아니다 — 도달 불가 조합을 등록 시점에 거부하는
 * 규약과 같다. 고객 DB 의 권한(MySQL·MariaDB 연결 계정의 직접 권한 등)은 저장 시점이 아니라 실행 시점에
 * 거른다({@link JdbcSubjectSession}).
 *
 * <p>⛔ 읽을 수 없는 칸을 "꺼짐" 으로 접지 말 것 — 그러면 설정이 깨진 연결이 연결 계정으로 조용히
 * 나간다. 켰다고 믿는 운영자와 켜기 전과 같은 실행이 공존하는 상태가 이 설정이 없애려는 것이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecuteAsSettingService {

    // 저장 칸의 크기 — DBMS 에 따라 byte 로 센다.
    public static final int ROLE_TEMPLATE_MAX_BYTES = 500;

    /**
     * 롤 이름에 허용하는 문자. 방언 규칙으로 인용해 넣으므로 이것은 두 번째 겹이다 — 따옴표·공백·
     * 제어문자가 식별자 자리에 앉는 일을 인용 규칙 하나에 맡기지 않는다.
     */
    private static final Pattern ROLE_NAME = Pattern.compile("^[\\p{L}\\p{N}_.@-]{1,128}$");

    private final DesignatedOperator designatedOperator;
    private final DbSourceRepository dbConnectionRepository;
    private final CheckpointVersionService versions;
    private final TextStoreOwnedColumnsMigration oldPlace;

    /** 켤 수 있는 방언 — 판정과 이유는 {@link JdbcSubjectSession#support} 한 곳이다. */
    public static boolean supports(DbType dbType) {
        return dbType != null && JdbcSubjectSession.support(dbType) == null;
    }

    /**
     * @return 칸이 없으면 {@link ExecuteAsSettingDto#OFF}
     * @throws BusinessException 칸은 있는데 읽을 수 없을 때 — 호출자가 실행 경로면 그 실행은 거부된다
     */
    @Transactional(readOnly = true)
    public ExecuteAsSettingDto current(Long connectionId) {
        if (connectionId == null) {
            return ExecuteAsSettingDto.OFF;
        }
        // 실행마다 저장소에서 읽는다 — process 안에 들고 있으면 다른 instance 에서 켠 사실이 재기동 전까지 닿지 않고,
        // 그 사이 실행은 연결 계정의 넓은 권한으로 나간다.
        return load(connectionId);
    }

    private ExecuteAsSettingDto load(Long connectionId) {
        DbSource row = dbConnectionRepository.findById(connectionId).orElse(null);
        if (row == null) {
            return ExecuteAsSettingDto.OFF;
        }
        if (!Boolean.TRUE.equals(row.getExecuteAsEnabled())) {
            // 빈 칸이 "꺼짐" 인지 "아직 옮기지 못함" 인지는 옛 자리를 봐야 안다 — 뒤의 경우를 꺼짐으로 읽으면 연결 계정으로 나간다.
            if (oldPlace.executeAsStillInOldPlace(connectionId)) {
                throw new ExecuteAsRefusedException(
                        "이 DB Source 의 Execute as subject 설정을 아직 옮기지 못해 실행하지 않았습니다"
                                + " — 잠시 뒤 다시 시도하십시오.");
            }
            return ExecuteAsSettingDto.OFF;
        }
        // 켜졌는데 서식이 없는 칸은 저장이 만들지 않는다 — 옛 저장 모양을 옮길 때 읽을 수 없던 설정이 이렇게 남는다.
        if (row.getExecuteAsRoleTemplate() == null || row.getExecuteAsRoleTemplate().isBlank()) {
            log.warn("[ExecuteAs] connId={} 의 설정을 읽을 수 없다 — 이 연결의 실행은 거부된다", connectionId);
            throw new ExecuteAsRefusedException(
                    "이 DB Source 의 Execute as subject 설정을 읽을 수 없어 실행하지 않았습니다"
                            + " — 설정을 다시 저장하십시오.");
        }
        return new ExecuteAsSettingDto(true, row.getExecuteAsRoleTemplate(),
                Boolean.TRUE.equals(row.getExecuteAsLowercase()));
    }

    @Transactional
    public ExecuteAsSettingDto save(DbSource connection, ExecuteAsSettingDto incoming) {
        if (connection == null || connection.getId() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장된 DB Source 에만 설정할 수 있습니다.");
        }
        DbSource row = dbConnectionRepository.findById(connection.getId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        ExecuteAsSettingDto before;
        try {
            before = current(connection.getId());
        } catch (BusinessException unreadable) {
            // 망가진 칸을 고치려는 저장이 그 칸을 읽느라 막히면 안 된다 — 이전 모습은 모른다.
            before = null;
        }
        ExecuteAsSettingDto dto = keepUnsent(before, incoming);
        if (!dto.isEnabled()) {
            row.applyExecuteAs(false, null, false);
            dbConnectionRepository.save(row);
            recordChange(connection, before, ExecuteAsSettingDto.OFF);
            return ExecuteAsSettingDto.OFF;
        }
        String cannot = cannotSwitchReason(connection);
        if (cannot != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, cannot);
        }
        String template = dto.roleTemplate() == null ? "" : dto.roleTemplate().trim();
        if (!template.contains(ExecuteAsSettingDto.USER_ID_TOKEN)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "롤 이름 서식에는 " + ExecuteAsSettingDto.USER_ID_TOKEN + " 자리가 있어야 합니다"
                            + " — 없으면 모든 주체가 같은 롤로 실행됩니다.");
        }
        if (template.getBytes(StandardCharsets.UTF_8).length > ROLE_TEMPLATE_MAX_BYTES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "롤 이름 서식은 " + ROLE_TEMPLATE_MAX_BYTES + " byte 를 넘을 수 없습니다.");
        }
        ExecuteAsSettingDto normalized = new ExecuteAsSettingDto(true, template, dto.isLowercase());
        row.applyExecuteAs(true, template, dto.isLowercase());
        dbConnectionRepository.save(row);
        recordChange(connection, before, normalized);
        return normalized;
    }

    // 보내지 않은 칸은 저장된 값을 남긴다 — 서식만 보낸 저장이 스위치를 꺼 버리면 그 뒤 실행이 연결 계정의
    // 넓은 권한으로 조용히 나간다. 끄는 것은 스위치를 꺼짐으로 보낸 저장뿐이다.
    private static ExecuteAsSettingDto keepUnsent(ExecuteAsSettingDto before, ExecuteAsSettingDto incoming) {
        ExecuteAsSettingDto sent = incoming == null ? new ExecuteAsSettingDto(null, null, null) : incoming;
        if (before == null) {
            if (sent.enabled() == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Execute as subject 설정을 읽을 수 없어 켜짐 여부를 이어받지 못했습니다"
                                + " — 켤지 끌지를 함께 보내십시오.");
            }
            return sent;
        }
        return new ExecuteAsSettingDto(
                sent.enabled() != null ? sent.enabled() : before.enabled(),
                sent.roleTemplate() != null ? sent.roleTemplate() : before.roleTemplate(),
                sent.lowercase() != null ? sent.lowercase() : before.lowercase());
    }

    private void recordChange(DbSource connection, ExecuteAsSettingDto before, ExecuteAsSettingDto after) {
        // 카탈로그 전체의 판정에서 꺼낸다 — 이 소스만으로 조합하면 좌표가 겹치는 소스의 schema 한정자가 빠진다.
        String label = DbSourceService.labelsOf(dbConnectionRepository.findAll())
                .getOrDefault(connection.getId(), "#" + connection.getId());
        versions.record(VersionItem.of(VersionItemKind.EXECUTE_AS, "db:" + connection.getId() + ":executeAs",
                        versionLabel(label)), before == null ? null : stateOf(before), stateOf(after));
    }

    /** 이력이 이 설정을 부르는 이름 — 이력을 읽을 때 카탈로그의 지금 줄로 다시 짓는 데도 쓴다. */
    public static String versionLabel(String sourceLine) {
        return sourceLine + " · Execute as subject";
    }

    private static Map<String, Object> stateOf(ExecuteAsSettingDto d) {
        // 꺼진 설정의 서식은 쓰이지 않는다 — 꺼짐은 꺼짐 하나로 남긴다.
        return d.isEnabled()
                ? VersionState.of("enabled", true, "roleTemplate", d.roleTemplate(), "lowercase", d.isLowercase())
                : VersionState.of("enabled", false, "roleTemplate", null, "lowercase", false);
    }

    /**
     * 켜진 DB Source 를 켤 수 없는 조합으로 바꾸는 수정을 거부한다. {@code edited} 는 수정이 반영된 모습이다.
     * 설정을 읽을 수 없어도 거부한다 — 켜져 있을지 모르는 것을 꺼짐으로 읽지 않는다.
     */
    public void rejectEditThatStrandsSetting(DbSource edited) {
        String cannot = cannotSwitchReason(edited);
        if (cannot == null) {
            return;
        }
        ExecuteAsSettingDto setting;
        try {
            setting = load(edited.getId());
        } catch (BusinessException unreadable) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 수정을 저장하지 않았습니다 — Execute as subject 설정을 읽을 수 없습니다."
                            + " 그 설정을 먼저 다시 저장하십시오.");
        }
        if (setting.isEnabled()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 수정을 저장하지 않았습니다 — Execute as subject 가 켜져 있습니다. " + cannot
                            + " Execute as subject 를 먼저 끄십시오.");
        }
    }

    private static String cannotSwitchReason(DbSource connection) {
        DbTransport.Support transport = connection.transport().support(DbTransport.Operation.SESSION_SUBJECT_SWITCH);
        if (!transport.available()) {
            return transport.reason();
        }
        String dialect = connection.getDbType() == null ? "방언이 없습니다." : JdbcSubjectSession.support(connection.getDbType());
        if (dialect != null) {
            return "이 방언(" + connection.getDbType() + ")에서는 켤 수 없습니다 — " + dialect;
        }
        return null;
    }

    /**
     * 켜진 연결에서 이 실행이 취할 롤 이름.
     *
     * @throws BusinessException 주체가 비었거나, 더 이상 유효하지 않거나, 서식이 낸 이름이 허용 문자 밖일 때 —
     *                           호출자는 실행하지 않는다
     */
    public String roleNameFor(DbSource connection, String userId) {
        ExecuteAsSettingDto setting = current(connection.getId());
        if (!setting.isEnabled()) {
            throw new IllegalStateException("꺼진 연결의 롤 이름을 물었다: connId=" + connection.getId());
        }
        // 주체가 요청한 사람이든 Operator 든 무효의 뜻은 하나다 — 판정은 DesignatedOperator 에 묻고, 문구만
        // 실행 주체로 쓴다. 여기서 따로 판정하면 무효 기준이 바뀔 때 한쪽만 바뀐다.
        if (!designatedOperator.isValid(userId)) {
            throw new ExecuteAsRefusedException(
                    userId == null || userId.isBlank()
                            ? "실행 주체가 비어 있어 실행하지 않았습니다 — 이 DB Source 는 실행 주체의 권한으로만 나갑니다."
                            : "실행 주체 '" + userId + "' 가 더 이상 유효하지 않아 실행하지 않았습니다 — 다른 신원으로 대신하지 않습니다.");
        }
        String template = setting.roleTemplate() == null ? "" : setting.roleTemplate();
        String role = template.replace(ExecuteAsSettingDto.USER_ID_TOKEN, userId);
        if (setting.isLowercase()) {
            role = role.toLowerCase(Locale.ROOT);
        }
        if (!ROLE_NAME.matcher(role).matches()) {
            throw new ExecuteAsRefusedException(
                    "실행 주체를 롤 이름으로 만들 수 없어 실행하지 않았습니다 — 허용 문자 밖: '" + role + "'");
        }
        return role;
    }
}
