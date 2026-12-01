package com.belleza.kafkaadmin.controller;

import com.belleza.kafkaadmin.dto.*;
import com.belleza.kafkaadmin.service.KafkaAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST Controller para administrar Kafka
 *
 * Valida los datos (@Valid) y llama a KafkaAdminService.
 * Cada endpoint equivale a un comando de las herramientas de Kafka y a una acción de Kafka UI.
 */
@RestController
@RequestMapping("/v1/admin")
public class AdminController {

    private final KafkaAdminService servicio;

    public AdminController(KafkaAdminService servicio) {
        this.servicio = servicio;
    }

    // ───────────── Tópicos ─────────────

    /**
     * Crear un tópico (201).
     * kafka-topics --create --topic X --partitions N --replication-factor R --config k=v
     * Kafka UI: Topics → Add a Topic
     */
    @PostMapping("/topics")
    @ResponseStatus(HttpStatus.CREATED)
    public TopicoCreadoResponse crearTopico(@Valid @RequestBody CrearTopicoRequest req) {
        return servicio.crearTopico(req);
    }

    /**
     * Listar los tópicos, sin los internos (200).
     * kafka-topics --list
     * Kafka UI: Topics
     */
    @GetMapping("/topics")
    public List<TopicoResumenResponse> listarTopicos() {
        return servicio.listarTopicos();
    }

    /**
     * Ver un tópico: particiones (líder, réplicas, ISR) y configs (200, o 404 si no existe).
     * kafka-topics --describe --topic X  +  kafka-configs --describe --entity-type topics --entity-name X
     * Kafka UI: Topics → X → Overview / Settings
     */
    @GetMapping("/topics/{nombre}")
    public TopicoDetalleResponse detalleTopico(@PathVariable @NombreTopico String nombre) {
        return servicio.detalleTopico(nombre);
    }

    /**
     * Modificar configs de un tópico (200 con el detalle actualizado).
     * kafka-configs --alter --entity-type topics --entity-name X --add-config k=v
     * Kafka UI: Topics → X → Edit settings
     */
    @PutMapping("/topics/{nombre}/config")
    public TopicoDetalleResponse modificarConfigs(@PathVariable @NombreTopico String nombre,
            @Valid @RequestBody ConfigsRequest req) {
        return servicio.modificarConfigs(nombre, req.configs());
    }

    /**
     * Aumentar las particiones (200; 400 si total <= actual).
     * kafka-topics --alter --topic X --partitions N
     * Kafka UI: Topics → X → Edit settings → Number of partitions
     */
    @PutMapping("/topics/{nombre}/particiones")
    public ParticionesResponse aumentarParticiones(@PathVariable @NombreTopico String nombre,
            @Valid @RequestBody ParticionesRequest req) {
        return servicio.aumentarParticiones(nombre, req.total());
    }

    /**
     * Borrar un tópico (204; 409 si es interno o protegido).
     * kafka-topics --delete --topic X
     * Kafka UI: Topics → X → Remove topic
     */
    @DeleteMapping("/topics/{nombre}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminarTopico(@PathVariable @NombreTopico String nombre) {
        servicio.eliminarTopico(nombre);
    }

    // ───────────── Consumer groups ─────────────

    /**
     * Listar los consumer groups con su estado (200).
     * kafka-consumer-groups --list  (+ --describe --state)
     * Kafka UI: Consumers
     */
    @GetMapping("/groups")
    public List<GrupoResumenResponse> listarGrupos() {
        return servicio.listarGrupos();
    }

    /**
     * Ver un consumer group: miembros y, por partición, CURRENT-OFFSET, LOG-END-OFFSET y LAG (200, o 404).
     * kafka-consumer-groups --describe --group X  (+ --members)
     * Kafka UI: Consumers → X
     */
    @GetMapping("/groups/{id}")
    public GrupoDetalleResponse detalleGrupo(
            @PathVariable @NotBlank(message = "es obligatorio")
            @Size(max = 255, message = "no puede superar 255 caracteres") String id) {
        return servicio.detalleGrupo(id);
    }
}
