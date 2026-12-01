package com.belleza.analitica.idempotencia;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Tabla processed_messages (guía 3.3.3, patrón Check-then-Act): guarda el ID de cada mensaje ya procesado.
 * message_id es la PK: la base de datos rechaza un segundo INSERT con el mismo ID (clave duplicada).
 */
@Entity
@Table(name = "processed_messages")
@Getter
@NoArgsConstructor  // lo necesita JPA
@AllArgsConstructor
public class ProcessedMessage {

    @Id
    @Column(name = "message_id", length = 100)
    private String messageId;       // eventoId del mensaje

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;    // cuándo se procesó
}
