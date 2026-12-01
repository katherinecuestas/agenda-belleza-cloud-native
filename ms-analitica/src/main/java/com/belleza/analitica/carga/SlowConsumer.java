package com.belleza.analitica.carga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Consumidor lento de la prueba de carga (guía 3.3.2): sirve para ver crecer y bajar el LAG.
 * Solo existe con el perfil "carga".
 */
@Component
@Profile("carga")
public class SlowConsumer {

    private static final Logger log = LoggerFactory.getLogger(SlowConsumer.class);

    private final AtomicLong procesados = new AtomicLong();

    // Los mensajes de carga son texto: este listener usa StringDeserializer
    // (el resto de ms-analitica usa el deserializador JSON)
    @KafkaListener(topics = "${salon.kafka.topico.carga}", groupId = "carga-lento",
            properties = "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer")
    public void consumir(String mensaje) throws InterruptedException {
        // 10ms por mensaje = máx 100 mensajes/segundo (guía 3.3.2)
        Thread.sleep(10);
        long total = procesados.incrementAndGet();
        // Un log cada 500 mensajes, para no llenar la consola
        if (total % 500 == 0) {
            log.info("[CARGA] SlowConsumer lleva {} mensajes procesados (último: {})", total, mensaje);
        }
    }
}
