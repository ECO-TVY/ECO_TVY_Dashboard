package com.ecotvy.application.service;

import com.ecotvy.application.dto.AIClassificationResponse;
import com.ecotvy.application.dto.ClassificationResult;
import com.ecotvy.application.image.ImageFormat;
import com.ecotvy.application.port.in.LocationServiceUseCase;
import com.ecotvy.application.port.out.*;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import com.ecotvy.domain.user.AuthProvider;
import com.ecotvy.domain.user.User;
import com.ecotvy.domain.waste.Classification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 사진 분류 흐름: 검증 → AI → 저장소 → DB(실패 시 보상 삭제) */
class ClassifyWasteServiceTest {

    private UserRepositoryPort users;
    private ClassificationRepositoryPort classifications;
    private AIClassificationPort ai;
    private ImageStoragePort storage;
    private ClassifyWasteService service;
    private byte[] png;

    @BeforeEach
    void setUp() throws IOException {
        users = mock(UserRepositoryPort.class);
        classifications = mock(ClassificationRepositoryPort.class);
        ai = mock(AIClassificationPort.class);
        storage = mock(ImageStoragePort.class);
        AdminRepositoryPort admin = mock(AdminRepositoryPort.class);
        when(admin.findActiveAIModel()).thenReturn(Optional.empty());
        service = new ClassifyWasteService(users, classifications, ai, storage, mock(LocationRepositoryPort.class),
                mock(LocationServiceUseCase.class), admin, mock(CachePort.class), mock(PlatformTransactionManager.class));

        User user = User.builder().id(7L).email("u@test.com").nickname("u").authProvider(AuthProvider.EMAIL).build();
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(storage.uploadImage(any(), any(), anyString())).thenReturn("http://s3/waste/7/a.png");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        png = out.toByteArray();
    }

    private static AIClassificationResponse aiResult(String type, double confidence) {
        return AIClassificationResponse.builder().wasteType(type).confidence(confidence)
                .labels(List.of("bottle")).modelVersion("v2").build();
    }

    @Test
    void 정상_흐름_저장_키는_판별한_형식으로() {
        when(ai.classify(any(), any(), any())).thenReturn(aiResult("PLASTIC", 0.93));
        when(classifications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ClassificationResult result = service.classifyWaste(7L, png);

        assertThat(result.getWasteType()).isEqualTo("PLASTIC");
        verify(storage).uploadImage(png, ImageFormat.PNG, "7");
        verify(storage, never()).deleteImage(any());
    }

    @Test
    void 이미지가_아니면_AI도_저장소도_호출하지_않음() {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> service.classifyWaste(7L, html))
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_FILE_TYPE);
        verifyNoInteractions(ai);
        verify(storage, never()).uploadImage(any(), any(), any());
    }

    @Test
    void AI가_모르는_종류나_범위밖_신뢰도를_주면_502_코드_저장_안함() {
        when(ai.classify(any(), any(), any())).thenReturn(aiResult("SPACESHIP", 0.9));
        assertThatThrownBy(() -> service.classifyWaste(7L, png))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_RESPONSE_INVALID);

        when(ai.classify(any(), any(), any())).thenReturn(aiResult("CAN", 1.7));
        assertThatThrownBy(() -> service.classifyWaste(7L, png))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_RESPONSE_INVALID);

        verify(storage, never()).uploadImage(any(), any(), any());
    }

    @Test
    void AI_서버_장애는_그대로_전달_저장소에_흔적_없음() {
        when(ai.classify(any(), any(), any())).thenThrow(new BusinessException(ErrorCode.AI_SERVER_UNREACHABLE));
        assertThatThrownBy(() -> service.classifyWaste(7L, png))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_SERVER_UNREACHABLE);
        verify(storage, never()).uploadImage(any(), any(), any());
    }

    @Test
    void DB_저장이_실패하면_올린_이미지를_지운다() {
        when(ai.classify(any(), any(), any())).thenReturn(aiResult("PLASTIC", 0.9));
        when(classifications.save(any(Classification.class))).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.classifyWaste(7L, png)).isInstanceOf(IllegalStateException.class);
        verify(storage).deleteImage("http://s3/waste/7/a.png");
    }
}
