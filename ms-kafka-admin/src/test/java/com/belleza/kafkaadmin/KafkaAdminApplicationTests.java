package com.belleza.kafkaadmin;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Carga el contexto completo SIN Kafka ni Cognito: el Admin de Kafka es @Lazy (se crea recién
 * en la primera operación), y el JwtDecoder (SupplierJwtDecoder) contacta a Cognito recién con
 * el primer token. Así el test corre en CI.
 */
@SpringBootTest
class KafkaAdminApplicationTests {

	@Test
	void contextLoads() {
	}

}
