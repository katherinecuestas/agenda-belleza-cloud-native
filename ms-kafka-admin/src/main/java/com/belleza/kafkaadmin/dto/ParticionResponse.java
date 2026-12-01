package com.belleza.kafkaadmin.dto;

import java.util.List;

/**
 * Una partición de un tópico (lo mismo que muestra kafka-topics --describe).
 *
 * @param lider    id del broker líder (null si la partición no tiene líder)
 * @param replicas ids de los brokers que tienen una copia
 * @param isr      In-Sync Replicas: réplicas al día con el líder
 */
public record ParticionResponse(int particion, Integer lider, List<Integer> replicas, List<Integer> isr) {
}
