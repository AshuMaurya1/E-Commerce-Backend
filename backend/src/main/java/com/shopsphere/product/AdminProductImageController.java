package com.shopsphere.product;

import com.shopsphere.common.ApiResponse;
import com.shopsphere.product.dto.ProductDtos.ProductImageResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class AdminProductImageController {

    private final ProductImageService productImageService;

    public AdminProductImageController(ProductImageService productImageService) {
        this.productImageService = productImageService;
    }

    @GetMapping("/products/{productId}/images")
    public ResponseEntity<ApiResponse<List<ProductImageResponse>>> list(@PathVariable Long productId) {
        return ResponseEntity.ok(ApiResponse.ok(productImageService.list(productId)));
    }

    @PostMapping(value = "/admin/products/{productId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<List<ProductImageResponse>>> upload(
            @PathVariable Long productId,
            @RequestParam("files") List<MultipartFile> files
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Product images uploaded", productImageService.upload(productId, files)));
    }

    @PutMapping(value = "/admin/products/{productId}/images/{imageId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<ProductImageResponse>> replace(
            @PathVariable Long productId,
            @PathVariable Long imageId,
            @RequestParam("file") MultipartFile file
    ) {
        return ResponseEntity.ok(ApiResponse.ok("Product image replaced",
                productImageService.replace(productId, imageId, file)));
    }

    @DeleteMapping("/admin/products/{productId}/images/{imageId}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long productId, @PathVariable Long imageId) {
        productImageService.delete(productId, imageId);
        return ResponseEntity.ok(ApiResponse.ok("Product image deleted", null));
    }

    @PutMapping("/admin/products/{productId}/images/{imageId}/primary")
    public ResponseEntity<ApiResponse<List<ProductImageResponse>>> setPrimary(
            @PathVariable Long productId,
            @PathVariable Long imageId
    ) {
        return ResponseEntity.ok(ApiResponse.ok("Primary product image updated",
                productImageService.setPrimary(productId, imageId)));
    }

    @PutMapping("/admin/products/{productId}/images/order")
    public ResponseEntity<ApiResponse<List<ProductImageResponse>>> updateOrder(
            @PathVariable Long productId,
            @RequestBody List<Long> imageIds
    ) {
        return ResponseEntity.ok(ApiResponse.ok("Product image order updated",
                productImageService.updateOrder(productId, imageIds)));
    }
}
