package keel;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class KeelApplication {
    public static void main(String[] args) {
        SpringApplication.run(KeelApplication.class, args);
    }
}
