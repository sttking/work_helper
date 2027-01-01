package com.daquv.quvi.entity;

import jakarta.persistence.*;

import lombok.*;

/**
 * 한 Version 이 쓰는 Training Example — 예제 본문({@link DecisionExample})은 한 번만 저장하고 Version 은 어느 예제를 쓰는지만 갖는다.
 * 정답·상태·메모를 고치면 다른 Version 이 같은 본문을 쓰고 있을 때 새 본문을 만들어 이 행의 {@code exampleId} 를 옮긴다.
 *
 * <p>{@code identity}(컬럼 {@code match_key})는 Version 사이에서 같은 예제를 짝짓는 열쇠다({@code nodeType|…}). 본문이 바뀌어 새 행이 되어도 같다.
 */
@Entity
@Table(name = "quvi_decision_example_version")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DecisionExampleVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decision_example_version")
    @SequenceGenerator(name = "seq_quvi_decision_example_version", sequenceName = "seq_quvi_decision_example_version",
            allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "example_id", nullable = false)
    private Long exampleId;

    // IDENTITY 는 MSSQL 예약어라 컬럼 이름으로 쓰지 않는다
    @Column(name = "match_key", nullable = false, length = 600)
    private String identity;
}
