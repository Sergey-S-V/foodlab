package ru.foodlab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Kafka offset подтверждается после успешного commit проекции; повтор не меняет новую версию.
 */
@Component
@ConditionalOnProperty(name = "app.role", havingValue = "projector")
public class Projector {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public Projector(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @KafkaListener(topics = "orders.events", concurrency = "3")
    @Transactional
    public void applyBatch(List<String> events) throws JsonProcessingException {
        Map<UUID, Object[]> snapshots = new LinkedHashMap<>();
        List<Object[]> history = new ArrayList<>();
        for (String event : events) {
            var node = json.readTree(event);
            UUID id = UUID.fromString(node.get("id").asText());
            long version = node.get("version").asLong();
            Object[] entry = {id, version, event};
            history.add(entry);
            Object[] previous = snapshots.get(id);
            // PostgreSQL multi-row UPSERT не должен дважды обновлять один id в одной пачке.
            if (previous == null || version > (Long) previous[1]) snapshots.put(id, entry);
        }
        db.batchUpdate("INSERT INTO projection.order_view(id,version,payload) VALUES (?,?,?::jsonb) ON CONFLICT(id) DO UPDATE SET version=excluded.version,payload=excluded.payload,updated_at=now() WHERE projection.order_view.version < excluded.version", new ArrayList<>(snapshots.values()));
        db.batchUpdate("INSERT INTO projection.events(order_id,version,payload) VALUES (?,?,?::jsonb) ON CONFLICT DO NOTHING", history);
    }
}
