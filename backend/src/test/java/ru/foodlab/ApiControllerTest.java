package ru.foodlab;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HTTP boundary, bounded caches и TTL: проверяем контракты и число обращений к зависимостям. */
class ApiControllerTest {
    JdbcTemplate db;
    StringRedisTemplate redis;
    ValueOperations<String,String> values;
    ApiController api;
    MockMvc mvc;
    ObjectMapper json=new ObjectMapper();
    @BeforeEach @SuppressWarnings("unchecked") void setup() {
        db=mock(JdbcTemplate.class);redis=mock(StringRedisTemplate.class);values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var service=new OrderService(db,json,new SimpleMeterRegistry(),Tracer.NOOP,1,1);
        api=new ApiController(service,db,redis);mvc=MockMvcBuilders.standaloneSetup(api).build();
    }
    @Test void coldCatalogPopulatesRedisAndL1AvoidsRepeatedRoundtrips() throws Exception {
        String first=api.menu();for(int i=0;i<100;i++)assertThat(api.menu()).isEqualTo(first);
        assertThat(json.readTree(first).size()).isEqualTo(6);
        verify(values,times(1)).get("catalog:v1");verify(values).set("catalog:v1",first,Duration.ofMinutes(10));
    }
    @Test void warmCatalogUsesSharedRedisValue() throws Exception {
        String catalog=json.writeValueAsString(Domain.MENU);when(values.get("catalog:v1")).thenReturn(catalog);
        mvc.perform(get("/api/menu")).andExpect(status().isOk()).andExpect(content().json(catalog));
        verify(values,never()).set(anyString(),anyString(),any(Duration.class));
    }
    @Test void recentOrdersSnapshotIsCachedAndJsonPreserved() {
        String query="SELECT payload::text FROM projection.order_view ORDER BY updated_at DESC LIMIT 30";
        when(db.queryForList(query,String.class)).thenReturn(List.of("{\"status\":\"PAID\"}"));
        assertThat(api.recent()).isEqualTo("[{\"status\":\"PAID\"}]");api.recent();verify(db,times(1)).queryForList(query,String.class);
    }
    @Test void cartHasBoundedTtlAndCanBeDeleted() {
        var cart=new Domain.Checkout(List.of(new Domain.Item("pizza",1)),"Адрес");api.saveCart("session-123",cart);
        verify(values).set(eq("cart:session-123"),anyString(),eq(Duration.ofHours(2)));
        api.clearCart("session-123");verify(redis).delete("cart:session-123");
    }
    @Test void missingCartIsEmptyAndSavedCartIsDecoded() throws Exception {
        mvc.perform(get("/api/cart/session-123")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        when(values.get("cart:session-123")).thenReturn("{\"items\":[{\"dishId\":\"pizza\",\"quantity\":1}],\"address\":\"Адрес\"}");
        mvc.perform(get("/api/cart/session-123")).andExpect(jsonPath("$.items[0].dishId").value("pizza"));
    }
    @Test void rejectsInvalidSessionAndInvalidQuantityAtHttpBoundary() throws Exception {
        mvc.perform(get("/api/cart/x")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/cart/session-123").contentType("application/json").content("{\"items\":[{\"dishId\":\"pizza\",\"quantity\":0}],\"address\":\"Адрес\"}")).andExpect(status().isBadRequest());
    }
    @Test void checkoutRequiresHeaderAndValidItems() throws Exception {
        mvc.perform(post("/api/orders/fake-checkout").contentType("application/json").content("{\"items\":[],\"address\":\"Адрес\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/orders/fake-checkout").header("Idempotency-Key","test-key-123").contentType("application/json").content("{\"items\":[],\"address\":\"Адрес\"}")).andExpect(status().isBadRequest());
        verify(db,never()).update(anyString(),any(Object[].class));
    }
    @Test void queryMissingProjectionReturns404AndMalformedUuidReturns400() throws Exception {
        UUID id=UUID.randomUUID();when(db.queryForList("SELECT payload::text FROM projection.order_view WHERE id=?",String.class,id)).thenReturn(List.of());
        mvc.perform(get("/api/orders/"+id)).andExpect(status().isNotFound());mvc.perform(get("/api/orders/not-a-uuid")).andExpect(status().isBadRequest());
    }
    @Test void queryReadsProjectionAndEventsWithoutWriteModel() throws Exception {
        UUID id=UUID.randomUUID();when(db.queryForList("SELECT payload::text FROM projection.order_view WHERE id=?",String.class,id)).thenReturn(List.of("{\"status\":\"DELIVERED\"}"));
        mvc.perform(get("/api/orders/"+id)).andExpect(jsonPath("$.status").value("DELIVERED"));
        when(db.queryForList("SELECT payload::text FROM projection.events ORDER BY created_at DESC LIMIT 60",String.class)).thenReturn(List.of("{\"version\":2}"));
        assertThat((List<?>)api.events()).hasSize(1);verify(db,never()).queryForMap(contains("FROM orders"),any(Object[].class));
    }
}
