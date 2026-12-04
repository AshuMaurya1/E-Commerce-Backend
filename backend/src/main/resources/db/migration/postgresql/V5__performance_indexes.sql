-- Flyway V5 (PostgreSQL): Composite indexes supporting storefront sorting, order history, and expiration sweeps
CREATE INDEX IF NOT EXISTS idx_categories_active_order ON categories(active, display_order, name);
CREATE INDEX IF NOT EXISTS idx_products_active_created ON products(active, created_at);
CREATE INDEX IF NOT EXISTS idx_products_active_sold ON products(active, sold_count);
CREATE INDEX IF NOT EXISTS idx_orders_user_created ON orders(user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_orders_status_reserved_exp ON orders(status, inventory_reserved, expires_at);
