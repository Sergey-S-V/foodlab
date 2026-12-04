package ru.foodlab;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * Единственный писатель агрегатов. Версия защищает read-side от повторов и старых событий.
 */
@Service
public class OrderService {
    private static final String STATUS = "status";
    private static final String VERSION = "version";
    private static final String PROGRESS = "progress";
    private static final String TRACE_FIELD = "trace_id";
    private static final String FIND_ORDER = "SELECT * FROM orders WHERE id=?";
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final MeterRegistry meters;
    private final Tracer tracer;
    private final int kitchenSeconds;
    private final int deliverySeconds;
    @Value("${app.courier-update-seconds:5}")
    private int courierUpdateSeconds = 5;

    public OrderService(JdbcTemplate db, ObjectMapper json, MeterRegistry meters, Tracer tracer,
                        @Value("${app.kitchen-seconds}") int kitchenSeconds, @Value("${app.delivery-seconds}") int deliverySeconds) {
        this.db = db;
        this.json = json;
        this.meters = meters;
        this.tracer = tracer;
        this.kitchenSeconds = kitchenSeconds;
        this.deliverySeconds = deliverySeconds;
    }

    public String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String hash(Object body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encode(body).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public Map<String, Object> checkout(String key, Domain.Checkout request) {
        if (key == null || !key.matches("[a-zA-Z0-9_-]{8,100}"))
            throw Domain.bad("Нужен Idempotency-Key: 8–100 букв, цифр, _ или -");
        int total = Domain.total(request.items());
        UUID id = UUID.randomUUID();
        String fingerprint = hash(request);
        String trace = tracer.currentSpan() == null ? UUID.randomUUID().toString().replace("-", "") : tracer.currentSpan().context().traceId();
        // UNIQUE + ON CONFLICT корректны и при двух одновременных одинаковых оплатах.
        int inserted = db.update("INSERT INTO orders(id,idempotency_key,request_hash,status,version,total_cents,items,address,trace_id) VALUES (?,?,?,'PAID',1,?,?::jsonb,?,?) ON CONFLICT(idempotency_key) DO NOTHING",
                id, key, fingerprint, total, encode(request.items()), request.address(), trace);
        Map<String, Object> row = db.queryForMap("SELECT * FROM orders WHERE idempotency_key=?", key);
        if (!fingerprint.equals(row.get("request_hash")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Этот ключ уже использован для другой корзины");
        if (inserted == 1) {
            event(row, "kitchen");
            meters.counter("foodlab_orders_accepted_total").increment();
        }
        return Map.of("id", row.get("id"), STATUS, row.get(STATUS), "totalCents", row.get("total_cents"), "traceId", row.get(TRACE_FIELD), "replayed", inserted == 0, "payment", "SIMULATED");
    }

    @Transactional
    public void begin(UUID id, String expected, String next) {
        List<Map<String, Object>> rows = db.queryForList("SELECT * FROM orders WHERE id=? FOR UPDATE", id);
        if (rows.isEmpty() || !expected.equals(rows.getFirst().get(STATUS))) return;
        int delay = next.equals("COOKING") ? kitchenSeconds : deliverySeconds;
        db.update("UPDATE orders SET status=?,version=version+1,due_at=now()+(? * interval '1 second'),updated_at=now() WHERE id=?", next, delay, id);
        event(db.queryForMap(FIND_ORDER, id), null);
    }

    @Transactional
    public void tick() {
        // SKIP LOCKED даёт горизонтальное масштабирование worker без двойной обработки.
        List<Map<String, Object>> rows = db.queryForList("SELECT * FROM orders WHERE (status='COOKING' AND due_at<=now()) OR (status='IN_TRANSIT' AND (due_at<=now() OR updated_at<now()-(? * interval '1 second'))) ORDER BY updated_at LIMIT 500 FOR UPDATE SKIP LOCKED", courierUpdateSeconds);
        Instant now = Instant.now();
        for (Map<String, Object> row : rows) {
            UUID id = (UUID) row.get("id");
            String status = (String) row.get(STATUS);
            Instant due = ((java.sql.Timestamp) row.get("due_at")).toInstant();
            if (status.equals("COOKING")) {
                db.update("UPDATE orders SET status='READY',version=version+1,updated_at=now() WHERE id=?", id);
                event(db.queryForMap(FIND_ORDER, id), "courier");
            } else {
                int progress = Math.clamp(100 - 100 * java.time.Duration.between(now, due).toMillis() / (deliverySeconds * 1000L), 0, 100);
                if (progress <= ((Number) row.get(PROGRESS)).intValue()) continue;
                db.update("UPDATE orders SET status=?,progress=?,version=version+1,updated_at=now() WHERE id=?", progress == 100 ? "DELIVERED" : "IN_TRANSIT", progress, id);
                event(db.queryForMap(FIND_ORDER, id), null);
            }
        }
    }

    private void event(Map<String, Object> row, String route) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", row.get("id"));
        payload.put(VERSION, row.get(VERSION));
        payload.put(STATUS, row.get(STATUS));
        payload.put("totalCents", row.get("total_cents"));
        payload.put("items", decode(row.get("items").toString()));
        payload.put("address", row.get("address"));
        payload.put("traceId", row.get(TRACE_FIELD));
        payload.put("at", Instant.now().toString());
        payload.put("courier", Domain.coordinates(((Number) row.get(PROGRESS)).intValue()));
        db.update("INSERT INTO outbox(order_id,payload,routing_key,rabbit_sent) VALUES (?,?::jsonb,?,?)", row.get("id"), encode(payload), route, route == null);
        // Координаты уже видны в Kafka/CQRS; INFO только для смены этапа, чтобы ELK не стал узким местом.
        if ("IN_TRANSIT".equals(row.get(STATUS)) && ((Number) row.get(PROGRESS)).intValue() > 0) {
            log.debug("order={} position={} originTraceId={}", row.get("id"), row.get(PROGRESS), row.get(TRACE_FIELD));
        } else
            log.info("order={} status={} version={} originTraceId={}", row.get("id"), row.get(STATUS), row.get(VERSION), row.get(TRACE_FIELD));
    }

    public Object decode(String value) {
        try {
            return json.readValue(value, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
