package com.belleza.kafkaadmin.dto;

import java.util.List;

/** Un consumidor conectado al grupo y las particiones que tiene asignadas (por ejemplo "salon.citas.historial-0"). */
public record MiembroResponse(String consumerId, String clientId, String host, List<String> particiones) {
}
