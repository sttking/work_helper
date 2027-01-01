package com.daquv.quvi.migration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code quvi_universe_config.chat_surface_floors} 의 하한선 값을 옛 등급 이름에서 역할 단계 이름으로 바꾼다. 옛 등급이
 * 들이던 사람과 새 단계가 들이는 사람이 같아서 화면은 바뀌지 않는다 — MASTER 는 System Admin, ADMIN 은 Universe Admin 이나
 * System Admin, CUSTOMER 는 전원이었다.
 *
 * <p>모르는 값은 그대로 둔다 — 읽는 쪽이 그 자리의 기본값으로 떨어뜨린다. 못 읽는 JSON 도 그대로 둔다(읽는 쪽이 전부
 * 기본값으로 읽는다). 계약 — 재실행해도 결과가 같다.
 */
@Slf4j
public class ChatSurfaceFloorRoleMigration implements CustomTaskChange {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Map<String, String> RENAMED = Map.of(
            "MASTER", "SYSTEM_ADMIN",
            "ADMIN", "UNIVERSE_ADMIN",
            "CUSTOMER", "EVERYONE");

    private int rewritten;
    private int unreadable;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Map<Long, String> rows = new LinkedHashMap<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT universe_id, chat_surface_floors FROM quvi_universe_config"
                         + " WHERE chat_surface_floors IS NOT NULL")) {
                while (rs.next()) rows.put(rs.getLong(1), rs.getString(2));
            }
            for (Map.Entry<Long, String> row : rows.entrySet()) {
                String renamed = rename(row.getValue());
                if (renamed == null || renamed.equals(row.getValue())) continue;
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE quvi_universe_config SET chat_surface_floors = ? WHERE universe_id = ?")) {
                    ps.setString(1, renamed);
                    ps.setLong(2, row.getKey());
                    ps.executeUpdate();
                }
                rewritten++;
            }
            log.info("[ChatSurfaceFloorRole] 완료 — rewritten={}, unreadable={}", rewritten, unreadable);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to rename chat surface floors", e);
        }
    }

    /** 못 읽으면 null. */
    private String rename(String json) throws Exception {
        if (json == null || json.isBlank()) {
            return null;
        }
        Map<String, String> floors;
        try {
            floors = MAPPER.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            unreadable++;
            return null;
        }
        Map<String, String> out = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, String> e : floors.entrySet()) {
            String value = e.getValue();
            String next = value == null ? null : RENAMED.get(value.strip().toUpperCase(Locale.ROOT));
            out.put(e.getKey(), next != null ? next : value);
            changed |= next != null;
        }
        return changed ? MAPPER.writeValueAsString(out) : json;
    }

    @Override
    public String getConfirmationMessage() {
        return "Chat surface floors renamed to role levels";
    }

    @Override
    public void setUp() throws SetupException {
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
