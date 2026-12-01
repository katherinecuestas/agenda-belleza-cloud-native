package com.belleza.analitica.carga;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Productor para la prueba de carga, con el tuning de la guía 3.3.2 (KafkaProducerConfig).
 * Solo existe con el perfil "carga": sin él, ms-analitica arranca igual que siempre.
 */
@Configuration
@Profile("carga")
public class CargaProducerConfig {

    @Bean
    public ProducerFactory<String, String> cargaProducerFactory(
            @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        // Key y valor son texto ("sensor-N" y "mensaje-N")
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        // Batch de 32KB (default 16KB): menos viajes de red (guía 3.3.2)
        config.put(ProducerConfig.BATCH_SIZE_CONFIG, 32768);
        // Espera hasta 20ms para llenar el batch (guía 3.3.2)
        config.put(ProducerConfig.LINGER_MS_CONFIG, 20);
        // Compresión snappy: balance entre CPU y red (guía 3.3.2)
        config.put(ProducerConfig.COMPRESSION_TYPE_CONFIG, "snappy");
        return new DefaultKafkaProducerFactory<>(config);
    }

    @Bean
    public KafkaTemplate<String, String> cargaKafkaTemplate(ProducerFactory<String, String> cargaProducerFactory) {
        return new KafkaTemplate<>(cargaProducerFactory);
    }
}
