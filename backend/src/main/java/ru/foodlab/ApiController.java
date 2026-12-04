package ru.foodlab;

import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.*;

/**
 * GET читает только проекции. После оплаты краткое 404 означает ещё не построенный read-model.
 */
@RestController
@RequestMapping("/api")
@ConditionalOnProperty(name = "app.role", havingValue = "api", matchIfMissing = true)
public class ApiController {
    private static final String CART_PREFIX = "cart:";
    private final OrderService orders;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private volatile String catalogJson;
    private volatile long catalogExpires;
    private volatile String recentJson;
    private volatile long recentExpires;

    public ApiController(OrderService orders, JdbcTemplate db, StringRedisTemplate redis) {
        this.orders = orders;
        this.db = db;
        this.redis = redis;
    }

    @GetMapping(value = "/menu", produces = "application/json")
    public String menu() {
        // L1 на одну секунду защищает общий Redis от 1000 одинаковых чтений/с.
        // Источник L2 остаётся Redis, каждая API replica обновляет L1 самостоятельно.
        if (catalogJson != null && System.nanoTime() < catalogExpires) return catalogJson;
        synchronized (this) {
            if (catalogJson != null && System.nanoTime() < catalogExpires) return catalogJson;
            catalogJson = loadCatalog();
            catalogExpires = System.nanoTime() + 1_000_000_000L;
            return catalogJson;
        }
    }

    private String loadCatalog() {
        String value = redis.opsForValue().get("catalog:v1");
        // Уже готовый JSON из Redis: не разбираем и не сериализуем заново на каждом GET.
        if (value != null) return value;
        value = orders.encode(Domain.MENU);
        redis.opsForValue().set("catalog:v1", value, Duration.ofMinutes(10));
        return value;
    }

    @PutMapping("/cart/{session}")
    public Object saveCart(@PathVariable String session, @RequestBody @Valid Domain.Checkout cart) {
        validateSession(session);
        Domain.total(cart.items());
        redis.opsForValue().set(CART_PREFIX + session, orders.encode(cart), Duration.ofHours(2));
        return Map.of("saved", true, "ttlSeconds", 7200);
    }

    @GetMapping("/cart/{session}")
    public Object cart(@PathVariable String session) {
        validateSession(session);
        String value = redis.opsForValue().get(CART_PREFIX + session);
        return value == null ? Map.of("items", List.of(), "address", "") : orders.decode(value);
    }

    @DeleteMapping("/cart/{session}")
    public Object clearCart(@PathVariable String session) {
        validateSession(session);
        redis.delete(CART_PREFIX + session);
        return Map.of("deleted", true);
    }

    private void validateSession(String value) {
        if (!value.matches("[a-zA-Z0-9_-]{8,80}")) throw Domain.bad("Неверный session id");
    }

    @PostMapping("/orders/fake-checkout")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Object checkout(@RequestHeader("Idempotency-Key") String key, @RequestBody @Valid Domain.Checkout request) {
        return orders.checkout(key, request);
    }

    @GetMapping("/orders/{id}")
    public Object order(@PathVariable UUID id) {
        var rows = db.queryForList("SELECT payload::text FROM projection.order_view WHERE id=?", String.class, id);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Проекция ещё не готова или заказ не существует");
        return orders.decode(rows.getFirst());
    }

    @GetMapping(value = "/orders", produces = "application/json")
    public String recent() {
        // Общая публичная лента допускает ещё 250 мс устаревания поверх eventual consistency.
        // В приложении с авторизацией ключ кеша обязан учитывать пользователя/tenant.
        if (recentJson != null && System.nanoTime() < recentExpires) return recentJson;
        synchronized (this) {
            if (recentJson != null && System.nanoTime() < recentExpires) return recentJson;
            recentJson = "[" + String.join(",", db.queryForList("SELECT payload::text FROM projection.order_view ORDER BY updated_at DESC LIMIT 30", String.class)) + "]";
            recentExpires = System.nanoTime() + 250_000_000L;
            return recentJson;
        }
    }

    @GetMapping("/events")
    public Object events() {
        return db.queryForList("SELECT payload::text FROM projection.events ORDER BY created_at DESC LIMIT 60", String.class).stream().map(orders::decode).toList();
    }

    @GetMapping("/lab/stats")
    public Object stats() {
        // Небольшие агрегаты для панели. Тяжёлый анализ и исторические метрики — в Prometheus.
        return Map.of("statuses", db.queryForList("SELECT payload->>'status' AS status,count(*) AS count FROM projection.order_view GROUP BY 1"),
                "outboxPending", db.queryForObject("SELECT count(*) FROM outbox WHERE NOT kafka_sent OR NOT rabbit_sent", Long.class),
                "projectionLagSeconds", db.queryForObject("SELECT coalesce(extract(epoch from now()-min(o.created_at)),0) FROM orders o LEFT JOIN projection.order_view p ON p.id=o.id WHERE p.id IS NULL", Double.class),
                "readOrders", db.queryForObject("SELECT count(*) FROM projection.order_view", Long.class));
    }
}
