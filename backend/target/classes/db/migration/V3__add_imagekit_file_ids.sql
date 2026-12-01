ALTER TABLE product_images
    ADD COLUMN imagekit_file_id VARCHAR(255) NULL;

CREATE INDEX idx_product_images_imagekit_file_id
    ON product_images(imagekit_file_id);
