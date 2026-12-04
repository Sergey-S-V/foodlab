package ru.foodlab;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class DomainTest {
    @Test void pricesComeFromServerAndUseIntegerCents() {
        assertThat(Domain.total(List.of(new Domain.Item("pizza",2),new Domain.Item("cake",1)))).isEqualTo(167000);
    }
    @ParameterizedTest @ValueSource(ints={-1,0,21,1000000})
    void refusesInvalidQuantity(int quantity) { assertThatThrownBy(()->Domain.total(List.of(new Domain.Item("pizza",quantity)))).hasMessageContaining("Количество"); }
    @Test void refusesUnknownProduct() { assertThatThrownBy(()->Domain.total(List.of(new Domain.Item("fake",1)))).hasMessageContaining("Неизвестное"); }
    @Test void refusesEmptyCart() { assertThatThrownBy(()->Domain.total(List.of())).hasMessageContaining("Корзина"); }
    @Test void simulatedRouteEndsAtCustomer() {
        assertThat(Domain.coordinates(100)).containsEntry("progress",100).containsEntry("simulated",true);
        assertThat((Double)Domain.coordinates(100).get("lat")).isCloseTo(55.767,within(0.000001));
    }
}
