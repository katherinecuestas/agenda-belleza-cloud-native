package com.belleza.kafkaadmin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Aplicación principal de ms-kafka-admin
 *
 * API para administrar Kafka: tópicos, configs, particiones y consumer groups (Admin de Kafka)
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class KafkaAdminApplication {

	public static void main(String[] args) {
		// Levanta la aplicación Spring Boot
		SpringApplication.run(KafkaAdminApplication.class, args);
	}

}
