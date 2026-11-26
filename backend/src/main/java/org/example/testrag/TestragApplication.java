package org.example.testrag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TestragApplication {

    public static void main(String[] args) {
        SpringApplication.run(TestragApplication.class, args);
    }

}
