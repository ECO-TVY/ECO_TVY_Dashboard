package com.ecotvy.adapter.out.persistence.repository;

import com.ecotvy.domain.waste.Classification;
import com.ecotvy.domain.waste.WasteType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ClassificationJpaRepository extends JpaRepository<Classification, Long> {
    List<Classification> findByUserIdOrderByCreateDtDesc(Long userId, Pageable pageable);
    List<Classification> findByUserIdAndWasteTypeOrderByCreateDtDesc(Long userId, WasteType wasteType, Pageable pageable);
    Long countByUserId(Long userId);
    
    @Query("SELECT c.wasteType, COUNT(c) FROM Classification c WHERE c.user.id = :userId GROUP BY c.wasteType")
    List<Object[]> countGroupByWasteType(@Param("userId") Long userId);

    /** [연, 월, 수] — (user_id, CREATE_DT) 인덱스로 범위 조회 */
    @Query("SELECT YEAR(c.createDt), MONTH(c.createDt), COUNT(c) FROM Classification c "
            + "WHERE c.user.id = :userId AND c.createDt >= :since "
            + "GROUP BY YEAR(c.createDt), MONTH(c.createDt)")
    List<Object[]> countGroupByMonthSince(@Param("userId") Long userId, @Param("since") LocalDateTime since);

    @Query("SELECT COUNT(c) FROM Classification c WHERE c.user.id = :userId AND c.isCorrect = false")
    long countReported(@Param("userId") Long userId);

    @Query("SELECT COUNT(c) FROM Classification c WHERE DATE(c.createDt) = CURRENT_DATE")
    Long countTodayClassifications();
}

