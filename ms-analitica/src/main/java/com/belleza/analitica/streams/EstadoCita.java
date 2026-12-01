package com.belleza.analitica.streams;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Estado actual de una cita: lo que el pipeline de Kafka Streams escribe en
 * el tópico salon.citas.estado-actual (compact: queda solo el último por cita) (guía 3.2.2).
 */
@Data               // getters, setters, toString, equals y hashCode
@AllArgsConstructor // constructor con todos los campos
@NoArgsConstructor  // constructor vacío (lo necesita Jackson para leer el JSON)
public class EstadoCita {

    private Long citaId;        // id de la cita (también es la key del mensaje)
    private String estado;      // CREADA, APROBADA, RECHAZADA o CANCELADA (el tipo del último evento)
    private Long actualizadoEn; // timestamp del evento que produjo este estado
}
