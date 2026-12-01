package com.belleza.analitica.historial;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * Consumidor Kafka: lee el historial de citas del tópico 'salon.citas.historial' (guía 3.2.1).
 * Manejo de errores (guía 3.3.3): validación, reintentos con backoff, DLT, correlation ID e idempotencia.
 */
@Service
public class CitaHistorialConsumidor {

    private static final Logger log = LoggerFactory.getLogger(CitaHistorialConsumidor.class);

    // Nombre del header que envía ms-reservas y de la clave en el MDC (aparece en cada línea de log)
    public static final String CORRELATION_ID = "correlationId";

    private final ProcesadorHistorial procesador;

    public CitaHistorialConsumidor(ProcesadorHistorial procesador) {
        this.procesador = procesador;
    }

    /**
     * @KafkaListener: Spring escucha el tópico y llama a este método por cada mensaje (guía 3.2.1)
     * groupId "analitica": las particiones del tópico se reparten entre las instancias de este grupo
     * @Valid: valida el DTO con JSR-380 antes de entrar al método (Validator configurado en KafkaErrorConfig).
     *         Si no cumple, se lanza una excepción NO reintentable y el mensaje va directo a la DLT.
     */
    @KafkaListener(topics = "${salon.kafka.topico.historial}", groupId = "analitica")
    public void consumir(
            @Payload @Valid CitaHistorialEvento evento,              // el valor del mensaje, ya convertido y validado
            @Header(KafkaHeaders.RECEIVED_PARTITION) int particion,  // partición de donde vino
            @Header(KafkaHeaders.OFFSET) long offset,                // posición del mensaje en esa partición
            @Header(KafkaHeaders.RECEIVED_KEY) String key,           // key = id de la cita
            @Header(name = CORRELATION_ID, required = false) byte[] correlationId) { // header de ms-reservas

        // MDC: el correlationId queda en todas las líneas de log de este mensaje (guía 3.3.3)
        if (correlationId != null) {
            MDC.put(CORRELATION_ID, new String(correlationId, StandardCharsets.UTF_8));
        }
        try {
            // INFO: flujo normal (guía 3.3.3, niveles de log)
            log.info("[KAFKA] Evento recibido partición={} offset={} key={} tipo={} citaId={}",
                    particion, offset, key, evento.getTipo(), evento.getCitaId());
            procesador.procesarUnaVez(evento);
        } finally {
            // Se limpia SIEMPRE: el hilo del consumidor se reutiliza para el siguiente mensaje
            MDC.remove(CORRELATION_ID);
        }
    }
}
