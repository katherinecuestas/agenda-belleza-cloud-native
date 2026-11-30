package com.belleza.analitica;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Aplicación principal de ms-analitica: consumidor de Kafka (guía 3.2.1)
 *
 * Basada en:
 * https://docs.spring.io/spring-kafka/reference/
 * https://docs.spring.io/spring-boot/reference/
 */
@SpringBootApplication
public class AnaliticaApplication {

	public static void main(String[] args) {
		// Levanta la aplicación Spring Boot
		SpringApplication.run(AnaliticaApplication.class, args);
	}

}
