package com.belleza.kafkaadmin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.Map;

/**
 * Pedido para crear un tópico.
 *
 * @param nombre      obligatorio; no puede empezar con "__" (prefijo de los tópicos internos de Kafka)
 * @param particiones si no viene, 3 (hasta 3 consumidores de un grupo en paralelo, guía 3.3.1)
 * @param replicas    factor de réplica; si no viene, 3 (una copia en cada broker, guía 3.3.1)
 * @param configs     opcional: cleanup.policy, retention.ms, min.insync.replicas, ...
 */
public record CrearTopicoRequest(
        @NotBlank(message = "es obligatorio") @NombreTopico
        @Pattern(regexp = "^(?!__).*$", message = "no puede empezar con '__' (prefijo reservado para tópicos internos de Kafka)")
        String nombre,
        @Min(value = 1, message = "debe ser al menos 1") @Max(value = 1000, message = "no puede superar 1000")
        Integer particiones,
        @Min(value = 1, message = "debe ser al menos 1") @Max(value = 10, message = "no puede superar 10")
        Integer replicas,
        Map<@NotBlank(message = "el nombre de la config no puede estar vacío") String,
            @NotBlank(message = "el valor de la config no puede estar vacío") String> configs) {

    /** Valores por defecto: 3 particiones, réplica 3 y sin configs propias. */
    public CrearTopicoRequest {
        particiones = particiones == null ? 3 : particiones;
        replicas = replicas == null ? 3 : replicas;
        configs = configs == null ? Map.of() : Map.copyOf(configs);
    }
}
