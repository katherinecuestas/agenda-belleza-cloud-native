package com.belleza.kafkaadmin.dto;

/**
 * Avance del grupo en una partición (lo mismo que muestra kafka-consumer-groups --describe).
 *
 * @param currentOffset último offset confirmado por el grupo (null si nunca confirmó en esta partición)
 * @param logEndOffset  offset del próximo mensaje que se escribirá en la partición
 * @param lag           mensajes pendientes = logEndOffset − currentOffset (null si no hay currentOffset)
 * @param consumerId    consumidor que la tiene asignada (null si el grupo no tiene miembros)
 */
public record OffsetParticionResponse(
        String topico,
        int particion,
        Long currentOffset,
        long logEndOffset,
        Long lag,
        String consumerId) {
}
