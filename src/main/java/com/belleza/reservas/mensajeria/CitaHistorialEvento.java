package com.belleza.reservas.mensajeria;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO del evento que viaja a Kafka (tópico salon.citas.historial), como JSON (guía 3.2.2).
 * Es una "foto" de la cita cada vez que cambia su estado. Sin contraseñas ni datos sensibles.
 */
@Data               // getters, setters, toString, equals y hashCode
@AllArgsConstructor // constructor con todos los campos
@NoArgsConstructor  // constructor vacío (lo necesita Jackson para leer el JSON)
public class CitaHistorialEvento {

    private UUID eventoId;          // ID único del mensaje: el consumidor lo usa para no procesarlo 2 veces (guía 3.3.3)
    private Long citaId;           // id de la cita (también es la key del mensaje)
    private TipoEventoCita tipo;    // CREADA, APROBADA, RECHAZADA o CANCELADA
    private String clienta;         // clienteId: el "sub" del token de Cognito (no es el email)
    private String especialista;    // nombre de la especialista
    private String servicio;        // nombre del servicio
    private Instant fechaHora;      // fecha y hora de la cita (Cita.inicio)
    private Long timestamp;         // cuándo se publicó: System.currentTimeMillis() (guía 3.2.2)
}
