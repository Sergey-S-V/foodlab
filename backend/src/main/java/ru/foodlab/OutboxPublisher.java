package ru.foodlab;

import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.LoggerFactory;

/**
 * At-least-once: сбой после отправки до commit даёт повтор. Потребители обязаны быть идемпотентными.
 */
@Component
@ConditionalOnProperty(name = "app.role", havingValue = "worker")
public class OutboxPublisher {
    static final String PENDING_SQL = "SELECT * FROM outbox WHERE NOT kafka_sent OR NOT rabbit_sent ORDER BY id LIMIT 200 FOR UPDATE SKIP LOCKED";
    private final JdbcTemplate db;
    private final KafkaTemplate<String, String> kafka;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;

    public OutboxPublisher(JdbcTemplate db, KafkaTemplate<String, String> kafka, RabbitTemplate rabbit, TransactionTemplate tx, MeterRegistry meters) {
        this.db = db;
        this.kafka = kafka;
        this.rabbit = rabbit;
        this.tx = tx;
        this.meters = meters;
        meters.gauge("foodlab_outbox_pending", this, p -> p.pending());
    }

    private double pending() {
        return Objects.requireNonNullElse(db.queryForObject("SELECT count(*) FROM outbox WHERE NOT kafka_sent OR NOT rabbit_sent", Long.class), 0L);
    }

    @Scheduled(fixedDelay = 50)
    public void flush() {
        try {
            tx.executeWithoutResult(s -> publishBatch());
        } catch (RuntimeException e) {
            meters.counter("foodlab_outbox_retries_total").increment();
            LoggerFactory.getLogger(getClass()).warn("Outbox retry: {}", e.getMessage());
        }
    }

    private void publishBatch() {
        List<Map<String, Object>> batch = db.queryForList(PENDING_SQL);
        sendKafka(batch);
        sendRabbitBatch(batch);
    }

    private void sendKafka(List<Map<String, Object>> batch) {
        List<CompletableFuture<?>> acknowledgments = new ArrayList<>();
        List<Object[]> completed = new ArrayList<>();
        // Пачка заполняет producer buffer до ожидания ack, а не платит linger.ms за каждый event.
        for (Map<String, Object> row : batch) {
            if (!Boolean.TRUE.equals(row.get("kafka_sent"))) {
                acknowledgments.add(kafka.send("orders.events", row.get("order_id").toString(), row.get("payload").toString()));
                completed.add(new Object[]{row.get("id")});
            }
        }
        await(CompletableFuture.allOf(acknowledgments.toArray(CompletableFuture[]::new)), 10);
        if (!completed.isEmpty()) db.batchUpdate("UPDATE outbox SET kafka_sent=true WHERE id=?", completed);
    }

    private void sendRabbitBatch(List<Map<String, Object>> batch) {
        List<CorrelationData> confirmations = new ArrayList<>();
        List<Object[]> delivered = new ArrayList<>();
        // Отправляем всю пачку до ожидания confirms: durable disk fsync не оплачивается последовательно за каждый job.
        for (Map<String, Object> row : batch) {
            if (!Boolean.TRUE.equals(row.get("rabbit_sent"))) {
                CorrelationData correlation = new CorrelationData(row.get("id").toString());
                rabbit.convertAndSend("foodlab.work", row.get("routing_key").toString(), row.get("payload").toString(), correlation);
                confirmations.add(correlation);
                delivered.add(new Object[]{row.get("id")});
            }
        }
        await(CompletableFuture.allOf(confirmations.stream().map(CorrelationData::getFuture).toArray(CompletableFuture[]::new)), 5);
        for (CorrelationData correlation : confirmations) {
            if (!correlation.getFuture().join().isAck() || correlation.getReturned() != null)
                throw new IllegalStateException("RabbitMQ did not confirm routing");
        }
        if (!delivered.isEmpty()) db.batchUpdate("UPDATE outbox SET rabbit_sent=true WHERE id=?", delivered);
    }

    private <T> T await(CompletableFuture<T> future, int seconds) {
        try {
            return future.get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            // Shutdown должен сохранить interrupt, а не продолжать новую отправку.
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Outbox interrupted", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Outbox delivery failed", e);
        }
    }
}
