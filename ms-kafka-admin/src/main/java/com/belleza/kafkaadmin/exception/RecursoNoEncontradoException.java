package com.belleza.kafkaadmin.exception;

/** El tópico o el consumer group no existe en Kafka → 404. */
public class RecursoNoEncontradoException extends RuntimeException {

    public RecursoNoEncontradoException(String mensaje) {
        super(mensaje);
    }
}
