package ru.foodlab;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Map;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/**
 * Цены задаёт сервер. Деньги — целые копейки: double для оплаты применять нельзя.
 */
public final class Domain {
    private Domain() {
    }

    public record Dish(String id, String name, String description, int priceCents, String emoji) {
    }

    public record Item(@NotBlank String dishId, @Min(1) @Max(20) int quantity) {
    }

    public record Checkout(@NotEmpty @Size(max = 20) List<@Valid Item> items,
                           @NotBlank @Size(max = 300) String address) {
    }

    public static final List<Dish> MENU = List.of(
            new Dish("pizza", "Пицца Маргарита", "Томаты, моцарелла, базилик · 450 г", 69000, "🍕"),
            new Dish("burger", "Бургер шефа", "Говядина, чеддер, авторский соус · 320 г", 54000, "🍔"),
            new Dish("pasta", "Паста с грибами", "Сливочный соус, пармезан · 300 г", 62000, "🍝"),
            new Dish("salad", "Зелёный салат", "Авокадо, огурец, цитрусовая заправка · 220 г", 39000, "🥗"),
            new Dish("soup", "Томатный суп", "Печёные томаты, тёплая фокачча · 350 г", 35000, "🍲"),
            new Dish("cake", "Чизкейк", "Ванильный крем, ягодный соус · 150 г", 29000, "🍰"));

    public static int total(List<Item> items) {
        if (items == null || items.isEmpty() || items.size() > 20) throw bad("Корзина пуста или слишком велика");
        int total = 0;
        for (Item item : items) {
            if (item.quantity() < 1 || item.quantity() > 20) throw bad("Количество: 1–20");
            Dish dish = MENU.stream().filter(d -> d.id().equals(item.dishId())).findFirst()
                    .orElseThrow(() -> bad("Неизвестное блюдо: " + item.dishId()));
            total = Math.addExact(total, Math.multiplyExact(dish.priceCents(), item.quantity()));
        }
        return total;
    }

    public static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public static Map<String, Object> coordinates(int progress) {
        // Маршрут условный: координаты не выдаются за настоящее местоположение человека.
        return Map.of("lat", 55.751 + 0.016 * progress / 100.0, "lon", 37.617 + 0.025 * progress / 100.0,
                "progress", progress, "simulated", true);
    }
}
