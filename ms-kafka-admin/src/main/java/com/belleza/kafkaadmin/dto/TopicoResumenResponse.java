package com.belleza.kafkaadmin.dto;

/** Un tópico en el listado: nombre, cantidad de particiones y factor de réplica. */
public record TopicoResumenResponse(String nombre, int particiones, int replicas) {
}
