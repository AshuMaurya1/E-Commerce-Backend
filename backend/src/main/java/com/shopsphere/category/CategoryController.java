package com.shopsphere.category;

import com.shopsphere.category.dto.CategoryDtos.CategoryResponse;
import com.shopsphere.common.ApiResponse;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private static final CacheControl PUBLIC_CATALOG_CACHE = CacheControl.maxAge(30, TimeUnit.SECONDS)
            .cachePublic()
            .staleWhileRevalidate(60, TimeUnit.SECONDS);

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<CategoryResponse>>> listPublic() {
        return ResponseEntity.ok()
                .cacheControl(PUBLIC_CATALOG_CACHE)
                .body(ApiResponse.ok(categoryService.listPublicCategories()));
    }

    @GetMapping("/{slug}")
    public ResponseEntity<ApiResponse<CategoryResponse>> getBySlug(@PathVariable String slug) {
        return ResponseEntity.ok()
                .cacheControl(PUBLIC_CATALOG_CACHE)
                .body(ApiResponse.ok(categoryService.getPublicBySlug(slug)));
    }
}
