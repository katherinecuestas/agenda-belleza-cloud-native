package com.belleza.analitica.historial;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Copia del DTO que publica ms-reservas en el tópico salon.citas.historial (guía 3.2.2).
 * Cada microservicio tiene su propia copia: no comparten código, solo el formato JSON.
 */
@Data               // getters, setters, toString, equals y hashCode
@AllArgsConstructor // constructor con todos los campos
@NoArgsConstructor  // constructor vacío (lo necesita Jackson para leer el JSON)
public class CitaHistorialEvento {

    private Long citaId;            // id de la cita (también es la key del mensaje)
    private String tipo;            // CREADA, APROBADA, RECHAZADA o CANCELADA (texto: si ms-reservas agrega un tipo nuevo, no se rompe)
    private String clienta;         // clienteId: el "sub" del token de Cognito (no es el email)
    private String especialista;    // nombre de la especialista
    private String servicio;        // nombre del servicio
    private Instant fechaHora;      // fecha y hora de la cita
    private Long timestamp;         // cuándo se publicó (System.currentTimeMillis())
}
