package com.airtrace;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AirTraceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AirTraceApplication.class, args);
    }
}
