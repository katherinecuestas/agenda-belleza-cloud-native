package com.belleza.kafkaadmin.service;

import com.belleza.kafkaadmin.config.AdminProperties;
import com.belleza.kafkaadmin.dto.*;
import com.belleza.kafkaadmin.exception.BrokerNoDisponibleException;
import com.belleza.kafkaadmin.exception.ConflictoException;
import com.belleza.kafkaadmin.exception.ErrorBrokerException;
import com.belleza.kafkaadmin.exception.RecursoNoEncontradoException;
import com.belleza.kafkaadmin.exception.SolicitudInvalidaException;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.GroupState;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

/**
 * Servicio que administra Kafka con el Admin (AdminClient) de Kafka
 *
 * Crea, consulta, modifica y borra tópicos, y muestra los consumer groups con su LAG.
 * Si Kafka responde con error, lo convierte en un error claro:
 * - Kafka apagado (timeout) -> 503
 * - no existe -> 404
 * - ya existe o protegido -> 409
 * - Kafka no la puede cumplir (bajar particiones, RF > brokers, config inválida) -> 400
 * - otro rechazo de Kafka -> 502
 */
@Service
public class KafkaAdminService {

    // Protocolo de los consumer groups "clásicos" (los de @KafkaListener y los de Kafka Streams)
    private static final String PROTOCOLO_CONSUMER = "consumer";

    private final Admin admin;
    private final AdminProperties propiedades;

    /** @Lazy: el Admin se crea recién en la primera operación (ver KafkaConfig). */
    public KafkaAdminService(@Lazy Admin admin, AdminProperties propiedades) {
        this.admin = admin;
        this.propiedades = propiedades;
    }

    // ───────────── Tópicos ─────────────

    /**
     * Crea un tópico con sus particiones, factor de réplica y configs.
     * Equivale a: kafka-topics --create --topic X --partitions N --replication-factor R --config k=v
     * En Kafka UI: Topics → Add a Topic.
     */
    public TopicoCreadoResponse crearTopico(CrearTopicoRequest req) {
        NewTopic nuevo = new NewTopic(req.nombre(), req.particiones(), req.replicas().shortValue())
                .configs(req.configs());
        ejecutar("crear el tópico '" + req.nombre() + "'", () -> admin.createTopics(List.of(nuevo)).all().get());
        return new TopicoCreadoResponse(req.nombre(), req.particiones(), req.replicas(), new TreeMap<>(req.configs()));
    }

    /**
     * Lista los tópicos, sin los internos ("__consumer_offsets", etc.).
     * Equivale a: kafka-topics --list (que tampoco muestra los internos por defecto)
     * En Kafka UI: Topics (con "Show Internal Topics" apagado).
     */
    public List<TopicoResumenResponse> listarTopicos() {
        Set<String> nombres = ejecutar("listar los tópicos",
                () -> admin.listTopics(new ListTopicsOptions().listInternal(false)).names().get());
        List<String> visibles = nombres.stream().filter(n -> !n.startsWith("__")).sorted().toList();
        if (visibles.isEmpty()) {
            return List.of();
        }
        Map<String, TopicDescription> descripciones = ejecutar("describir los tópicos",
                () -> admin.describeTopics(visibles).allTopicNames().get());
        return visibles.stream()
                .filter(descripciones::containsKey)
                .map(n -> new TopicoResumenResponse(n, descripciones.get(n).partitions().size(),
                        factorReplica(descripciones.get(n))))
                .toList();
    }

    /**
     * Detalle de un tópico: por partición, líder, réplicas e ISR; y sus configs propias.
     * Equivale a: kafka-topics --describe --topic X  +  kafka-configs --describe --entity-type topics --entity-name X
     * En Kafka UI: Topics → X → Overview y Settings.
     */
    public TopicoDetalleResponse detalleTopico(String nombre) {
        TopicDescription descripcion = describir(nombre);
        ConfigResource recurso = new ConfigResource(ConfigResource.Type.TOPIC, nombre);
        Config config = ejecutar("leer las configs del tópico '" + nombre + "'",
                () -> admin.describeConfigs(List.of(recurso)).all().get().get(recurso));

        // Solo las configs propias del tópico (DYNAMIC_TOPIC_CONFIG), como el "Configs:" de kafka-topics --describe
        Map<String, String> propias = new TreeMap<>();
        if (config != null) {
            config.entries().stream()
                    .filter(e -> e.source() == ConfigEntry.ConfigSource.DYNAMIC_TOPIC_CONFIG)
                    .forEach(e -> propias.put(e.name(), e.value()));
        }

        List<ParticionResponse> particiones = descripcion.partitions().stream()
                .map(p -> new ParticionResponse(p.partition(),
                        p.leader() == null ? null : p.leader().id(),
                        ids(p.replicas()), ids(p.isr())))
                .toList();
        return new TopicoDetalleResponse(nombre, descripcion.isInternal(), particiones.size(),
                factorReplica(descripcion), particiones, propias);
    }

    /**
     * Modifica las configs de un tópico: cambia solo las que vienen (incrementalAlterConfigs, operación SET).
     * Equivale a: kafka-configs --alter --entity-type topics --entity-name X --add-config k=v
     * En Kafka UI: Topics → X → Edit settings.
     */
    public TopicoDetalleResponse modificarConfigs(String nombre, Map<String, String> configs) {
        describir(nombre); // 404 si no existe
        ConfigResource recurso = new ConfigResource(ConfigResource.Type.TOPIC, nombre);
        List<AlterConfigOp> cambios = configs.entrySet().stream()
                .map(e -> new AlterConfigOp(new ConfigEntry(e.getKey(), e.getValue()), AlterConfigOp.OpType.SET))
                .toList();
        ejecutar("modificar las configs del tópico '" + nombre + "'",
                () -> admin.incrementalAlterConfigs(Map.of(recurso, cambios)).all().get());
        return detalleTopico(nombre);
    }

    /**
     * Aumenta las particiones de un tópico hasta "total".
     * Equivale a: kafka-topics --alter --topic X --partitions N
     * En Kafka UI: Topics → X → Edit settings → Number of partitions.
     *
     * En Kafka las particiones solo se pueden aumentar: bajar obligaría a borrar mensajes.
     * Ojo: al agregar particiones cambia hash(key) % particiones, así que una misma key puede
     * empezar a caer en otra partición (se pierde el orden por key respecto de los mensajes viejos).
     */
    public ParticionesResponse aumentarParticiones(String nombre, int total) {
        int actuales = describir(nombre).partitions().size();
        if (total <= actuales) {
            throw new SolicitudInvalidaException("El tópico '" + nombre + "' tiene " + actuales
                    + " particiones y pediste " + total + ": en Kafka las particiones solo se pueden aumentar");
        }
        ejecutar("aumentar las particiones del tópico '" + nombre + "'",
                () -> admin.createPartitions(Map.of(nombre, NewPartitions.increaseTo(total))).all().get());
        return new ParticionesResponse(nombre, actuales, total);
    }

    /**
     * Borra un tópico (no los internos de Kafka ni los protegidos del salón).
     * Equivale a: kafka-topics --delete --topic X
     * En Kafka UI: Topics → X → Remove topic.
     */
    public void eliminarTopico(String nombre) {
        exigirNoProtegido(nombre);
        ejecutar("borrar el tópico '" + nombre + "'", () -> admin.deleteTopics(List.of(nombre)).all().get());
    }

    // ───────────── Consumer groups ─────────────

    /**
     * Lista los consumer groups con su estado y cantidad de miembros.
     * Equivale a: kafka-consumer-groups --list  (+ --describe --state para el estado)
     * En Kafka UI: Consumers.
     */
    public List<GrupoResumenResponse> listarGrupos() {
        Collection<GroupListing> grupos = ejecutar("listar los consumer groups", () -> admin.listGroups().all().get());
        List<String> ids = grupos.stream()
                .filter(g -> g.protocol() == null || g.protocol().isEmpty() || PROTOCOLO_CONSUMER.equals(g.protocol()))
                .map(GroupListing::groupId)
                .sorted()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<String, ConsumerGroupDescription> descripciones = ejecutar("describir los consumer groups",
                () -> admin.describeConsumerGroups(ids).all().get());
        return ids.stream()
                .filter(descripciones::containsKey)
                .map(id -> new GrupoResumenResponse(id, estado(descripciones.get(id)),
                        descripciones.get(id).members().size()))
                .toList();
    }

    /**
     * Detalle de un consumer group: miembros y, por partición, CURRENT-OFFSET, LOG-END-OFFSET y LAG.
     * Equivale a: kafka-consumer-groups --describe --group X  (+ --members)
     * En Kafka UI: Consumers → X.
     */
    public GrupoDetalleResponse detalleGrupo(String id) {
        ConsumerGroupDescription grupo = ejecutar("describir el consumer group '" + id + "'",
                () -> admin.describeConsumerGroups(List.of(id)).all().get().get(id));
        Map<TopicPartition, OffsetAndMetadata> confirmados = ejecutar("leer los offsets del grupo '" + id + "'",
                () -> admin.listConsumerGroupOffsets(id).partitionsToOffsetAndMetadata().get());
        Map<TopicPartition, OffsetAndMetadata> conOffset = new HashMap<>();
        confirmados.forEach((tp, om) -> {
            if (om != null) {
                conOffset.put(tp, om);
            }
        });

        // Un grupo que Kafka no conoce aparece como DEAD, sin miembros ni offsets
        if (grupo == null || (grupo.groupState() == GroupState.DEAD && grupo.members().isEmpty() && conOffset.isEmpty())) {
            throw new RecursoNoEncontradoException("El consumer group '" + id + "' no existe");
        }

        // Qué consumidor tiene cada partición
        Map<TopicPartition, String> asignadas = new HashMap<>();
        grupo.members().forEach(m -> m.assignment().topicPartitions()
                .forEach(tp -> asignadas.put(tp, m.consumerId())));

        // Particiones a mostrar: las que tienen offset confirmado y las asignadas
        Set<TopicPartition> particiones = new HashSet<>(conOffset.keySet());
        particiones.addAll(asignadas.keySet());

        // LOG-END-OFFSET de cada partición (OffsetSpec.latest = offset del próximo mensaje)
        Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> finales = particiones.isEmpty()
                ? Map.of()
                : ejecutar("leer el final de las particiones del grupo '" + id + "'",
                        () -> admin.listOffsets(particiones.stream()
                                .collect(Collectors.toMap(tp -> tp, tp -> OffsetSpec.latest()))).all().get());

        List<OffsetParticionResponse> offsets = particiones.stream()
                .sorted(Comparator.comparing(TopicPartition::topic).thenComparingInt(TopicPartition::partition))
                .map(tp -> {
                    Long actual = conOffset.containsKey(tp) ? conOffset.get(tp).offset() : null;
                    long fin = finales.containsKey(tp) ? finales.get(tp).offset() : 0L;
                    return new OffsetParticionResponse(tp.topic(), tp.partition(), actual, fin,
                            calcularLag(actual, fin), asignadas.get(tp));
                })
                .toList();
        long lagTotal = offsets.stream().map(OffsetParticionResponse::lag).filter(Objects::nonNull)
                .mapToLong(Long::longValue).sum();

        List<MiembroResponse> miembros = grupo.members().stream()
                .map(m -> new MiembroResponse(m.consumerId(), m.clientId(), m.host(),
                        m.assignment().topicPartitions().stream()
                                .sorted(Comparator.comparing(TopicPartition::topic)
                                        .thenComparingInt(TopicPartition::partition))
                                .map(TopicPartition::toString)
                                .toList()))
                .toList();
        return new GrupoDetalleResponse(id, estado(grupo), miembros, offsets, lagTotal);
    }

    /**
     * LAG = LogEndOffset − CurrentOffset (guía 3.3.1): cuántos mensajes le faltan al grupo por procesar
     * en esa partición. Si el grupo nunca confirmó un offset ahí, no hay LAG que calcular (kafka-consumer-groups muestra "-").
     */
    static Long calcularLag(Long currentOffset, long logEndOffset) {
        return currentOffset == null ? null : Math.max(0L, logEndOffset - currentOffset);
    }

    // ───────────── Auxiliares ─────────────

    /** Describe un tópico (404 si no existe). */
    private TopicDescription describir(String nombre) {
        Map<String, TopicDescription> resultado = ejecutar("describir el tópico '" + nombre + "'",
                () -> admin.describeTopics(List.of(nombre)).allTopicNames().get());
        TopicDescription descripcion = resultado.get(nombre);
        if (descripcion == null) {
            throw new RecursoNoEncontradoException("El tópico '" + nombre + "' no existe");
        }
        return descripcion;
    }

    /**
     * Impide borrar los tópicos internos y los que usa el sistema de reservas
     * (mismo criterio de "recurso protegido" que ms-rabbit-admin).
     */
    private void exigirNoProtegido(String nombre) {
        if (esInterno(nombre)) {
            throw new ConflictoException("'" + nombre + "' es un tópico interno de Kafka o de Kafka Streams: "
                    + "no se puede borrar desde esta API");
        }
        if (propiedades.esProtegido(nombre)) {
            throw new ConflictoException("'" + nombre + "' es un tópico protegido del sistema de reservas: "
                    + "no se puede borrar desde esta API");
        }
    }

    /**
     * Internos: los de Kafka ("__consumer_offsets", "__transaction_state") y los que crea Kafka Streams
     * para sus stores y repartos ("<app-id>-...-changelog", "<app-id>-...-repartition").
     */
    static boolean esInterno(String nombre) {
        return nombre.startsWith("__") || nombre.endsWith("-changelog") || nombre.endsWith("-repartition");
    }

    private static int factorReplica(TopicDescription d) {
        return d.partitions().isEmpty() ? 0 : d.partitions().getFirst().replicas().size();
    }

    private static List<Integer> ids(List<Node> nodos) {
        return nodos.stream().map(Node::id).sorted().toList();
    }

    private static String estado(ConsumerGroupDescription grupo) {
        return grupo.groupState() == null ? "UNKNOWN" : grupo.groupState().name();
    }

    /** Una llamada al Admin: todas devuelven un KafkaFuture y se espera su resultado con get(). */
    @FunctionalInterface
    private interface LlamadaKafka<T> {
        T ejecutar() throws InterruptedException, ExecutionException;
    }

    /** Ejecuta una operación en Kafka y convierte sus errores en errores claros */
    private <T> T ejecutar(String accion, LlamadaKafka<T> operacion) {
        try {
            return operacion.ejecutar();
        } catch (ExecutionException e) {
            throw traducir(accion, e.getCause() != null ? e.getCause() : e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BrokerNoDisponibleException("Se interrumpió la espera a Kafka: no se pudo " + accion, e);
        } catch (KafkaException e) {
            throw traducir(accion, e);
        }
    }

    private static RuntimeException traducir(String accion, Throwable causa) {
        String detalle = causa.getMessage();
        if (causa instanceof UnknownTopicOrPartitionException) {
            return new RecursoNoEncontradoException("No se pudo " + accion + ": el tópico no existe");
        }
        if (causa instanceof GroupIdNotFoundException) {
            return new RecursoNoEncontradoException("No se pudo " + accion + ": el consumer group no existe");
        }
        if (causa instanceof TopicExistsException) {
            return new ConflictoException("No se pudo " + accion + ": ya existe");
        }
        if (causa instanceof InvalidPartitionsException || causa instanceof InvalidReplicationFactorException
                || causa instanceof InvalidConfigurationException || causa instanceof InvalidTopicException
                || causa instanceof PolicyViolationException || causa instanceof InvalidRequestException) {
            return new SolicitudInvalidaException("Kafka no pudo " + accion + ": " + detalle);
        }
        if (causa instanceof TimeoutException || causa instanceof DisconnectException) {
            return new BrokerNoDisponibleException("Kafka no está disponible: no se pudo " + accion, causa);
        }
        return new ErrorBrokerException("Kafka rechazó la operación (no se pudo " + accion + "): " + detalle,
                causa instanceof Exception ex ? ex : null);
    }
}
