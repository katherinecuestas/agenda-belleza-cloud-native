package com.belleza.kafkaadmin.dto;

/** Un consumer group en el listado: id, estado (STABLE, EMPTY, ...) y cantidad de miembros conectados. */
public record GrupoResumenResponse(String id, String estado, int miembros) {
}
