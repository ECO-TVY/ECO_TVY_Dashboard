package com.ecotvy.adapter.out.persistence.repository;

import com.ecotvy.domain.location.DisposalPoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DisposalPointJpaRepository extends JpaRepository<DisposalPoint, Long> {
    List<DisposalPoint> findByActiveTrue();

    /** 위·경도 사각형(bounding box) 안의 활성 장소 — (latitude, longitude) 인덱스로 범위 조회 */
    @Query("SELECT p FROM DisposalPoint p WHERE p.active = true "
            + "AND p.latitude BETWEEN :minLat AND :maxLat AND p.longitude BETWEEN :minLng AND :maxLng")
    List<DisposalPoint> findActiveInBox(@Param("minLat") double minLat, @Param("maxLat") double maxLat,
                                        @Param("minLng") double minLng, @Param("maxLng") double maxLng);
}
