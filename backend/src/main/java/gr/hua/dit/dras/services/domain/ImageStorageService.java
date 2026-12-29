package gr.hua.dit.dras.services.domain;

/* imports */
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.*;

@Service
public class ImageStorageService {

    private static final Logger log = LoggerFactory.getLogger(ImageStorageService.class);

    public static final int MAX_IMAGE_DIMENSION = 1400;
    public static final float JPEG_COMPRESSION_QUALITY = 0.82f;

    /* Leaves room for 24-megapixel photos. The browser shrinks larger ones before upload. */
    private static final long MAX_SOURCE_PIXELS = 25_000_000L;
    private static final int MAX_JPEG_SCANS = 30;
    private static final int JPEG_START_OF_SCAN = 0xDA;
    private static final int JPEG_END_OF_IMAGE = 0xD9;

    private static final Set<String> DECODED_FORMATS = Set.of("jpeg", "png");

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif"
    );

    private final Path uploadDir;

    public ImageStorageService(@Value("${dras.upload-dir:uploads/images}") String uploadDirStr) {
        Path p = Paths.get(uploadDirStr).toAbsolutePath().normalize();
        if (!Files.exists(p)) {
            Path parentCandidate = Paths.get("..", uploadDirStr).toAbsolutePath().normalize();
            if (Files.exists(parentCandidate)) {
                p = parentCandidate;
            }
        }
        try {
            Files.createDirectories(p);
        } catch (IOException e) {
            log.error("Failed to create upload directory: {}", p, e);
        }
        this.uploadDir = p;
    }

    public List<String> storeImages(List<MultipartFile> files, int maxFiles) {
        if (files == null || files.isEmpty() || maxFiles <= 0) {
            return Collections.emptyList();
        }

        List<String> storedPaths = new ArrayList<>();
        for (MultipartFile file : files) {
            if (storedPaths.size() >= maxFiles)
                break;
            if (file == null || file.isEmpty())
                continue;

            String originalName = file.getOriginalFilename();
            String extension = "";
            if (originalName != null && originalName.contains(".")) {
                extension = originalName.substring(originalName.lastIndexOf('.') + 1).toLowerCase();
            }

            if (!ALLOWED_EXTENSIONS.contains(extension)) {
                log.warn("Skipping file with disallowed extension: {}", originalName);
                continue;
            }

            String contentType = file.getContentType();
            if (contentType != null && !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
                log.warn("Skipping file with disallowed content type: {}", contentType);
                continue;
            }

            String filename = UUID.randomUUID().toString() + "." + extension;
            Path destination = uploadDir.resolve(filename).normalize();

            try {
                saveOptimizedImage(file, destination, extension);
                storedPaths.add("/images/" + filename);
            } catch (IOException e) {
                log.error("Failed to save uploaded file: {}", originalName, e);
            }
        }
        return storedPaths;
    }

    private void saveOptimizedImage(MultipartFile file, Path destination, String extension) throws IOException {
        String ext = extension.toLowerCase();
        // If not a standard raster format that ImageIO natively handles, copy directly
        if (!Set.of("jpg", "jpeg", "png").contains(ext)) {
            try (InputStream is = file.getInputStream()) {
                Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            return;
        }

        BufferedImage source;
        try {
            source = decode(file);
        } catch (ImageRejectedException e) {
            throw e;
        } catch (Exception e) {
            log.warn("ImageIO failed to parse {}, falling back to direct copy: {}", file.getOriginalFilename(), e.getMessage());
            try (InputStream is = file.getInputStream()) {
                Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            return;
        }

        if (source == null) {
            try (InputStream is = file.getInputStream()) {
                Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            return;
        }

        int origWidth = source.getWidth();
        int origHeight = source.getHeight();
        int targetWidth = origWidth;
        int targetHeight = origHeight;

        if (Math.max(origWidth, origHeight) > MAX_IMAGE_DIMENSION) {
            double scale = (double) MAX_IMAGE_DIMENSION / Math.max(origWidth, origHeight);
            targetWidth = Math.max(1, (int) Math.round(origWidth * scale));
            targetHeight = Math.max(1, (int) Math.round(origHeight * scale));
        }

        boolean isPng = "png".equals(ext);
        int imageType = isPng ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage resized = new BufferedImage(targetWidth, targetHeight, imageType);

        Graphics2D g2d = resized.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            if (!isPng) {
                g2d.setColor(Color.WHITE);
                g2d.fillRect(0, 0, targetWidth, targetHeight);
            }

            g2d.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            g2d.dispose();
        }

        if (!isPng) {
            writeCompressedJpeg(resized, destination);
        } else {
            ImageIO.write(resized, "png", destination.toFile());
        }
    }

    /**
     * Decodes an upload with bounded memory and time. A file of a few hundred kilobytes can
     * declare hundreds of megapixels or thousands of scans, so both are checked before any
     * pixels are read, and large photos are read at reduced resolution.
     *
     * @return the decoded image, or null if the content is not a JPEG or PNG
     */
    private BufferedImage decode(MultipartFile file) throws IOException {
        try (InputStream is = file.getInputStream();
             ImageInputStream input = ImageIO.createImageInputStream(is)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }

            ImageReader reader = readers.next();
            try {
                /* Other formats are not decoded. A TIFF can hold a JPEG that skips the scan limit. */
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!DECODED_FORMATS.contains(format)) {
                    return null;
                }

                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_SOURCE_PIXELS) {
                    throw new ImageRejectedException("Image is " + width + "x" + height
                            + " pixels, above the limit of " + MAX_SOURCE_PIXELS + " pixels");
                }
                if (format.equals("jpeg") && countJpegScans(file) > MAX_JPEG_SCANS) {
                    throw new ImageRejectedException("JPEG has more than " + MAX_JPEG_SCANS + " scans");
                }

                /* Keeps every n-th pixel. The result is at least MAX_IMAGE_DIMENSION wide or high. */
                int step = Math.max(1, Math.ceilDiv(Math.max(width, height), 2 * MAX_IMAGE_DIMENSION));
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(step, step, 0, 0);

                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    /* Counts the scans of a JPEG by its markers, up to one above the limit. */
    private static int countJpegScans(MultipartFile file) throws IOException {
        try (InputStream in = new BufferedInputStream(file.getInputStream())) {
            int scans = 0;
            int current = in.read();
            while (current != -1 && scans <= MAX_JPEG_SCANS) {
                if (current == 0xFF) {
                    int marker = in.read();
                    while (marker == 0xFF) {
                        marker = in.read(); // padding before a marker
                    }

                    if (marker == JPEG_START_OF_SCAN) {
                        scans++;
                    } else if (marker == JPEG_END_OF_IMAGE && scans > 0) {
                        break; // before any scan, it only ends a leading block of tables
                    }

                    /* Skip segment contents, which may hold a thumbnail with its own markers.
                       Markers below 0xC0 and from 0xD0 to 0xD9 have no contents. */
                    if (marker >= 0xC0 && (marker < 0xD0 || marker > 0xD9)) {
                        int length = (in.read() << 8) | in.read();
                        in.skipNBytes(Math.max(0, length - 2));
                    }
                }
                current = in.read();
            }
            return scans;
        }
    }

    /* Unlike other failures, the original file is not stored either */
    private static final class ImageRejectedException extends IOException {
        ImageRejectedException(String message) {
            super(message);
        }
    }

    private void writeCompressedJpeg(BufferedImage image, Path destination) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            ImageIO.write(image, "jpeg", destination.toFile());
            return;
        }

        ImageWriter writer = writers.next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        if (param.canWriteCompressed()) {
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_COMPRESSION_QUALITY);
        }

        try (ImageOutputStream ios = ImageIO.createImageOutputStream(destination.toFile())) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    /**
     * Deletes owner uploads referenced by a listing. Only files stored directly
     * under the upload directory are removed. Demo assets, scraper images, and
     * any path that escapes the upload directory are ignored.
     */
    public void deleteImages(Collection<String> images) {
        if (images == null || images.isEmpty()) {
            return;
        }
        for (String image : images) {
            Path file = resolveOwnerUpload(image);
            if (file == null) {
                continue;
            }
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                log.warn("Failed to delete uploaded image {}: {}", image, e.getMessage());
            }
        }
    }

    private Path resolveOwnerUpload(String image) {
        if (image == null || image.isBlank()) {
            return null;
        }

        String normalized = image.trim();
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (normalized.startsWith("api/")) {
            normalized = normalized.substring(4);
        }
        if (!normalized.startsWith("images/")) {
            return null;
        }

        String filename = normalized.substring("images/".length());
        if (filename.isEmpty()
                || filename.contains("/")
                || filename.contains("\\")
                || filename.contains("..")) {
            return null;
        }

        Path resolved = uploadDir.resolve(filename).normalize();
        if (!resolved.startsWith(uploadDir) || !Files.isRegularFile(resolved)) {
            return null;
        }
        return resolved;
    }

    public Path getUploadDir() {
        return uploadDir;
    }
}
