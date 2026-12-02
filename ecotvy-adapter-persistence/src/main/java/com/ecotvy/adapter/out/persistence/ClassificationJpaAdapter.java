package com.ecotvy.adapter.out.persistence;

import com.ecotvy.application.port.out.ClassificationRepositoryPort;
import com.ecotvy.domain.waste.Classification;
import com.ecotvy.domain.waste.WasteType;
import com.ecotvy.adapter.out.persistence.repository.ClassificationJpaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ClassificationJpaAdapter implements ClassificationRepositoryPort {

    private final ClassificationJpaRepository classificationJpaRepository;

    @Override
    public Classification save(Classification classification) {
        return classificationJpaRepository.save(classification);
    }

    @Override
    public Optional<Classification> findById(Long id) {
        return classificationJpaRepository.findById(id);
    }

    @Override
    public List<Classification> findByUserIdOrderByCreateDtDesc(Long userId, Integer page, Integer size) {
        Pageable pageable = PageRequest.of(page, size);
        return classificationJpaRepository.findByUserIdOrderByCreateDtDesc(userId, pageable);
    }

    @Override
    public List<Classification> findByUserIdAndWasteTypeOrderByCreateDtDesc(
            Long userId, WasteType wasteType, Integer page, Integer size) {
        Pageable pageable = PageRequest.of(page, size);
        return classificationJpaRepository.findByUserIdAndWasteTypeOrderByCreateDtDesc(userId, wasteType, pageable);
    }

    @Override
    public Long countByUserId(Long userId) {
        return classificationJpaRepository.countByUserId(userId);
    }

    @Override
    public Map<WasteType, Long> countByWasteType(Long userId) {
        Map<WasteType, Long> result = new EnumMap<>(WasteType.class);
        for (Object[] row : classificationJpaRepository.countGroupByWasteType(userId)) {
            result.put((WasteType) row[0], ((Number) row[1]).longValue());
        }
        return result;
    }

    @Override
    public Map<YearMonth, Long> countByMonthSince(Long userId, LocalDateTime since) {
        Map<YearMonth, Long> result = new HashMap<>();
        for (Object[] row : classificationJpaRepository.countGroupByMonthSince(userId, since)) {
            YearMonth month = YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue());
            result.put(month, ((Number) row[2]).longValue());
        }
        return result;
    }

    @Override
    public long countReportedByUserId(Long userId) {
        return classificationJpaRepository.countReported(userId);
    }
}
