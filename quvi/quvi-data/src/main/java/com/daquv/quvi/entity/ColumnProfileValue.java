package com.daquv.quvi.entity;

import jakarta.persistence.*;

import lombok.*;

/** {@link ColumnProfile} 이 관측한 distinct 값 하나와 그 행 수. */
@Entity
@Table(name = "quvi_column_profile_value")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnProfileValue {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_column_profile_value")
    @SequenceGenerator(name = "seq_quvi_column_profile_value", sequenceName = "seq_quvi_column_profile_value",
            allocationSize = 1)
    private Long id;

    @Column(name = "profile_id", nullable = false)
    private Long profileId;

    @Column(name = "item_value", nullable = false, length = 500)
    private String itemValue;

    @Column(name = "frequency")
    private Long frequency;
}
