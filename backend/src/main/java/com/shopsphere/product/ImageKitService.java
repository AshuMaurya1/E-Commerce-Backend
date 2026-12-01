package com.shopsphere.product;

import com.shopsphere.common.exception.BadRequestException;
import com.shopsphere.config.AppProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ImageKitService {

    private static final Logger log = LoggerFactory.getLogger(ImageKitService.class);
    private static final long MAX_FILE_BYTES = 5 * 1024 * 1024L;
    private static final Set<String> ALLOWED_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final AppProperties appProperties;
    private final RestClient restClient = RestClient.create();

    public ImageKitService(AppProperties appProperties) {
        this.appProperties = appProperties;
    }

    public record UploadResult(String url, String fileId) {}

    public boolean isConfigured() {
        return appProperties.getImageKit().isConfigured();
    }

    public UploadResult upload(MultipartFile file) {
        validate(file);
        if (!isConfigured()) {
            throw new BadRequestException("ImageKit is not configured on the server");
        }

        try {
            byte[] bytes = file.getBytes();
            String safeName = UUID.randomUUID() + extensionFor(file.getContentType());
            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("file", new ByteArrayResource(bytes) {
                @Override public String getFilename() { return safeName; }
            });
            body.add("fileName", safeName);
            body.add("folder", "/shopsphere/products");
            body.add("useUniqueFileName", "true");

            String basic = basicAuth(appProperties.getImageKit().getPrivateKey());
            Map<?, ?> response = restClient.post()
                    .uri("https://upload.imagekit.io/api/v1/files/upload")
                    .header("Authorization", "Basic " + basic)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(Map.class);

            if (response == null || response.get("url") == null || response.get("fileId") == null) {
                throw new BadRequestException("ImageKit upload did not return image metadata");
            }
            String url = String.valueOf(response.get("url"));
            String fileId = String.valueOf(response.get("fileId"));
            log.info("Uploaded product image to ImageKit fileId={} ", fileId);
            return new UploadResult(url, fileId);
        } catch (IOException e) {
            throw new BadRequestException("Failed to read uploaded image");
        } catch (RuntimeException e) {
            log.warn("ImageKit upload failed: {}", e.getClass().getSimpleName());
            throw new BadRequestException("Image upload to ImageKit failed");
        }
    }

    public void delete(String fileId) {
        if (fileId == null || fileId.isBlank()) return;
        if (!isConfigured()) throw new BadRequestException("ImageKit is not configured on the server");
        try {
            restClient.delete()
                    .uri("https://api.imagekit.io/v1/files/{fileId}", fileId)
                    .header("Authorization", "Basic " + basicAuth(appProperties.getImageKit().getPrivateKey()))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Deleted ImageKit file fileId={} ", fileId);
        } catch (RuntimeException e) {
            log.warn("ImageKit deletion failed for fileId={}: {}", fileId, e.getClass().getSimpleName());
            throw new BadRequestException("Could not delete image from ImageKit");
        }
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new BadRequestException("Please select an image file");
        if (file.getSize() > MAX_FILE_BYTES) throw new BadRequestException("Image file size must not exceed 5 MB");
        String type = file.getContentType();
        if (type == null || !ALLOWED_TYPES.contains(type.toLowerCase())) {
            throw new BadRequestException("Only JPEG, PNG, and WebP images are supported");
        }
        try {
            byte[] bytes = file.getBytes();
            boolean jpeg = bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
            boolean png = bytes.length >= 8 && bytes[0]==(byte)0x89 && bytes[1]==0x50 && bytes[2]==0x4e && bytes[3]==0x47;
            boolean webp = bytes.length >= 12 && bytes[0]=='R' && bytes[1]=='I' && bytes[2]=='F' && bytes[3]=='F'
                    && bytes[8]=='W' && bytes[9]=='E' && bytes[10]=='B' && bytes[11]=='P';
            if (!jpeg && !png && !webp) throw new BadRequestException("The uploaded file is not a valid supported image");
        } catch (IOException e) {
            throw new BadRequestException("Failed to read uploaded image");
        }
    }

    private String basicAuth(String privateKey) {
        return Base64.getEncoder().encodeToString((privateKey + ":").getBytes(StandardCharsets.UTF_8));
    }

    private String extensionFor(String contentType) {
        if ("image/png".equalsIgnoreCase(contentType)) return ".png";
        if ("image/webp".equalsIgnoreCase(contentType)) return ".webp";
        return ".jpg";
    }
}
