package ru.foodlab;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Fault cases важнее happy path: событие нельзя отметить отправленным при отказе broker. */
class OutboxPublisherTest {
    JdbcTemplate db;
    KafkaTemplate<String,String> kafka;
    RabbitTemplate rabbit;
    SimpleMeterRegistry metrics;
    OutboxPublisher publisher;
    @BeforeEach @SuppressWarnings("unchecked") void setup() {
        db=mock(JdbcTemplate.class);kafka=mock(KafkaTemplate.class);rabbit=mock(RabbitTemplate.class);
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var tx=new TransactionTemplate(manager);metrics=new SimpleMeterRegistry();
        publisher=new OutboxPublisher(db,kafka,rabbit,tx,metrics);
    }
    Map<String,Object> row(boolean kafkaSent,boolean rabbitSent) {
        return Map.of("id",1L,"order_id",UUID.randomUUID(),"payload","{}","routing_key","kitchen","kafka_sent",kafkaSent,"rabbit_sent",rabbitSent);
    }
    @Test void confirmedBatchMarksKafkaAndRabbitOnlyAfterAcknowledgments() {
        var row=row(false,false);when(db.queryForList(OutboxPublisher.PENDING_SQL)).thenReturn(List.of(row));
        when(kafka.send(anyString(),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        doAnswer(i->{CorrelationData c=i.getArgument(3);c.getFuture().complete(new CorrelationData.Confirm(true,null));return null;}).when(rabbit).convertAndSend(eq("foodlab.work"),eq("kitchen"),any(Object.class),any(CorrelationData.class));
        publisher.flush();verify(db).batchUpdate(eq("UPDATE outbox SET kafka_sent=true WHERE id=?"),anyList());verify(db).batchUpdate(eq("UPDATE outbox SET rabbit_sent=true WHERE id=?"),anyList());
    }
    @Test void kafkaFailureLeavesDeliveryFlagsUnchangedAndCountsRetry() {
        when(db.queryForList(OutboxPublisher.PENDING_SQL)).thenReturn(List.of(row(false,false)));
        when(kafka.send(anyString(),anyString(),anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker offline")));
        publisher.flush();verify(db,never()).batchUpdate(anyString(),anyList());verifyNoInteractions(rabbit);
        assertThat(metrics.counter("foodlab_outbox_retries_total").count()).isEqualTo(1);
    }
    @Test void rabbitNackDoesNotMarkTaskDelivered() {
        when(db.queryForList(OutboxPublisher.PENDING_SQL)).thenReturn(List.of(row(true,false)));
        doAnswer(i->{CorrelationData c=i.getArgument(3);c.getFuture().complete(new CorrelationData.Confirm(false,"disk full"));return null;}).when(rabbit).convertAndSend(eq("foodlab.work"),eq("kitchen"),any(Object.class),any(CorrelationData.class));
        publisher.flush();verify(db,never()).batchUpdate(anyString(),anyList());assertThat(metrics.counter("foodlab_outbox_retries_total").count()).isEqualTo(1);
    }
    @Test void unroutableConfirmedMessageIsRetriedInsteadOfLost() {
        when(db.queryForList(OutboxPublisher.PENDING_SQL)).thenReturn(List.of(row(true,false)));
        doAnswer(i->{CorrelationData c=i.getArgument(3);c.setReturned(new ReturnedMessage(new Message(new byte[0],new MessageProperties()),312,"NO_ROUTE","foodlab.work","kitchen"));c.getFuture().complete(new CorrelationData.Confirm(true,null));return null;}).when(rabbit).convertAndSend(eq("foodlab.work"),eq("kitchen"),any(Object.class),any(CorrelationData.class));
        publisher.flush();verify(db,never()).batchUpdate(anyString(),anyList());assertThat(metrics.counter("foodlab_outbox_retries_total").count()).isEqualTo(1);
    }
    @Test void alreadyDeliveredDestinationsAreNotSentTwiceAndGaugeHandlesEmptyCount() {
        when(db.queryForList(OutboxPublisher.PENDING_SQL)).thenReturn(List.of(row(true,true)));publisher.flush();verifyNoInteractions(kafka,rabbit);
        assertThat(metrics.get("foodlab_outbox_pending").gauge().value()).isZero();
    }
}
