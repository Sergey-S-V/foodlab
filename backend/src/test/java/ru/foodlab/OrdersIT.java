package ru.foodlab;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Настоящий PostgreSQL нужен для проверки ON CONFLICT, jsonb и транзакционной блокировки. H2 это не заменяет. */
@Testcontainers
class OrdersIT {
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17-alpine");
    static JdbcTemplate db; static TransactionTemplate tx; static OrderService orders; static Projector projector;
    static final Domain.Checkout request=new Domain.Checkout(List.of(new Domain.Item("pizza",1)),"Тестовый адрес");
    @BeforeAll static void setup() {
        var source=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
        Flyway.configure().dataSource(source).load().migrate();db=new JdbcTemplate(source);
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var json=new ObjectMapper();orders=new OrderService(db,json,new SimpleMeterRegistry(),Tracer.NOOP,1,1);projector=new Projector(db,json);
    }
    @BeforeEach void clear() { db.execute("TRUNCATE projection.events,projection.order_view,outbox,orders RESTART IDENTITY CASCADE"); }
    @Test void duplicatePaymentCreatesExactlyOneOrderAndOneOutboxEvent() {
        var first=tx.execute(s->orders.checkout("same-key-123",request));var again=tx.execute(s->orders.checkout("same-key-123",request));
        assertThat(again).containsEntry("id",first.get("id")).containsEntry("replayed",true);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox",Long.class)).isEqualTo(1);
    }
    @Test void concurrentPaymentsAreIdempotent() throws Exception {
        try(var pool=Executors.newFixedThreadPool(8)) {
            List<Callable<Object>> calls=new ArrayList<>();for(int i=0;i<8;i++)calls.add(()->tx.execute(s->orders.checkout("concurrent-key",request)).get("id"));
            var futures=pool.invokeAll(calls);Set<Object> ids=new HashSet<>();for(var future:futures)ids.add(future.get());
            assertThat(ids).hasSize(1);assertThat(db.queryForObject("SELECT count(*) FROM orders",Long.class)).isEqualTo(1);
        }
    }
    @Test void sameKeyWithDifferentCartIsConflict() {
        tx.execute(s->orders.checkout("same-key-123",request));
        assertThatThrownBy(()->tx.execute(s->orders.checkout("same-key-123",new Domain.Checkout(List.of(new Domain.Item("cake",1)),"Адрес")))).hasMessageContaining("409");
    }
    @Test void rollbackLeavesNeitherOrderNorEvent() {
        assertThatThrownBy(()->tx.execute(s->{orders.checkout("rollback-key",request);throw new IllegalStateException("crash before commit");})).hasMessageContaining("crash");
        assertThat(db.queryForObject("SELECT count(*) FROM orders",Long.class)).isZero();assertThat(db.queryForObject("SELECT count(*) FROM outbox",Long.class)).isZero();
    }
    @Test void completeWorkflowAndDuplicatesPreserveState() throws Exception {
        UUID id=(UUID)tx.execute(s->orders.checkout("workflow-key",request)).get("id");
        tx.executeWithoutResult(s->orders.begin(id,"PAID","COOKING"));tx.executeWithoutResult(s->orders.begin(id,"PAID","COOKING"));
        db.update("UPDATE orders SET due_at=now()-interval '1 second' WHERE id=?",id);tx.executeWithoutResult(s->orders.tick());
        tx.executeWithoutResult(s->orders.begin(id,"READY","IN_TRANSIT"));db.update("UPDATE orders SET due_at=now()-interval '1 second',updated_at=now()-interval '2 seconds' WHERE id=?",id);tx.executeWithoutResult(s->orders.tick());
        assertThat(db.queryForObject("SELECT status FROM orders WHERE id=?",String.class,id)).isEqualTo("DELIVERED");
        var events=db.queryForList("SELECT payload::text FROM outbox ORDER BY id",String.class);
        projector.applyBatch(events);
        projector.applyBatch(List.of(events.getFirst(),events.getLast(),events.getFirst()));
        assertThat(db.queryForObject("SELECT payload->>'status' FROM projection.order_view",String.class)).isEqualTo("DELIVERED");
        assertThat(db.queryForObject("SELECT count(*) FROM projection.events",Long.class)).isEqualTo(5);
    }
}
