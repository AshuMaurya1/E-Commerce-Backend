package com.shopsphere.product;

import com.shopsphere.common.exception.ResourceNotFoundException;
import com.shopsphere.common.exception.BadRequestException;
import com.shopsphere.product.dto.ProductDtos.ProductImageResponse;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProductImageService {

    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final ImageKitService imageKitService;

    public ProductImageService(ProductRepository productRepository,
                               ProductImageRepository productImageRepository,
                               ImageKitService imageKitService) {
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.imageKitService = imageKitService;
    }

    @Transactional(readOnly = true)
    public List<ProductImageResponse> list(Long productId) {
        Product product = productRepository.findWithDetailsById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        return product.getImages().stream().map(ProductImageResponse::from).toList();
    }

    @Transactional
    public List<ProductImageResponse> upload(Long productId, List<MultipartFile> files) {
        Product product = productRepository.findWithDetailsById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        if (files == null || files.isEmpty()) {
            throw new BadRequestException("At least one image is required");
        }

        int nextOrder = product.getImages().stream().mapToInt(ProductImage::getSortOrder).max().orElse(-1) + 1;
        boolean hasPrimary = product.getImages().stream().anyMatch(ProductImage::isPrimaryImage);

        for (MultipartFile file : files) {
            ImageKitService.UploadResult uploaded = imageKitService.upload(file);
            ProductImage image = new ProductImage();
            image.setProduct(product);
            image.setImageUrl(uploaded.url());
            image.setImageKitFileId(uploaded.fileId());
            image.setAltText(product.getName());
            image.setPrimaryImage(!hasPrimary);
            image.setSortOrder(nextOrder++);
            product.getImages().add(image);
            hasPrimary = true;
        }
        Product saved = productRepository.save(product);
        return saved.getImages().stream().map(ProductImageResponse::from).toList();
    }

    @Transactional
    public void delete(Long productId, Long imageId) {
        ProductImage image = findImage(productId, imageId);
        String fileId = image.getImageKitFileId();
        imageKitService.delete(fileId);
        boolean wasPrimary = image.isPrimaryImage();
        productImageRepository.delete(image);
        if (wasPrimary) {
            Product product = image.getProduct();
            product.getImages().remove(image);
            product.getImages().stream().findFirst().ifPresent(first -> first.setPrimaryImage(true));
        }
    }

    @Transactional
    public ProductImageResponse replace(Long productId, Long imageId, MultipartFile file) {
        ProductImage image = findImage(productId, imageId);
        ImageKitService.UploadResult uploaded = imageKitService.upload(file);
        String oldFileId = image.getImageKitFileId();
        image.setImageUrl(uploaded.url());
        image.setImageKitFileId(uploaded.fileId());
        ProductImage saved = productImageRepository.save(image);
        try {
            imageKitService.delete(oldFileId);
        } catch (RuntimeException cleanupFailure) {
            // Database replacement remains successful; orphan cleanup can be retried manually.
        }
        return ProductImageResponse.from(saved);
    }

    @Transactional
    public List<ProductImageResponse> setPrimary(Long productId, Long imageId) {
        Product product = productRepository.findWithDetailsById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        boolean found = false;
        for (ProductImage image : product.getImages()) {
            if (image.getId().equals(imageId)) found = true;
            image.setPrimaryImage(image.getId().equals(imageId));
        }
        if (!found) throw new ResourceNotFoundException("Product image not found");
        return productRepository.save(product).getImages().stream()
                .map(ProductImageResponse::from).toList();
    }

    @Transactional
    public List<ProductImageResponse> updateOrder(Long productId, List<Long> imageIds) {
        Product product = productRepository.findWithDetailsById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        if (imageIds == null || imageIds.size() != product.getImages().size()) {
            throw new BadRequestException("All product image IDs must be included exactly once");
        }
        java.util.Set<Long> unique = new java.util.HashSet<>(imageIds);
        if (unique.size() != imageIds.size()) throw new BadRequestException("Duplicate image ID");
        for (int i = 0; i < imageIds.size(); i++) {
            final Long imageId = imageIds.get(i);
            final int sortOrder = i;
            ProductImage image = product.getImages().stream()
                    .filter(candidate -> candidate.getId().equals(imageId))
                    .findFirst().orElseThrow(() -> new ResourceNotFoundException("Product image not found"));
            image.setSortOrder(sortOrder);
        }
        return productRepository.save(product).getImages().stream()
                .map(ProductImageResponse::from).toList();
    }

    private ProductImage findImage(Long productId, Long imageId) {
        ProductImage image = productImageRepository.findById(imageId)
                .orElseThrow(() -> new ResourceNotFoundException("Product image not found"));
        if (!image.getProduct().getId().equals(productId)) {
            throw new ResourceNotFoundException("Product image not found");
        }
        return image;
    }
}
