package com.belleza.reservas.mensajeria;

import com.belleza.reservas.model.Cita;
import com.belleza.reservas.model.Especialista;
import com.belleza.reservas.model.Servicio;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests unitarios de CitaHistorialPublicador con KafkaTemplate mockeado (sin Kafka).
 * La cita ya está guardada cuando se publica (afterCommit): un fallo de Kafka nunca debe
 * llegar a la petición del usuario como un 500 (guía 3.3.3).
 * Sin transacción activa, publicar() envía de inmediato: así se prueba el envío directamente.
 */
@ExtendWith(MockitoExtension.class)
class CitaHistorialPublicadorTest {

    @Mock
    private KafkaTemplate<String, CitaHistorialEvento> kafkaTemplate;

    private CitaHistorialPublicador publicador;
    private Cita cita;

    @BeforeEach
    void preparar() {
        publicador = new CitaHistorialPublicador(kafkaTemplate, "salon.citas.historial");

        Servicio servicio = new Servicio();
        servicio.setNombre("Manicure");
        Especialista especialista = new Especialista();
        especialista.setNombre("Camila");
        cita = new Cita();
        cita.setId(7L);
        cita.setClienteId("clienta-123");
        cita.setServicio(servicio);
        cita.setEspecialista(especialista);
        cita.setInicio(Instant.parse("2026-12-10T15:00:00Z"));
    }

    @Test
    void publicar_siSendLanzaExcepcion_noLaPropaga() {
        // Error síncrono: por ejemplo, Kafka no responde dentro de max.block.ms
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenThrow(new KafkaException("Send failed"));

        assertDoesNotThrow(() -> publicador.publicar(TipoEventoCita.CREADA, cita));
    }

    @Test
    void publicar_siElFuturoFalla_noLaPropaga() {
        // Error asíncrono: el broker no confirma el mensaje
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("Broker no disponible")));

        assertDoesNotThrow(() -> publicador.publicar(TipoEventoCita.APROBADA, cita));
    }

    @Test
    void publicar_enviaConKeyIdDeLaCitaYHeaderCorrelationId() {
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());

        publicador.publicar(TipoEventoCita.CREADA, cita);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, CitaHistorialEvento>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        ProducerRecord<String, CitaHistorialEvento> enviado = captor.getValue();
        assertEquals("7", enviado.key());
        assertEquals(TipoEventoCita.CREADA, enviado.value().getTipo());
        assertNotNull(enviado.value().getEventoId());
        assertNotNull(enviado.headers().lastHeader(CitaHistorialPublicador.HEADER_CORRELATION_ID));
    }
}
