package com.belleza.kafkaadmin.dto;

import java.util.List;

/** Detalle de un consumer group: estado, miembros y, por partición, offsets y LAG. */
public record GrupoDetalleResponse(
        String id,
        String estado,
        List<MiembroResponse> miembros,
        List<OffsetParticionResponse> offsets,
        long lagTotal) {
}
