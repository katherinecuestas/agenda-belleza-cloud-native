package com.belleza.kafkaadmin.dto;

import java.util.Map;

/** Tópico recién creado: lo que se pidió y Kafka aceptó. */
public record TopicoCreadoResponse(String nombre, int particiones, int replicas, Map<String, String> configs) {
}
