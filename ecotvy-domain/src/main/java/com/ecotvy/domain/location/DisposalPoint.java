package com.ecotvy.domain.location;

import com.ecotvy.domain.common.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.*;

@Entity
// 근처 배출 장소: 위·경도 범위 조회
@Table(name = "disposal_points", indexes = @Index(name = "idx_disposal_points_lat_lng", columnList = "latitude, longitude"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DisposalPoint extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name; // 배출 장소 이름

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Column(nullable = false)
    private String address;

    private String description; // 설명

    @Column(nullable = false)
    @Builder.Default
    private Boolean active = true;
}

