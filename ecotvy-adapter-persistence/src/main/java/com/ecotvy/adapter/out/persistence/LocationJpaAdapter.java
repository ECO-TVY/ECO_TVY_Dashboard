package com.ecotvy.adapter.out.persistence;

import com.ecotvy.application.port.out.LocationRepositoryPort;
import com.ecotvy.domain.location.DisposalPoint;
import com.ecotvy.domain.location.Location;
import com.ecotvy.domain.waste.WasteType;
import com.ecotvy.adapter.out.persistence.repository.DisposalPointJpaRepository;
import com.ecotvy.adapter.out.persistence.repository.LocationJpaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class LocationJpaAdapter implements LocationRepositoryPort {

    private final LocationJpaRepository locationJpaRepository;
    private final DisposalPointJpaRepository disposalPointJpaRepository;

    @Override
    public Optional<Location> findByCityAndDistrictAndDongAndWasteType(String city, String district, String dong, String wasteType) {
        return locationJpaRepository.findByCityAndDistrictAndDongAndWasteType(
                city, district, dong, WasteType.valueOf(wasteType));
    }

    @Override
    public List<Location> findByCityAndDistrictAndDong(String city, String district, String dong) {
        return locationJpaRepository.findByCityAndDistrictAndDong(city, district, dong);
    }

    @Override
    public Optional<Location> findById(Long id) {
        return locationJpaRepository.findById(id);
    }

    @Override
    public Location save(Location location) {
        return locationJpaRepository.save(location);
    }

    @Override
    public void deleteById(Long id) {
        locationJpaRepository.deleteById(id);
    }

    @Override
    public List<DisposalPoint> findNearbyDisposalPoints(Double latitude, Double longitude, Double radiusKm) {
        // 예전: 활성 장소 전체를 읽어 서비스에서 거리 계산 → 장소가 늘면 요청마다 전체 테이블 조회.
        // 지금: 반경을 감싸는 위·경도 사각형으로 DB에서 먼저 거른다 (인덱스 사용).
        // 사각형 모서리는 원 밖이므로 정확한 거리(하버사인) 필터·정렬은 LocationService가 이어서 한다.
        double latDelta = radiusKm / 111.0; // 위도 1도 ≈ 111km
        double cosLat = Math.max(Math.cos(Math.toRadians(latitude)), 0.01); // 극지방에서 0으로 나누기 방지
        double lngDelta = Math.min(radiusKm / (111.0 * cosLat), 180.0);
        return disposalPointJpaRepository.findActiveInBox(
                latitude - latDelta, latitude + latDelta, longitude - lngDelta, longitude + lngDelta);
    }

    @Override
    public DisposalPoint save(DisposalPoint disposalPoint) {
        return disposalPointJpaRepository.save(disposalPoint);
    }
}

