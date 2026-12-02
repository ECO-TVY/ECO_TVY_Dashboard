package com.ecotvy.application.image;

import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 업로드 검증: 확장자·Content-Type이 아니라 내용(매직 바이트)과 해상도로 판단 */
class ImageInspectorTest {

    private static final long MAX = 10L * 1024 * 1024;

    private static byte[] image(String format, int w, int h) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    @Test
    void 실제_JPEG_PNG_GIF는_형식과_크기를_판별() throws IOException {
        assertThat(ImageInspector.inspect(image("jpg", 64, 32), MAX))
                .isEqualTo(new ImageInspector.Inspected(ImageFormat.JPEG, 64, 32));
        assertThat(ImageInspector.inspect(image("png", 10, 20), MAX).format()).isEqualTo(ImageFormat.PNG);
        assertThat(ImageInspector.inspect(image("gif", 5, 5), MAX).format()).isEqualTo(ImageFormat.GIF);
    }

    @Test
    void 이미지로_위장한_HTML_SVG는_거절() {
        byte[] html = "<html><script>alert(document.cookie)</script></html>".getBytes(StandardCharsets.UTF_8);
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>".getBytes(StandardCharsets.UTF_8);
        for (byte[] bytes : new byte[][]{html, svg}) {
            assertThatThrownBy(() -> ImageInspector.inspect(bytes, MAX))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_FILE_TYPE);
        }
    }

    @Test
    void 시그니처만_맞고_내용이_깨진_파일은_거절() {
        byte[] fakeJpeg = new byte[64];
        fakeJpeg[0] = (byte) 0xFF;
        fakeJpeg[1] = (byte) 0xD8;
        fakeJpeg[2] = (byte) 0xFF;
        assertThatThrownBy(() -> ImageInspector.inspect(fakeJpeg, MAX))
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_FILE_TYPE);
    }

    @Test
    void 빈_파일과_최대_크기_초과는_거절() throws IOException {
        assertThatThrownBy(() -> ImageInspector.inspect(new byte[0], MAX))
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_FILE_TYPE);
        byte[] png = image("png", 4, 4);
        assertThatThrownBy(() -> ImageInspector.inspect(png, png.length - 1))
                .extracting("errorCode").isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void 해상도가_한도를_넘으면_디코딩_전에_거절() throws IOException {
        byte[] wide = image("png", ImageInspector.MAX_DIMENSION + 1, 1);
        assertThatThrownBy(() -> ImageInspector.inspect(wide, MAX))
                .extracting("errorCode").isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void WEBP는_헤더에서_크기를_읽고_압축폭탄_크기는_거절() {
        // VP8X 청크: 가로·세로 각 24비트(값+1)
        assertThat(ImageInspector.inspect(webpVp8x(800, 600), MAX))
                .isEqualTo(new ImageInspector.Inspected(ImageFormat.WEBP, 800, 600));
        assertThatThrownBy(() -> ImageInspector.inspect(webpVp8x(16000, 16000), MAX))
                .extracting("errorCode").isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    private static byte[] webpVp8x(int w, int h) {
        byte[] b = new byte[40];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 4);
        System.arraycopy("WEBP".getBytes(StandardCharsets.US_ASCII), 0, b, 8, 4);
        System.arraycopy("VP8X".getBytes(StandardCharsets.US_ASCII), 0, b, 12, 4);
        int w1 = w - 1, h1 = h - 1;
        b[24] = (byte) w1; b[25] = (byte) (w1 >> 8); b[26] = (byte) (w1 >> 16);
        b[27] = (byte) h1; b[28] = (byte) (h1 >> 8); b[29] = (byte) (h1 >> 16);
        return b;
    }
}
