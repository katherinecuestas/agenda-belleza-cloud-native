package com.belleza.kafkaadmin.exception;

/**
 * Kafka rechazó la operación con un error que no tiene una respuesta propia
 * (por ejemplo, falta de permisos en el cluster) → 502, con el texto del broker.
 */
public class ErrorBrokerException extends RuntimeException {

    public ErrorBrokerException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
