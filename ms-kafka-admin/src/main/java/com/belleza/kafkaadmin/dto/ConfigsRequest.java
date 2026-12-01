package com.belleza.kafkaadmin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.Map;

/**
 * Pedido para modificar las configs de un tópico. Solo cambia las que vienen; el resto queda igual.
 *
 * @param configs por ejemplo {"retention.ms": "7200000"}
 */
public record ConfigsRequest(
        @NotEmpty(message = "debe traer al menos una config")
        Map<@NotBlank(message = "el nombre de la config no puede estar vacío") String,
            @NotBlank(message = "el valor de la config no puede estar vacío") String> configs) {
}
