package com.belleza.kafkaadmin.dto;

import java.util.List;
import java.util.Map;

/**
 * Detalle de un tópico: sus particiones y las configs propias del tópico
 * (las que se fijaron al crearlo o con PUT /config; no las heredadas del broker).
 */
public record TopicoDetalleResponse(
        String nombre,
        boolean interno,
        int totalParticiones,
        int replicas,
        List<ParticionResponse> particiones,
        Map<String, String> configs) {
}
