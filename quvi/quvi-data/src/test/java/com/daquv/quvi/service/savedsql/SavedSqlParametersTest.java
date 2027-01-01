package com.daquv.quvi.service.savedsql;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 사람이 chip SQL 에 쓴 선언은 템플릿의 자리를 하나도 빠뜨리지 않아야 하고, 자동 날짜(SERVER_RELATIVE)는
 * 서버 catalog 의 이름만, 목록(STRING_ENUM)·글자(STRING)는 따옴표 안 자리만, 정수(INTEGER)는 따옴표 밖 자리만 받고 범위·길이를
 * 저장해 둔다. Data Endpoint 의 선언은 자동 날짜를 받지 않는다.
 *
 * Rule: CR-C37, CR-I3, MSF-IR8
 */
class SavedSqlParametersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> CATALOG = Set.of("today", "yesterday");

    @Test
    void every_place_of_the_template_must_be_declared() {
        String template = "SELECT * FROM t WHERE d = '{{base}}' AND c = '{{code}}'";
        List<Map<String, Object>> declared = List.of(Map.of("name", "base", "type", "DATE", "default", "2026-10-31"));

        assertThatThrownBy(() -> SavedSqlParameters.parseDeclared(MAPPER, declared, template, CATALOG))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("{{code}}");
    }

    @Test
    void a_server_relative_date_is_declared_only_by_a_catalog_name() {
        String template = "SELECT * FROM t WHERE d = '{{yesterday}}'";

        assertThat(SavedSqlParameters.parseDeclared(MAPPER,
                List.of(Map.of("name", "yesterday", "type", "SERVER_RELATIVE")), template, CATALOG)
                .formatFieldsJson(MAPPER)).contains("SERVER_RELATIVE");
        assertThatThrownBy(() -> SavedSqlParameters.parseDeclared(MAPPER,
                List.of(Map.of("name", "lastweek", "type", "SERVER_RELATIVE")),
                "SELECT * FROM t WHERE d = '{{lastweek}}'", CATALOG))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_list_sits_only_inside_quotes() {
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "code", "type", "STRING_ENUM", "values", List.of("A", "B"), "default", "A"));

        assertThatThrownBy(() -> SavedSqlParameters.parseDeclared(MAPPER, declared,
                "SELECT * FROM t WHERE c = {{code}}", CATALOG))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_list_place_between_quote_characters_but_outside_a_literal_is_refused() {
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "code", "type", "STRING_ENUM", "values", List.of("A", "B"), "default", "A"));

        // 양옆 글자는 ' 지만 자리는 리터럴 밖이다 — 빈 리터럴 '' 두 개 사이, 그리고 \ 를 따옴표 escape 로 읽는 DBMS 와
        // 글자로 읽는 DBMS 중 한쪽에서.
        for (String sql : List.of(
                "SELECT * FROM t WHERE c = ''{{code}}''",
                "SELECT * FROM t WHERE c = '\\''{{code}}''",
                "SELECT * FROM t WHERE c = '\\'{{code}}'")) {
            assertThatThrownBy(() -> SavedSqlParameters.parseDeclared(MAPPER, declared, sql, CATALOG))
                    .as(sql)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("'{{code}}'");
        }
    }

    @Test
    void a_list_place_that_is_a_literal_of_its_own_is_taken_past_comments_and_quoted_names() {
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "code", "type", "STRING_ENUM", "values", List.of("A", "B"), "default", "A"));
        String sql = "-- don't drop rows\nSELECT \"it's\" FROM t /* a 'b */ WHERE n = 'O''Neil' AND c = '{{code}}'";

        assertThat(SavedSqlParameters.parseDeclared(MAPPER, declared, sql, CATALOG).isEmpty()).isFalse();
    }

    @Test
    void a_name_is_declared_once_whatever_its_types() {
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "x", "type", "DATE", "default", "2026-10-31"),
                Map.of("name", "x", "type", "DATE_RANGE", "default", List.of("2026-10-01", "2026-10-31")));

        assertThatThrownBy(() -> SavedSqlParameters.parse(MAPPER, declared,
                "SELECT * FROM t WHERE d = '{{x}}' AND d BETWEEN '{{x_start}}' AND '{{x_end}}'"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'x' is used twice");
    }

    @Test
    void an_integer_and_a_string_keep_their_bounds_through_storage_and_an_import_checks_their_places() {
        String template = "SELECT * FROM t WHERE n BETWEEN {{low}} AND 9 AND c = '{{code}}'";
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "low", "type", "INTEGER", "min", 1, "max", 9, "default", 3),
                Map.of("name", "code", "type", "STRING", "maxLength", 4, "default", "A1"));

        String stored = SavedSqlParameters.parseDeclared(MAPPER, declared, template, CATALOG).formatFieldsJson(MAPPER);

        assertThat(SavedSqlParameters.fromFormatFields(MAPPER, stored).schema(MAPPER).path("properties")
                .path("low").path("maximum").asLong()).isEqualTo(9);
        SavedSqlParameters.requireStoredShape(MAPPER, stored, template);
        assertThatThrownBy(() -> SavedSqlParameters.requireStoredShape(MAPPER, stored,
                "SELECT * FROM t WHERE n = '{{low}}' AND c = '{{code}}'"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside quotes");
        assertThatThrownBy(() -> SavedSqlParameters.requireStoredShape(MAPPER, stored.replace("\"maxLength\":4", "\"maxLength\":101"),
                template))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxLength");
    }

    @Test
    void a_data_endpoint_does_not_declare_a_server_relative_date() {
        assertThatThrownBy(() -> SavedSqlParameters.parse(MAPPER,
                List.of(Map.of("name", "yesterday", "type", "SERVER_RELATIVE")),
                "SELECT * FROM t WHERE d = '{{yesterday}}'"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void the_declarations_given_back_make_the_same_parameters_again_keeping_a_dates_digits() {
        String sql = "SELECT * FROM t WHERE ym = '{{month}}' AND d BETWEEN '{{span_start}}' AND '{{span_end}}' "
                + "AND c = '{{code}}' AND n > {{top}} AND s = '{{word}}'";
        List<Map<String, Object>> declared = List.of(
                Map.of("name", "month", "type", "DATE", "default", "202601"),
                Map.of("name", "span", "type", "DATE_RANGE", "default", List.of("2026-01-01", "2026-01-31")),
                Map.of("name", "code", "type", "STRING_ENUM", "values", List.of("A", "B"), "default", "B"),
                Map.of("name", "top", "type", "INTEGER", "min", 1, "max", 9, "default", 3),
                Map.of("name", "word", "type", "STRING", "maxLength", 20, "default", "x"));
        SavedSqlParameters first = SavedSqlParameters.parse(MAPPER, declared, sql);

        SavedSqlParameters again = SavedSqlParameters.parse(MAPPER, first.declarations(MAPPER), sql);

        assertThat(again.formatFieldsJson(MAPPER)).isEqualTo(first.formatFieldsJson(MAPPER)).contains("\"202601\"");
    }
}
