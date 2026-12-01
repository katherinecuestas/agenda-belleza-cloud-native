package com.belleza.kafkaadmin.config;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.util.Properties;

/**
 * Configuración de Kafka
 */
@Configuration
public class KafkaConfig {

    /**
     * Admin (AdminClient) de Kafka: crea, consulta, modifica y borra tópicos e inspecciona consumer groups.
     * Es lo mismo que usan por dentro kafka-topics, kafka-configs, kafka-consumer-groups y Kafka UI.
     *
     * @Lazy: se crea recién en la primera petición, no al arrancar.
     * Así la app (y los tests) arrancan aunque Kafka esté apagado.
     */
    @Bean(destroyMethod = "close")
    @Lazy
    public Admin kafkaAdmin(@Value("${salon.kafka.bootstrap-servers}") String bootstrapServers) {
        Properties config = new Properties();
        config.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(AdminClientConfig.CLIENT_ID_CONFIG, "ms-kafka-admin");
        // Si Kafka no responde, la operación falla en pocos segundos (-> 503) en vez de esperar 60 s
        config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000);
        config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5000);
        return Admin.create(config);
    }
}
