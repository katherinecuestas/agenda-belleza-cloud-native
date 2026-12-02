package com.belleza.reservas.mensajeria;

import com.belleza.reservas.model.Cita;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Productor Kafka: envía el historial de cada cita al tópico 'salon.citas.historial' (guía 3.2.2).
 * Funciona en paralelo a RabbitMQ (CitaEventoPublicador), sin reemplazarlo.
 */
@Service
public class CitaHistorialPublicador {

    private static final Logger log = LoggerFactory.getLogger(CitaHistorialPublicador.class);

    // Header con el id de correlación: el consumidor lo pone en sus logs (MDC) para seguir el mensaje (guía 3.3.3)
    public static final String HEADER_CORRELATION_ID = "correlationId";

    // KafkaTemplate: la clase de Spring Kafka para enviar mensajes (guía 3.2.2)
    private final KafkaTemplate<String, CitaHistorialEvento> kafkaTemplate;
    private final String topico;

    public CitaHistorialPublicador(KafkaTemplate<String, CitaHistorialEvento> kafkaTemplate,
            @Value("${salon.kafka.topico.historial}") String topico) {
        this.kafkaTemplate = kafkaTemplate;
        this.topico = topico;
    }

    public void publicar(TipoEventoCita tipo, Cita cita) {
        // El DTO se arma YA (dentro de la transacción): servicio y especialista son LAZY
        // y después del commit ya no se podrían leer de la base
        CitaHistorialEvento evento = new CitaHistorialEvento(
                UUID.randomUUID(), // eventoId: ID único de este mensaje (idempotencia en el consumidor)
                cita.getId(),
                tipo,
                cita.getClienteId(),
                cita.getEspecialista().getNombre(),
                cita.getServicio().getNombre(),
                cita.getInicio(),
                System.currentTimeMillis());

        // afterCommit: espera a que la cita quede guardada en la BD y RECIÉN ahí envía a Kafka.
        // Si la transacción falla (rollback), no se envía nada: Kafka nunca tendrá una cita que no existe.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enviar(evento);
                }
            });
        } else {
            // Sin transacción (por ejemplo, en un test) no hay commit que esperar: se envía de inmediato
            enviar(evento);
        }
    }

    private void enviar(CitaHistorialEvento evento) {
        String key = String.valueOf(evento.getCitaId());
        // correlationId (UUID) en un header: permite seguir este mensaje en los logs de todos los servicios
        String correlationId = UUID.randomUUID().toString();
        try {
            // Key: id de la cita (para garantizar orden por cita)
            ProducerRecord<String, CitaHistorialEvento> mensaje = new ProducerRecord<>(topico, key, evento);
            mensaje.headers().add(HEADER_CORRELATION_ID, correlationId.getBytes(StandardCharsets.UTF_8));

            kafkaTemplate.send(mensaje)
                    .whenComplete((resultado, error) -> {
                        // Error asíncrono: el broker no confirmó el mensaje
                        if (error != null) {
                            log.error("[KAFKA] No se pudo enviar cita {} ({}) a '{}' correlationId={}: {}",
                                    key, evento.getTipo(), topico, correlationId, error.getMessage());
                        } else {
                            log.info("[KAFKA] Enviado cita {} ({}) a '{}' correlationId={} partición {} offset {}",
                                    key, evento.getTipo(), topico, correlationId,
                                    resultado.getRecordMetadata().partition(),
                                    resultado.getRecordMetadata().offset());
                        }
                    });
        } catch (RuntimeException e) {
            // Error síncrono: send() falla antes de enviar (por ejemplo, Kafka no responde en max.block.ms).
            // La cita ya está guardada (afterCommit); un fallo de Kafka no debe devolver 500 - guía 3.3.3.
            // Igual que CitaEventoPublicador con RabbitMQ: solo se registra y la petición sigue.
            log.error("[KAFKA] No se pudo enviar cita {} ({}) a '{}' correlationId={}: {}",
                    key, evento.getTipo(), topico, correlationId, e.getMessage());
        }
    }
}
