package com.belleza.analitica.historial;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

/**
 * Consumidor Kafka: lee el historial de citas del tópico 'salon.citas.historial' (guía 3.2.1).
 */
@Service
public class CitaHistorialConsumidor {

    private static final Logger log = LoggerFactory.getLogger(CitaHistorialConsumidor.class);

    /**
     * @KafkaListener: Spring escucha el tópico y llama a este método por cada mensaje (guía 3.2.1)
     * groupId "analitica": las particiones del tópico se reparten entre las instancias de este grupo
     */
    @KafkaListener(topics = "${salon.kafka.topico.historial}", groupId = "analitica")
    public void consumir(
            @Payload CitaHistorialEvento evento,                     // el valor del mensaje, ya convertido al DTO
            @Header(KafkaHeaders.RECEIVED_PARTITION) int particion,  // partición de donde vino
            @Header(KafkaHeaders.OFFSET) long offset,                // posición del mensaje en esa partición
            @Header(KafkaHeaders.RECEIVED_KEY) String key) {         // key = id de la cita

        log.info("[KAFKA] Recibido partición={} offset={} key={} tipo={} citaId={}",
                particion, offset, key, evento.getTipo(), evento.getCitaId());
    }
}
