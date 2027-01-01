package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.MaskFormatConverter;
import com.daquv.quvi.service.sl.spec.FieldSpec;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

@Entity
@Table(name = "quvi_semantic_column")
@IdClass(SemanticColumn.PK.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SemanticColumn {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_semantic_element")
    @SequenceGenerator(name = "seq_quvi_semantic_element", sequenceName = "seq_quvi_semantic_element", allocationSize = 1)
    @Column(name = "column_id", nullable = false)
    private Long columnId;

    /**
     * 이 행이 사는 version — 논리 id 와 함께 PK 를 이룬다. version 복사가 논리 id 를 보존하므로 이 컬럼이
     * 없으면 같은 id 를 든 다른 version 의 행과 구분되지 않는다.
     */
    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "table_id", nullable = false)
    private Long tableId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "visibility", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @Setter
    private ColumnVisibility visibility;

    @Column(name = "type", length = 50)
    private String type;

    // @Transient — 실 저장은 TextStoreService 로 분할. FieldSpec 상에서는 writable 스칼라로 노출하되,
    // applyColumnDiff 후처리에서 textStore 에 propagate 해야 한다.
    @Transient
    @Setter
    private String description;

    @Column(name = "column_name", length = 4000)
    private String column;

    @Column(name = "label")
    private String label;

    /**
     * 조회 조건에 이 컬럼을 쓸 때 게이트웨이가 값을 암호화할 정책명. null 이면 평문 컬럼이다.
     * {@link #decKey} 와 서로 베끼지 않는다 — 조건 전용(주민번호)·출력 전용(로그 payload) 컬럼이 둘 다
     * 실재한다. 정책명 문법은 게이트웨이 소관이라 형식을 검사하지 않는다.
     */
    @Column(name = "enc_key", length = 200)
    private String encKey;

    /** 결과를 돌려줄 때 게이트웨이가 이 컬럼을 복호화할 정책명. null 이면 복호화하지 않는다. */
    @Column(name = "dec_key", length = 200)
    private String decKey;

    /** null 은 미선언 — import-from-db 는 이 축을 채우지 않는다(DB 는 가산성을 모른다). */
    @Column(name = "additivity", length = 20)
    @Enumerated(EnumType.STRING)
    private ColumnAdditivity additivity;

    /** null 은 미선언 — 표기 차이를 같은 값으로 보지 않는다. 형식은 {@link ColumnNotation}. */
    @Column(name = "notation", length = 100)
    private String notation;

    /**
     * Display Type. null 은 미지정 — 결과에는 물리 {@link #type} 이 나간다. 물리 축이 아니라서
     * import-from-db 는 채우지 않는다(varchar 로 저장한 날짜를 date 로 보이게 하는 것이 이 칸의 일이다).
     * 어휘는 {@link ColumnDisplayType}.
     */
    @Column(name = "display_type", length = 20)
    private String displayType;
    /**
     * null 은 {@link MaskLevel#NONE} 으로 읽는다(기존 행). {@link #encKey}/{@link #decKey} 와 달리
     * <b>게이트웨이와 무관</b>하다 — 부탁하는 상대가 quvi-data 자신이라 PROXY 가 아닌 소스에서도 동작한다.
     */
    // 값이 enum 이름이라 단계가 늘어도 changeset 이 필요 없다.
    @Column(name = "mask_level", length = 30)
    @Enumerated(EnumType.STRING)
    private MaskLevel maskLevel;

    /** 가릴 때 남기는 모양. null 이면 {@link MaskFormat#FULL}. */
    @Column(name = "mask_format", length = 4000)
    @Convert(converter = MaskFormatConverter.class)
    private MaskFormat maskFormat;

    /**
     * 편집 화면 미리보기의 예시 — {@code [{"note","value","expected"}]} JSON. 가리는 판정에는 쓰이지 않는다.
     * 운영자가 적은 값이 SL export 에도 실려 나가므로, 화면은 실제 고객 값 대신 형식만 같은 값을 넣으라고 안내한다.
     */
    @Column(name = "mask_samples", length = 4000)
    private String maskSamples;

    /**
     * API 호출자가 가릴 때 쓸 정책명 — quvi-data 는 값을 해석하지 않고 결과 컬럼 메타데이터에 실어 보낸다. null 은 없음.
     * {@link #maskLevel} 과 독립이다: 정책명이 있으면 바깥 API 로는 원본과 정책명이 나가고, quvi 화면은 {@link #maskLevel} 대로 가린다.
     */
    @Column(name = "mask_policy", length = 200)
    private String maskPolicy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // apply 경로가 이름으로 직접 찾는 FieldSpec — description 은 text_store 부수 저장을, visibility 는
    // 질의 표면 이탈 cascade 를 판단할 때 쓴다. 리터럴을 다시 적으면 FieldSpec 이름 변경 시 조용히
    // 어긋난다 (ApplyFieldSpecUsageTest).
    public static final String DESCRIPTION_FIELD = "description";
    public static final String VISIBILITY_FIELD = "visibility";

    public static final FieldSpec<SemanticColumn> ENC_KEY_FIELD =
            new FieldSpec<>("encKey", SemanticColumn::getEncKey, (e, v) -> e.encKey = v);

    public static final FieldSpec<SemanticColumn> DEC_KEY_FIELD =
            new FieldSpec<>("decKey", SemanticColumn::getDecKey, (e, v) -> e.decKey = v);

    public static final List<FieldSpec<SemanticColumn>> VERSIONED_FIELDS = List.of(
            // column is business key — diff-only (서비스 UI 호환). apply 는 entry.getName() (= column 값) 으로
            // semantic column 을 lookup 하므로 column 자체의 변경은 diff 단계에서 DELETED+ADDED 로 분해된다.
            FieldSpec.readOnly("column", SemanticColumn::getColumn),
            new FieldSpec<>("name", SemanticColumn::getName, (e, v) -> e.name = v),
            new FieldSpec<>("label", SemanticColumn::getLabel, (e, v) -> e.label = v),
            new FieldSpec<>("type", SemanticColumn::getType, (e, v) -> e.type = v),
            new FieldSpec<>(DESCRIPTION_FIELD, SemanticColumn::getDescription, (e, v) -> e.description = v),
            new FieldSpec<>(VISIBILITY_FIELD,
                    e -> e.getVisibility() != null ? e.getVisibility().name() : null,
                    (e, v) -> e.visibility = v != null ? ColumnVisibility.valueOf(v) : null),
            ENC_KEY_FIELD,
            DEC_KEY_FIELD,
            new FieldSpec<>("additivity",
                    e -> e.getAdditivity() != null ? e.getAdditivity().name() : null,
                    (e, v) -> e.additivity = ColumnAdditivity.parse(v)),
            new FieldSpec<>("notation", SemanticColumn::getNotation, (e, v) -> e.notation = ColumnNotation.parse(v)),
            new FieldSpec<>("displayType", SemanticColumn::getDisplayType,
                    (e, v) -> e.displayType = ColumnDisplayType.parse(v)),
            new FieldSpec<>("maskLevel",
                    e -> e.getMaskLevel().name(),
                    (e, v) -> e.maskLevel = MaskLevel.of(v)),
            new FieldSpec<>("maskFormat",
                    e -> e.getMaskFormat() != null ? e.getMaskFormat().token() : null,
                    (e, v) -> e.maskFormat = v != null && !v.isBlank() ? MaskFormat.of(v) : null),
            new FieldSpec<>("maskSamples", SemanticColumn::getMaskSamples,
                    (e, v) -> e.maskSamples = v != null && !v.isBlank() ? v : null),
            new FieldSpec<>("maskPolicy", SemanticColumn::getMaskPolicy,
                    (e, v) -> e.maskPolicy = v != null && !v.isBlank() ? v.strip() : null));

    @Builder
    public SemanticColumn(Long versionId, Long tableId, String name, ColumnVisibility visibility,
                                String type, String description, String column, String label,
                                String encKey, String decKey, ColumnAdditivity additivity,
                                String notation, String displayType, MaskLevel maskLevel, MaskFormat maskFormat,
                                String maskSamples, String maskPolicy) {
        this.versionId = versionId;
        this.tableId = tableId;
        this.name = name;
        this.visibility = visibility;
        this.type = type;
        this.description = description;
        this.column = column;
        this.label = label;
        this.encKey = encKey;
        this.decKey = decKey;
        this.additivity = additivity;
        this.notation = ColumnNotation.parse(notation);
        this.displayType = ColumnDisplayType.parse(displayType);
        this.maskLevel = maskLevel;
        this.maskFormat = maskFormat;
        this.maskSamples = maskSamples;
        this.maskPolicy = maskPolicy;
    }

    /**
     * 물리 축(`column`)은 여기로 갱신하지 않는다 — 컬럼 표기의 정본은 대상 DB 이고 그 축의
     * 갱신 도구는 import-from-db 다. `column` 파라미터를 되살리면 JSON import 가 payload 의
     * 표기를 흘려넣는 통로가 다시 생긴다.
     */
    public void update(String name, ColumnVisibility visibility, String type,
                       String description, String label) {
        if (name != null) this.name = name;
        if (visibility != null) this.visibility = visibility;
        if (type != null) this.type = type;
        if (description != null) this.description = description;
        if (label != null) this.label = label;
    }

    /**
     * 물리 축을 DB 가 본 값으로 맞춘다 — Unverified semantic table 을 import-from-db 가 확인할 때만 부른다. 그때까지의
     * 표기·type 은 DDL 에서 온 것이라 DB 가 이긴다. 다른 호출자를 들이면 {@link #update} 가 막아 둔 통로가 열린다.
     */
    public void adoptPhysical(String column, String type) {
        this.column = column;
        this.type = type;
    }

    /**
     * null 은 "안 건드린다", 빈 문자열은 "지운다" — 부분 갱신 호출자(JSON import 의 키 부재)가 둘을 가른다.
     */
    public void updatePolicyKeys(String encKey, String decKey) {
        if (encKey != null) this.encKey = encKey.isBlank() ? null : encKey.strip();
        if (decKey != null) this.decKey = decKey.isBlank() ? null : decKey.strip();
    }

    public boolean hasKeyName() {
        return encKey != null || decKey != null;
    }

    /** 키 이름이 없던 컬럼에 {@link #updatePolicyKeys} 가 하나라도 걸게 되는가 — 같은 null·빈 문자열 규약으로 읽는다. */
    public boolean wouldGainKeyName(String encKey, String decKey) {
        return !hasKeyName() && ((encKey != null && !encKey.isBlank()) || (decKey != null && !decKey.isBlank()));
    }

    /** {@link #updatePolicyKeys} 가 키 이름을 하나라도 새로 걸거나 다른 이름으로 바꾸는가 — 지우기와 저장된 이름 그대로는 아니다. */
    public boolean wouldSetKeyName(String encKey, String decKey) {
        return setsAnotherKeyName(encKey, this.encKey) || setsAnotherKeyName(decKey, this.decKey);
    }

    private static boolean setsAnotherKeyName(String requested, String stored) {
        return requested != null && !requested.isBlank() && !requested.strip().equals(stored);
    }

    /** null 은 "안 건드린다", 빈 문자열은 "미선언으로 되돌린다" — {@link #updatePolicyKeys} 와 같은 규약. */
    public void updateAdditivity(String additivity) {
        if (additivity != null) this.additivity = ColumnAdditivity.parse(additivity);
    }

    /** null 은 "안 건드린다", 빈 문자열은 "미선언으로 되돌린다" — {@link #updatePolicyKeys} 와 같은 규약. */
    public void updateNotation(String notation) {
        if (notation != null) this.notation = ColumnNotation.parse(notation);
    }

    /** null 은 "안 건드린다", 빈 문자열은 "지정 해제" — {@link #updatePolicyKeys} 와 같은 규약. */
    public void updateDisplayType(String displayType) {
        if (displayType != null) this.displayType = ColumnDisplayType.parse(displayType);
    }

    /**
     * null 은 "안 건드린다" — {@link #updatePolicyKeys} 와 같은 부분 갱신 규약이다.
     * 단계를 {@link MaskLevel#NONE} 으로 내리면 형식도 함께 지운다: 꺼진 컬럼에 남은 형식은 다시 켤 때
     * 운영자가 고르지 않은 모양으로 되살아난다.
     */
    public void updateMasking(MaskLevel maskLevel, MaskFormat maskFormat) {
        if (maskLevel != null) {
            this.maskLevel = maskLevel;
            if (maskLevel == MaskLevel.NONE) {
                this.maskFormat = null;
                this.maskSamples = null;
                return;
            }
        }
        if (maskFormat != null) this.maskFormat = maskFormat;
    }

    /** null 은 그대로, 빈 문자열은 지움. */
    public void updateMaskPolicy(String maskPolicy) {
        if (maskPolicy != null) this.maskPolicy = maskPolicy.isBlank() ? null : maskPolicy.strip();
    }

    /** null 은 그대로, 빈 문자열은 지움. 꺼진 컬럼에는 남기지 않는다 — {@link #updateMasking} 과 같은 이유다. */
    public void updateMaskSamples(String maskSamples) {
        if (maskSamples == null || getMaskLevel() == MaskLevel.NONE) {
            if (getMaskLevel() == MaskLevel.NONE) this.maskSamples = null;
            return;
        }
        this.maskSamples = maskSamples.isBlank() ? null : maskSamples;
    }

    public MaskLevel getMaskLevel() {
        return maskLevel == null ? MaskLevel.NONE : maskLevel;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        fillDerivedName();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
        fillDerivedName();
    }

    public String getName() {
        if (name != null && !name.isBlank()) return name;
        return (column != null && !column.isBlank()) ? column : name;
    }

    private void fillDerivedName() {
        if (name != null && !name.isBlank()) return;
        if (column != null && !column.isBlank()) {
            this.name = column;
        }
    }

    /**
     * 논리 id 는 version 안에서만 유일하다 — version 복사가 같은 값을 그대로 옮기기 때문이다.
     * 행을 지목하려면 언제나 두 값이 함께 필요하다.
     */
    @NoArgsConstructor
    @AllArgsConstructor
    @Getter
    @EqualsAndHashCode
    public static class PK implements Serializable {
        private Long columnId;
        private Long versionId;
    }
}
