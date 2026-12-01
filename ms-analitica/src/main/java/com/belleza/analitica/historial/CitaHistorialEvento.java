package com.belleza.analitica.historial;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Copia del DTO que publica ms-reservas en el tópico salon.citas.historial (guía 3.2.2).
 * Cada microservicio tiene su propia copia: no comparten código, solo el formato JSON.
 *
 * Validación JSR-380 (guía 3.3.3): es la primera línea de defensa. Un mensaje que no cumple
 * estas reglas nunca va a funcionar, así que NO se reintenta: va directo a la DLT.
 */
@Data               // getters, setters, toString, equals y hashCode
@AllArgsConstructor // constructor con todos los campos
@NoArgsConstructor  // constructor vacío (lo necesita Jackson para leer el JSON)
public class CitaHistorialEvento {

    @NotBlank           // sin eventoId no se puede saber si el mensaje ya se procesó (idempotencia)
    private String eventoId;        // ID único del mensaje (UUID que genera ms-reservas al publicar)
    @NotNull
    private Long citaId;            // id de la cita (también es la key del mensaje)
    @NotBlank
    private String tipo;            // CREADA, APROBADA, RECHAZADA o CANCELADA (texto: si ms-reservas agrega un tipo nuevo, no se rompe)
    private String clienta;         // clienteId: el "sub" del token de Cognito (no es el email)
    private String especialista;    // nombre de la especialista
    private String servicio;        // nombre del servicio
    private Instant fechaHora;      // fecha y hora de la cita
    @NotNull
    private Long timestamp;         // cuándo se publicó (System.currentTimeMillis())
}
