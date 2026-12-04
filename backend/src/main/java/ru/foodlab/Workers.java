package ru.foodlab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Не держим поток спящим 20 секунд: время приготовления и поездки хранится в БД.
 */
@Component
@ConditionalOnProperty(name = "app.role", havingValue = "worker")
public class Workers {
    private final OrderService orders;
    private final ObjectMapper json;

    public Workers(OrderService orders, ObjectMapper json) {
        this.orders = orders;
        this.json = json;
    }

    @RabbitListener(queues = "kitchen.jobs")
    public void cook(String event) throws JsonProcessingException {
        orders.begin(id(event), "PAID", "COOKING");
    }

    @RabbitListener(queues = "courier.jobs")
    public void deliver(String event) throws JsonProcessingException {
        orders.begin(id(event), "READY", "IN_TRANSIT");
    }

    private UUID id(String event) throws JsonProcessingException {
        return UUID.fromString(json.readTree(event).get("id").asText());
    }

    // Частый короткий проход обеспечивает запас обработки при 100 новых заказах/с.
    // Обновление координат всё равно ограничено courier-update-seconds внутри SQL.
    @Scheduled(fixedDelay = 100)
    public void advance() {
        orders.tick();
    }
}
