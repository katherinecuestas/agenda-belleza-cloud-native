package com.belleza.kafkaadmin.dto;

/** Resultado de aumentar las particiones: cuántas había y cuántas hay ahora. */
public record ParticionesResponse(String nombre, int antes, int ahora) {
}
