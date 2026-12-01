package com.belleza.kafkaadmin.exception;

/**
 * La operación choca con el estado actual → 409. Por ejemplo: el tópico ya existe
 * o es un tópico protegido (interno de Kafka o del sistema de reservas).
 */
public class ConflictoException extends RuntimeException {

    public ConflictoException(String mensaje) {
        super(mensaje);
    }
}
