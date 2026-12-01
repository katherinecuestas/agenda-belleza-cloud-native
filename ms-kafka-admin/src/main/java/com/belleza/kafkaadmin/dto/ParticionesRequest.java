package com.belleza.kafkaadmin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Pedido para aumentar las particiones de un tópico.
 *
 * @param total cantidad FINAL de particiones (no cuántas se agregan); debe ser mayor que la actual
 */
public record ParticionesRequest(
        @NotNull(message = "es obligatorio") @Positive(message = "debe ser mayor que 0")
        @Max(value = 1000, message = "no puede superar 1000")
        Integer total) {
}
