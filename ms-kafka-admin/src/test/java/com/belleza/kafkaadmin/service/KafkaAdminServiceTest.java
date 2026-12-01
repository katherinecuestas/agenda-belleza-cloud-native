package com.belleza.kafkaadmin.service;

import com.belleza.kafkaadmin.config.AdminProperties;
import com.belleza.kafkaadmin.dto.CrearTopicoRequest;
import com.belleza.kafkaadmin.dto.GrupoDetalleResponse;
import com.belleza.kafkaadmin.dto.OffsetParticionResponse;
import com.belleza.kafkaadmin.dto.TopicoCreadoResponse;
import com.belleza.kafkaadmin.exception.ConflictoException;
import com.belleza.kafkaadmin.exception.RecursoNoEncontradoException;
import com.belleza.kafkaadmin.exception.SolicitudInvalidaException;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.GroupState;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Tests unitarios de KafkaAdminService con el Admin de Kafka mockeado: no necesitan brokers.
 * Cada método del Admin devuelve un "resultado" (CreateTopicsResult, ...) con un KafkaFuture adentro;
 * aquí se devuelven futures ya completados (KafkaFuture.completedFuture) o fallidos.
 */
@ExtendWith(MockitoExtension.class)
class KafkaAdminServiceTest {

    private static final Node BROKER_1 = new Node(1, "kafka-1", 29092);
    private static final Node BROKER_2 = new Node(2, "kafka-2", 29092);
    private static final Node BROKER_3 = new Node(3, "kafka-3", 29092);

    @Mock
    private Admin admin;

    private KafkaAdminService servicio;

    @BeforeEach
    void crearServicio() {
        servicio = new KafkaAdminService(admin, new AdminProperties(List.of("salon.citas.historial")));
    }

    // ───────────── Crear ─────────────

    @Test
    void crearTopico_enviaNombreParticionesReplicaYConfigsAKafka() {
        CreateTopicsResult resultado = mock(CreateTopicsResult.class);
        when(resultado.all()).thenReturn(KafkaFuture.completedFuture(null));
        when(admin.createTopics(anyCollection())).thenReturn(resultado);

        TopicoCreadoResponse creado = servicio.crearTopico(new CrearTopicoRequest(
                "salon.prueba", 3, 3, Map.of("retention.ms", "3600000")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<NewTopic>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(admin).createTopics(captor.capture());
        NewTopic enviado = captor.getValue().iterator().next();
        assertEquals("salon.prueba", enviado.name());
        assertEquals(3, enviado.numPartitions());
        assertEquals((short) 3, enviado.replicationFactor());
        assertEquals("3600000", enviado.configs().get("retention.ms"));
        assertEquals(3, creado.particiones());
    }

    // ───────────── Particiones ─────────────

    @Test
    void aumentarParticiones_conTotalMenorOIgual_da400SinLlamarAKafka() {
        describirTopico("salon.prueba", 3);

        SolicitudInvalidaException error = assertThrows(SolicitudInvalidaException.class,
                () -> servicio.aumentarParticiones("salon.prueba", 2));

        assertTrue(error.getMessage().contains("en Kafka las particiones solo se pueden aumentar"));
        verify(admin, never()).createPartitions(anyMap());
    }

    @Test
    void aumentarParticiones_conTotalMayor_pideIncreaseToAKafka() {
        describirTopico("salon.prueba", 3);
        CreatePartitionsResult resultado = mock(CreatePartitionsResult.class);
        when(resultado.all()).thenReturn(KafkaFuture.completedFuture(null));
        when(admin.createPartitions(anyMap())).thenReturn(resultado);

        var respuesta = servicio.aumentarParticiones("salon.prueba", 5);

        assertEquals(3, respuesta.antes());
        assertEquals(5, respuesta.ahora());
        verify(admin).createPartitions(argThat(m -> m.get("salon.prueba").totalCount() == 5));
    }

    @Test
    void detalleTopico_queNoExiste_da404() {
        DescribeTopicsResult resultado = mock(DescribeTopicsResult.class);
        KafkaFutureImpl<Map<String, TopicDescription>> fallido = new KafkaFutureImpl<>();
        fallido.completeExceptionally(new UnknownTopicOrPartitionException("no existe"));
        when(resultado.allTopicNames()).thenReturn(fallido);
        when(admin.describeTopics(anyCollection())).thenReturn(resultado);

        assertThrows(RecursoNoEncontradoException.class, () -> servicio.detalleTopico("no.existe"));
    }

    // ───────────── Borrar protegidos ─────────────

    @Test
    void eliminarTopico_internoDeKafka_da409SinBorrar() {
        ConflictoException error = assertThrows(ConflictoException.class,
                () -> servicio.eliminarTopico("__consumer_offsets"));

        assertTrue(error.getMessage().contains("tópico interno"));
        verify(admin, never()).deleteTopics(anyCollection());
    }

    @Test
    void eliminarTopico_deKafkaStreams_da409() {
        assertThrows(ConflictoException.class,
                () -> servicio.eliminarTopico("salon-pipeline-app-KSTREAM-AGGREGATE-STATE-STORE-0000000001-changelog"));
        assertThrows(ConflictoException.class,
                () -> servicio.eliminarTopico("salon-pipeline-app-KSTREAM-KEY-SELECT-0000000002-repartition"));
        verify(admin, never()).deleteTopics(anyCollection());
    }

    @Test
    void eliminarTopico_protegidoDelSalon_da409() {
        ConflictoException error = assertThrows(ConflictoException.class,
                () -> servicio.eliminarTopico("salon.citas.historial"));

        assertTrue(error.getMessage().contains("protegido del sistema de reservas"));
        verify(admin, never()).deleteTopics(anyCollection());
    }

    // ───────────── LAG ─────────────

    @Test
    void calcularLag_esLogEndMenosCurrent() {
        assertEquals(60L, KafkaAdminService.calcularLag(40L, 100L));
        assertEquals(0L, KafkaAdminService.calcularLag(100L, 100L));
        assertNull(KafkaAdminService.calcularLag(null, 100L)); // sin offset confirmado no hay LAG ("-")
    }

    @Test
    void detalleGrupo_calculaElLagPorParticionYElTotal() {
        TopicPartition p0 = new TopicPartition("salon.citas.historial", 0);
        TopicPartition p1 = new TopicPartition("salon.citas.historial", 1);
        TopicPartition p2 = new TopicPartition("salon.citas.historial", 2);

        // Grupo con 1 miembro que tiene asignadas las 3 particiones
        MemberDescription miembro = mock(MemberDescription.class);
        when(miembro.consumerId()).thenReturn("consumer-analitica-1");
        when(miembro.assignment()).thenReturn(new MemberAssignment(Set.of(p0, p1, p2)));
        ConsumerGroupDescription grupo = mock(ConsumerGroupDescription.class);
        when(grupo.groupState()).thenReturn(GroupState.STABLE);
        when(grupo.members()).thenReturn(List.of(miembro));
        DescribeConsumerGroupsResult descripcion = mock(DescribeConsumerGroupsResult.class);
        when(descripcion.all()).thenReturn(KafkaFuture.completedFuture(Map.of("analitica", grupo)));
        when(admin.describeConsumerGroups(anyCollection())).thenReturn(descripcion);

        // CURRENT-OFFSET: p0 en 40, p1 en 100; p2 nunca confirmó
        ListConsumerGroupOffsetsResult confirmados = mock(ListConsumerGroupOffsetsResult.class);
        when(confirmados.partitionsToOffsetAndMetadata()).thenReturn(KafkaFuture.completedFuture(
                Map.of(p0, new OffsetAndMetadata(40), p1, new OffsetAndMetadata(100))));
        when(admin.listConsumerGroupOffsets("analitica")).thenReturn(confirmados);

        // LOG-END-OFFSET: 100 en p0 y p1, 7 en p2
        ListOffsetsResult finales = mock(ListOffsetsResult.class);
        when(finales.all()).thenReturn(KafkaFuture.completedFuture(Map.of(
                p0, fin(100), p1, fin(100), p2, fin(7))));
        when(admin.listOffsets(anyMap())).thenReturn(finales);

        GrupoDetalleResponse detalle = servicio.detalleGrupo("analitica");

        assertEquals("STABLE", detalle.estado());
        List<OffsetParticionResponse> offsets = detalle.offsets();
        assertEquals(3, offsets.size());
        assertEquals(60L, offsets.get(0).lag());   // 100 - 40
        assertEquals(0L, offsets.get(1).lag());    // 100 - 100
        assertNull(offsets.get(2).lag());          // sin offset confirmado
        assertEquals(60L, detalle.lagTotal());
        assertEquals("consumer-analitica-1", offsets.get(0).consumerId());
    }

    @Test
    void detalleGrupo_queKafkaNoConoce_da404() {
        ConsumerGroupDescription grupo = mock(ConsumerGroupDescription.class);
        when(grupo.groupState()).thenReturn(GroupState.DEAD);
        when(grupo.members()).thenReturn(List.of());
        DescribeConsumerGroupsResult descripcion = mock(DescribeConsumerGroupsResult.class);
        when(descripcion.all()).thenReturn(KafkaFuture.completedFuture(Map.of("no-existe", grupo)));
        when(admin.describeConsumerGroups(anyCollection())).thenReturn(descripcion);
        ListConsumerGroupOffsetsResult confirmados = mock(ListConsumerGroupOffsetsResult.class);
        when(confirmados.partitionsToOffsetAndMetadata()).thenReturn(KafkaFuture.completedFuture(Map.of()));
        when(admin.listConsumerGroupOffsets("no-existe")).thenReturn(confirmados);

        assertThrows(RecursoNoEncontradoException.class, () -> servicio.detalleGrupo("no-existe"));
    }

    // ───────────── Auxiliares ─────────────

    /** El Admin describe un tópico con N particiones, cada una con réplicas en los 3 brokers. */
    private void describirTopico(String nombre, int particiones) {
        List<TopicPartitionInfo> infos = new ArrayList<>();
        for (int i = 0; i < particiones; i++) {
            infos.add(new TopicPartitionInfo(i, BROKER_1, List.of(BROKER_1, BROKER_2, BROKER_3),
                    List.of(BROKER_1, BROKER_2, BROKER_3)));
        }
        DescribeTopicsResult resultado = mock(DescribeTopicsResult.class);
        when(resultado.allTopicNames()).thenReturn(KafkaFuture.completedFuture(
                Map.of(nombre, new TopicDescription(nombre, false, infos))));
        when(admin.describeTopics(anyCollection())).thenReturn(resultado);
    }

    private static ListOffsetsResult.ListOffsetsResultInfo fin(long offset) {
        return new ListOffsetsResult.ListOffsetsResultInfo(offset, -1L, Optional.empty());
    }
}
