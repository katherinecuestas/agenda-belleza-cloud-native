package com.belleza.analitica;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Carga el contexto completo SIN Kafka: los listeners no arrancan
 * (auto-startup=false), así el test pasa en CI, donde no hay brokers.
 */
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class AnaliticaApplicationTests {

	@Test
	void contextLoads() {
	}

}
