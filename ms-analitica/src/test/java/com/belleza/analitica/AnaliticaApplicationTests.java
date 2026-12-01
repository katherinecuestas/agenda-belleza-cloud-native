package com.belleza.analitica;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Carga el contexto completo SIN Kafka: ni el listener ni el pipeline de Streams arrancan
 * (auto-startup=false), así el test pasa en CI, donde no hay brokers, y en local no
 * consume ni guarda offsets de los tópicos reales.
 * La base H2 va en memoria: el test no crea la carpeta ./data.
 */
@SpringBootTest(properties = {
		"spring.kafka.listener.auto-startup=false",
		"spring.kafka.streams.auto-startup=false",
		"spring.datasource.url=jdbc:h2:mem:analitica-test" })
class AnaliticaApplicationTests {

	@Test
	void contextLoads() {
	}

}
