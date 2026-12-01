package com.belleza.kafkaadmin.exception;

/**
 * La solicitud es válida en forma, pero Kafka no la puede cumplir → 400. Por ejemplo: bajar las
 * particiones, un factor de réplica mayor que la cantidad de brokers o una config desconocida.
 */
public class SolicitudInvalidaException extends RuntimeException {

    public SolicitudInvalidaException(String mensaje) {
        super(mensaje);
    }
}
