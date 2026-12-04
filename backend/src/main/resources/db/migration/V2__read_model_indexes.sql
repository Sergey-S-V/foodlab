-- Recent orders сортируются по updated_at, а не сканируют всю историю при каждом GET под нагрузкой.
CREATE INDEX order_view_updated ON projection.order_view(updated_at DESC);
CREATE INDEX orders_updated_active ON orders(updated_at) WHERE status='IN_TRANSIT';
