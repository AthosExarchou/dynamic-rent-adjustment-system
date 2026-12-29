package gr.hua.dit.dras.services.domain;

/* imports */
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;

class ImageStorageServiceTest {

    @TempDir
    Path tempUploadDir;

    private ImageStorageService imageStorageService;

    @BeforeEach
    void setUp() {
        imageStorageService = new ImageStorageService(tempUploadDir.toString());
    }

    @Test
    void testStoreImages_emptyOrNull() {
        assertThat(imageStorageService.storeImages(null, 10)).isEmpty();
        assertThat(imageStorageService.storeImages(Collections.emptyList(), 10)).isEmpty();
    }

    @Test
    void testStoreImages_invalidExtensionAndContentType() {
        MockMultipartFile exeFile = new MockMultipartFile(
                "images", "script.sh", "text/x-shellscript", "#!/bin/bash".getBytes()
        );
        MockMultipartFile badMime = new MockMultipartFile(
                "images", "photo.jpg", "application/pdf", "dummy pdf content".getBytes()
        );

        List<String> paths = imageStorageService.storeImages(List.of(exeFile, badMime), 10);
        assertThat(paths).isEmpty();
    }

    @Test
    void testStoreImages_resizesAndCompressesLargeJpeg() throws IOException {
        // Create a large 2000x1000 test image in memory
        BufferedImage originalImage = new BufferedImage(2000, 1000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = originalImage.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 2000, 1000);
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(originalImage, "jpg", baos);
        byte[] imageBytes = baos.toByteArray();

        MockMultipartFile multipartFile = new MockMultipartFile(
                "images", "large-living-room.jpg", "image/jpeg", imageBytes
        );

        List<String> storedPaths = imageStorageService.storeImages(List.of(multipartFile), 10);

        assertThat(storedPaths).hasSize(1);
        String storedPath = storedPaths.get(0);
        assertThat(storedPath).startsWith("/images/").endsWith(".jpg");

        // Verify the saved file on disk
        String filename = storedPath.replace("/images/", "");
        Path savedFile = tempUploadDir.resolve(filename);
        assertThat(Files.exists(savedFile)).isTrue();

        // Check resized dimensions
        BufferedImage savedImage = ImageIO.read(savedFile.toFile());
        assertThat(savedImage).isNotNull();
        assertThat(savedImage.getWidth()).isEqualTo(1400); // 2000 scaled down to 1400
        assertThat(savedImage.getHeight()).isEqualTo(700); // 1000 scaled down by same factor
    }

    @Test
    void testStoreImages_preservesPngFormat() throws IOException {
        BufferedImage originalPng = new BufferedImage(500, 400, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(originalPng, "png", baos);

        MockMultipartFile multipartFile = new MockMultipartFile(
                "images", "floorplan.png", "image/png", baos.toByteArray()
        );

        List<String> storedPaths = imageStorageService.storeImages(List.of(multipartFile), 10);
        assertThat(storedPaths).hasSize(1);
        assertThat(storedPaths.get(0)).startsWith("/images/").endsWith(".png");

        String filename = storedPaths.get(0).replace("/images/", "");
        Path savedFile = tempUploadDir.resolve(filename);
        assertThat(Files.exists(savedFile)).isTrue();

        BufferedImage savedImage = ImageIO.read(savedFile.toFile());
        assertThat(savedImage).isNotNull();
        assertThat(savedImage.getWidth()).isEqualTo(500);
        assertThat(savedImage.getHeight()).isEqualTo(400);
    }

    @Test
    void testStoreImages_respectsMaxFiles() throws IOException {
        MockMultipartFile first = jpegFile("first.jpg");
        MockMultipartFile second = jpegFile("second.jpg");

        List<String> storedPaths = imageStorageService.storeImages(List.of(first, second), 1);

        assertThat(storedPaths).hasSize(1);
    }

    @Test
    void testStoreImages_rejectsImageAbovePixelLimit() throws IOException {
        MockMultipartFile oversized = new MockMultipartFile(
                "images", "huge.png", "image/png", pngHeader(20_000, 20_000));

        List<String> storedPaths = imageStorageService.storeImages(List.of(oversized, jpegFile("ok.jpg")), 10);

        assertThat(storedPaths).hasSize(1);
        assertThat(storedPaths.get(0)).endsWith(".jpg");
        try (Stream<Path> files = Files.list(tempUploadDir)) {
            assertThat(files).hasSize(1);
        }
    }

    @Test
    void testStoreImages_resizesImageDecodedAtReducedResolution() throws IOException {
        BufferedImage original = new BufferedImage(6000, 3000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = original.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 3000, 3000);
        g.setColor(Color.RED);
        g.fillRect(3000, 0, 3000, 3000);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(original, "png", out);

        List<String> storedPaths = imageStorageService.storeImages(List.of(
                new MockMultipartFile("images", "wide.png", "image/png", out.toByteArray())), 10);

        assertThat(storedPaths).hasSize(1);
        BufferedImage saved = ImageIO.read(
                tempUploadDir.resolve(storedPaths.get(0).replace("/images/", "")).toFile());
        assertThat(saved.getWidth()).isEqualTo(1400);
        assertThat(saved.getHeight()).isEqualTo(700);
        assertThat(new Color(saved.getRGB(100, 350))).isEqualTo(Color.BLUE);
        assertThat(new Color(saved.getRGB(1300, 350))).isEqualTo(Color.RED);
    }

    @Test
    void testStoreImages_copiesFileThatCannotBeDecoded() throws IOException {
        byte[] content = "not an image".getBytes();

        List<String> storedPaths = imageStorageService.storeImages(List.of(
                new MockMultipartFile("images", "odd.jpg", "image/jpeg", content)), 10);

        assertThat(storedPaths).hasSize(1);
        assertThat(Files.readAllBytes(tempUploadDir.resolve(storedPaths.get(0).replace("/images/", ""))))
                .isEqualTo(content);
    }

    @Test
    void testStoreImages_acceptsNormalProgressiveJpeg() throws IOException {
        List<String> storedPaths = imageStorageService.storeImages(
                List.of(jpegFile("photo.jpg", progressiveJpeg(64, 64))), 10);

        assertThat(storedPaths).hasSize(1);
        BufferedImage saved = ImageIO.read(
                tempUploadDir.resolve(storedPaths.get(0).replace("/images/", "")).toFile());
        assertThat(saved.getWidth()).isEqualTo(64);
    }

    @Test
    void testStoreImages_rejectsJpegWithTooManyScans() throws IOException {
        byte[] crafted = withRepeatedScans(progressiveJpeg(64, 64), 40);
        /* A leading image with only tables puts an end marker before the first scan */
        byte[] hiddenByTables = concat(
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9}, crafted);

        assertThat(imageStorageService.storeImages(List.of(
                jpegFile("many-scans.jpg", crafted),
                jpegFile("renamed.png", crafted),
                jpegFile("tables-first.jpg", hiddenByTables)), 10)).isEmpty();

        try (Stream<Path> files = Files.list(tempUploadDir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void testStoreImages_doesNotCountMarkersInsideSegments() throws IOException {
        byte[] photo = progressiveJpeg(64, 64);
        byte[] comment = new byte[4 + 200];
        comment[0] = (byte) 0xFF;
        comment[1] = (byte) 0xFE;
        comment[3] = (byte) 202;
        for (int i = 4; i < comment.length; i += 2) {
            comment[i] = (byte) 0xFF;
            comment[i + 1] = (byte) 0xDA;
        }
        byte[] withComment = concat(
                Arrays.copyOfRange(photo, 0, 2), comment, Arrays.copyOfRange(photo, 2, photo.length));

        assertThat(imageStorageService.storeImages(
                List.of(jpegFile("comment.jpg", withComment)), 10)).hasSize(1);
    }

    @Test
    void testStoreImages_copiesOtherFormatsWithoutDecoding() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "tiff", out);

        List<String> storedPaths = imageStorageService.storeImages(
                List.of(jpegFile("renamed-tiff.jpg", out.toByteArray())), 10);

        assertThat(storedPaths).hasSize(1);
        assertThat(Files.readAllBytes(tempUploadDir.resolve(storedPaths.get(0).replace("/images/", ""))))
                .isEqualTo(out.toByteArray());
    }

    @Test
    void testDeleteImages_removesOnlyOwnerUploads() throws IOException {
        Path owned = tempUploadDir.resolve("owned.jpg");
        Files.writeString(owned, "data");

        Path demoDir = Files.createDirectories(tempUploadDir.resolve("demo"));
        Path demoFile = demoDir.resolve("image.jpg");
        Files.writeString(demoFile, "data");

        imageStorageService.deleteImages(List.of(
                "/images/owned.jpg",
                "/images/demo/image.jpg",
                "https://example.com/remote.jpg",
                "/images/../demo/image.jpg"
        ));

        assertThat(Files.exists(owned)).isFalse();
        assertThat(Files.exists(demoFile)).isTrue();
    }

    /* Declares the given size without any pixel data, so the test needs no large image. */
    private static byte[] pngHeader(int width, int height) {
        byte[] chunk = ByteBuffer.allocate(17)
                .put("IHDR".getBytes(StandardCharsets.US_ASCII))
                .putInt(width)
                .putInt(height)
                .put(new byte[] {8, 2, 0, 0, 0})
                .array();
        CRC32 crc = new CRC32();
        crc.update(chunk);
        return ByteBuffer.allocate(33)
                .put(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10})
                .putInt(13)
                .put(chunk)
                .putInt((int) crc.getValue())
                .array();
    }

    private static MockMultipartFile jpegFile(String name) throws IOException {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return jpegFile(name, out.toByteArray());
    }

    private static MockMultipartFile jpegFile(String name, byte[] content) {
        return new MockMultipartFile("images", name, "image/jpeg", content);
    }

    private static byte[] progressiveJpeg(int width, int height) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.setOutput(output);
            writer.write(null, new IIOImage(
                    new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /* Repeats the last scan before the end marker. */
    private static byte[] withRepeatedScans(byte[] jpeg, int count) {
        int end = jpeg.length - 2;
        int lastScan = end;
        while (jpeg[lastScan] != (byte) 0xFF || jpeg[lastScan + 1] != (byte) 0xDA) {
            lastScan--;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, end);
        for (int i = 0; i < count; i++) {
            out.write(jpeg, lastScan, end - lastScan);
        }
        out.write(jpeg, end, 2);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}
