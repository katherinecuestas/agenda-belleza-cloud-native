package com.belleza.kafkaadmin.exception;

/** Kafka no responde (ningún broker disponible o se agotó el tiempo) → 503. */
public class BrokerNoDisponibleException extends RuntimeException {

    public BrokerNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
