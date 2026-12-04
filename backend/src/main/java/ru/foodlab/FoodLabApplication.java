package ru.foodlab;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Запускайте один jar разными ролями: команды, фоновые задания и read-side CQRS.
 */
@SpringBootApplication
@EnableScheduling
public class FoodLabApplication {
    public static void main(String[] args) {
        SpringApplication.run(FoodLabApplication.class, args);
    }
}
