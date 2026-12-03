package com.ecotvy.application.service;

import com.ecotvy.application.dto.AIClassificationResponse;
import com.ecotvy.application.dto.ActiveModelInfo;
import com.ecotvy.application.dto.ClassificationResult;
import com.ecotvy.application.dto.DisposalPointDto;
import com.ecotvy.application.dto.LocationDisposalInfo;
import com.ecotvy.application.image.ImageInspector;
import com.ecotvy.application.port.in.ClassifyWasteUseCase;
import com.ecotvy.application.port.in.LocationServiceUseCase;
import com.ecotvy.application.port.out.*;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import com.ecotvy.common.exception.ResourceNotFoundException;
import com.ecotvy.domain.location.AddressParts;
import com.ecotvy.domain.user.User;
import com.ecotvy.domain.waste.Classification;
import com.ecotvy.domain.waste.WasteType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 사진 분류 흐름.
 *
 * <pre>
 *  1. 사용자 확인
 *  2. 이미지 검증 (매직 바이트·해상도)          ─┐
 *  3. 큰 이미지는 AI 전송용으로 축소              │ 트랜잭션 밖
 *  4. AI 분류 요청 + 응답 검증                   │ (DB 커넥션을 붙잡지 않음)
 *  5. 원본 이미지 저장 (S3)                     ─┘
 *  6. 분류 결과·사용자 통계 저장                  ← 짧은 트랜잭션. 실패하면 5의 이미지를 지운다(보상)
 *  7. 근처 배출 장소·서명 URL로 응답 구성          ← 트랜잭션 밖
 * </pre>
 *
 * 예전에는 클래스 전체가 하나의 트랜잭션이어서 S3 업로드와 AI 호출(최대 수 초) 동안 DB 커넥션을 점유했고,
 * AI 실패가 모두 500으로 나갔다. 지금은 AI를 먼저 호출해 실패하면 저장소에 아무것도 남기지 않으며,
 * 실패 원인에 따라 503(9000)·502(9001)·400(5001/5002)으로 구분해 응답한다.
 */
@Slf4j
@Service
public class ClassifyWasteService implements ClassifyWasteUseCase {

    private static final String DEFAULT_MODEL_VERSION = "v1.0.0";
    /** 이보다 큰 이미지는 AI로 보내기 전에 축소 */
    private static final int RESIZE_THRESHOLD_BYTES = 3 * 1024 * 1024;
    private static final int MAX_WIDTH = 1024;
    private static final int MAX_HEIGHT = 1024;
    private static final int MAX_LABELS = 20;
    private static final int MAX_LABEL_LENGTH = 100;
    private static final int MAX_MODEL_VERSION_LENGTH = 50;

    private final UserRepositoryPort userRepositoryPort;
    private final ClassificationRepositoryPort classificationRepositoryPort;
    private final AIClassificationPort aiClassificationPort;
    private final ImageStoragePort imageStoragePort;
    private final LocationRepositoryPort locationRepositoryPort;
    private final LocationServiceUseCase locationServiceUseCase;
    private final AdminRepositoryPort adminRepositoryPort;
    private final CachePort cachePort;
    private final TransactionTemplate transactionTemplate;

    public ClassifyWasteService(UserRepositoryPort userRepositoryPort,
                                ClassificationRepositoryPort classificationRepositoryPort,
                                AIClassificationPort aiClassificationPort,
                                ImageStoragePort imageStoragePort,
                                LocationRepositoryPort locationRepositoryPort,
                                LocationServiceUseCase locationServiceUseCase,
                                AdminRepositoryPort adminRepositoryPort,
                                CachePort cachePort,
                                PlatformTransactionManager transactionManager) {
        this.userRepositoryPort = userRepositoryPort;
        this.classificationRepositoryPort = classificationRepositoryPort;
        this.aiClassificationPort = aiClassificationPort;
        this.imageStoragePort = imageStoragePort;
        this.locationRepositoryPort = locationRepositoryPort;
        this.locationServiceUseCase = locationServiceUseCase;
        this.adminRepositoryPort = adminRepositoryPort;
        this.cachePort = cachePort;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public ClassificationResult classifyWaste(Long userId, byte[] imageBytes) {
        // 1. 사용자 확인 (없는 사용자면 이미지 처리·외부 호출 전에 중단)
        if (userRepositoryPort.findById(userId).isEmpty()) {
            throw new ResourceNotFoundException("User not found");
        }

        // 2. 이미지 검증: 허용 형식·크기·해상도가 아니면 400 (5001/5002)
        ImageInspector.Inspected image = ImageInspector.inspect(imageBytes, MAX_UPLOAD_BYTES);

        // 3. AI 전송용 이미지 (큰 파일만 축소, 저장은 원본)
        byte[] forAi = imageBytes.length > RESIZE_THRESHOLD_BYTES ? resizeForAi(imageBytes) : imageBytes;

        // 4. AI 분류 — 실패하면 어댑터가 AI_SERVER_UNREACHABLE(503)을 던짐. 아직 아무것도 저장하지 않았으므로 정리할 것 없음
        ActiveModelInfo activeModel = getActiveModel();
        AIClassificationResponse aiResponse = aiClassificationPort.classify(
                forAi, activeModel.version(), activeModel.serverUrl());
        ValidatedAiResult ai = validate(aiResponse, activeModel.version());

        // 5. 원본 이미지 저장 (키 확장자·Content-Type은 판별한 형식으로)
        String imageUrl = imageStoragePort.uploadImage(imageBytes, image.format(), userId.toString());

        // 6. DB 저장 (짧은 트랜잭션). 실패하면 방금 올린 이미지를 지워 고아 객체가 남지 않게 한다
        Saved saved;
        try {
            saved = transactionTemplate.execute(status -> save(userId, imageUrl, ai));
        } catch (RuntimeException e) {
            imageStoragePort.deleteImage(imageUrl);
            throw e;
        }
        Objects.requireNonNull(saved);

        // 7. 응답 구성 (근처 배출 장소 조회 실패는 분류 결과에 영향 주지 않음)
        Classification c = saved.classification();
        return ClassificationResult.builder()
                .classificationId(c.getId())
                .wasteType(c.getWasteType().name())
                .wasteTypeDisplayName(c.getWasteType().getDisplayName())
                .confidence(c.getConfidence())
                .labels(c.getLabels())
                .imageUrl(imageStoragePort.presignedUrl(c.getImageUrl()))
                .disposalGuide(c.getDisposalGuide())
                .disposalDay(c.getDisposalDay())
                .disposalTime(c.getDisposalTime())
                .nearbyDisposalPoints(nearbyPoints(saved.latitude(), saved.longitude()))
                .build();
    }

    /** 축소 실패(예: JDK가 못 읽는 WEBP)는 원본 그대로 보낸다 — 해상도는 이미 검사했으므로 안전 */
    private byte[] resizeForAi(byte[] imageBytes) {
        try {
            return imageStoragePort.resizeImage(imageBytes, MAX_WIDTH, MAX_HEIGHT);
        } catch (RuntimeException e) {
            log.warn("Image resize failed; sending original to AI ({})", e.getMessage());
            return imageBytes;
        }
    }

    private record ValidatedAiResult(WasteType wasteType, double confidence, List<String> labels, String modelVersion) {
    }

    private record Saved(Classification classification, Double latitude, Double longitude) {
    }

    /**
     * AI 서버 응답 검증. 모델 서버는 관리자가 등록한 외부 시스템이므로 응답을 그대로 믿지 않는다.
     * (알 수 없는 종류 → 예전에는 WasteType.valueOf의 IllegalArgumentException이 500으로 나갔음)
     */
    static ValidatedAiResult validate(AIClassificationResponse r, String requestedVersion) {
        if (r == null || r.getWasteType() == null || r.getConfidence() == null) {
            throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID);
        }
        WasteType type;
        try {
            type = WasteType.valueOf(r.getWasteType().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            log.warn("AI server returned unknown wasteType: {}", r.getWasteType());
            throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID);
        }
        double confidence = r.getConfidence();
        if (Double.isNaN(confidence) || confidence < 0 || confidence > 1) {
            log.warn("AI server returned out-of-range confidence: {}", confidence);
            throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID);
        }
        List<String> labels = r.getLabels() == null ? List.of() : r.getLabels().stream()
                .filter(Objects::nonNull)
                .limit(MAX_LABELS)
                .map(l -> l.length() > MAX_LABEL_LENGTH ? l.substring(0, MAX_LABEL_LENGTH) : l)
                .toList();
        String version = r.getModelVersion() == null || r.getModelVersion().isBlank()
                ? requestedVersion : r.getModelVersion();
        if (version != null && version.length() > MAX_MODEL_VERSION_LENGTH) {
            version = version.substring(0, MAX_MODEL_VERSION_LENGTH);
        }
        return new ValidatedAiResult(type, confidence, labels, version);
    }

    /** 트랜잭션 안: 사용자를 다시 읽어(외부 호출 동안 바뀌었을 수 있음) 결과 저장 + 통계 증가 */
    private Saved save(Long userId, String imageUrl, ValidatedAiResult ai) {
        User user = userRepositoryPort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Classification classification = Classification.builder()
                .user(user)
                .imageUrl(imageUrl)
                .wasteType(ai.wasteType())
                .confidence(ai.confidence())
                .labels(ai.labels())
                .aiModelVersion(ai.modelVersion())
                .build();
        setDisposalInfo(classification, user);
        Classification saved = classificationRepositoryPort.save(classification);

        user.incrementClassification();
        userRepositoryPort.save(user);
        return new Saved(saved, user.getLatitude(), user.getLongitude());
    }

    private List<DisposalPointDto> nearbyPoints(Double latitude, Double longitude) {
        if (latitude == null || longitude == null) {
            return List.of(); // 좌표가 없는 계정(관리자 등)
        }
        try {
            return locationServiceUseCase.getNearbyDisposalPoints(latitude, longitude, 2.0);
        } catch (RuntimeException e) {
            log.warn("Nearby disposal point lookup failed; returning classification without it", e);
            return List.of();
        }
    }

    private ActiveModelInfo getActiveModel() {
        // 캐시에서 먼저 조회 (관리자가 활성 모델을 바꾸면 AdminService가 무효화)
        ActiveModelInfo cached = cachePort.get(CacheKeys.ACTIVE_MODEL, ActiveModelInfo.class);
        if (cached != null) {
            return cached;
        }

        // DB에서 조회. 활성 모델이 없으면 기본 버전 + 설정의 기본 서버(serverUrl=null)
        ActiveModelInfo active = adminRepositoryPort.findActiveAIModel()
                .map(model -> new ActiveModelInfo(model.getVersion(), model.getModelUrl()))
                .orElse(new ActiveModelInfo(DEFAULT_MODEL_VERSION, null));

        // 캐시에 저장 (1시간)
        cachePort.put(CacheKeys.ACTIVE_MODEL, active, 3600);
        return active;
    }

    private void setDisposalInfo(Classification classification, User user) {
        // 주소가 없거나 "시도 시군구 동"으로 나눌 수 없는 계정은 지역 배출 규정 없이 분류 결과만 저장
        Optional<AddressParts> parsed = AddressParts.parse(user.getAddress());
        if (parsed.isPresent()) {
            String city = parsed.get().city();
            String district = parsed.get().district();
            String dong = parsed.get().dong();

            // 캐시 키 생성 (관리자가 규정 변경 시 같은 키로 무효화)
            String cacheKey = CacheKeys.locationRule(city, district, dong, classification.getWasteType().name());

            LocationDisposalInfo info = cachePort.get(cacheKey, LocationDisposalInfo.class);
            if (info == null) {
                // 규정이 없는 지역이어도 분류 자체는 성공해야 하므로 예외를 던지는 getDisposalInfo 대신
                // 저장소를 직접 조회한다. (@Transactional 메서드가 던진 예외는 catch해도
                // 바깥 트랜잭션을 rollback-only로 만들어 커밋 시 UnexpectedRollbackException이 남)
                info = locationRepositoryPort.findByCityAndDistrictAndDongAndWasteType(
                                city, district, dong, classification.getWasteType().name())
                        .map(location -> LocationDisposalInfo.builder()
                                .wasteType(location.getWasteType().name())
                                .disposalDay(location.getDisposalDay())
                                .disposalTime(location.getDisposalTime())
                                .disposalGuide(location.getDisposalGuide())
                                .build())
                        .orElse(null);
                if (info != null) {
                    cachePort.put(cacheKey, info, 3600); // 1시간 캐시
                }
            }

            if (info != null) {
                classification.setDisposalGuide(info.getDisposalGuide());
                classification.setDisposalDay(info.getDisposalDay());
                classification.setDisposalTime(info.getDisposalTime());
            }
        }
    }
}
