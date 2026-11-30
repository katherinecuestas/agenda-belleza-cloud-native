package com.belleza.reservas;

import com.belleza.reservas.mensajeria.CitaHistorialEvento;
import com.belleza.reservas.model.Especialista;
import com.belleza.reservas.model.Servicio;
import com.belleza.reservas.repository.EspecialistaRepository;
import com.belleza.reservas.repository.ServicioRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prueba MANUAL del productor Kafka con los brokers reales (kafka/docker-compose.yml).
 * - Base de datos: H2 (perfil "test"), no necesita PostgreSQL
 * - Token: jwt() de spring-security-test, no necesita Cognito
 * - Kafka: REAL, en localhost:9092,9093,9094 (los 3 brokers deben estar arriba)
 *
 * Termina en "IT", así que "./mvnw test" NO lo ejecuta. Se corre a mano:
 *   .\mvnw.cmd test "-Dtest=KafkaHistorialManualIT" "-Dsurefire.failIfNoSpecifiedTests=false"
 * Después se ven los mensajes en Kafka UI (http://localhost:8090), tópico salon.citas.historial.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
// SIN @Transactional: el test debe hacer commit de verdad, si no afterCommit nunca envía a Kafka
class KafkaHistorialManualIT {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ServicioRepository servicioRepository;
    @Autowired
    private EspecialistaRepository especialistaRepository;
    @Autowired
    private KafkaTemplate<String, CitaHistorialEvento> kafkaTemplate;

    @Test
    void creaYApruebaUnaCitaYPublicaElHistorialEnKafka() throws Exception {
        // 1. Catálogo mínimo: un servicio y una especialista activos (H2 parte vacía)
        Servicio servicio = new Servicio();
        servicio.setNombre("Manicure prueba Kafka");
        servicio.setDuracionMinutos(60);
        servicio.setPrecio(new BigDecimal("15000"));
        servicio = servicioRepository.save(servicio);

        Especialista especialista = new Especialista();
        especialista.setNombre("Camila prueba Kafka");
        especialista.setEmail("camila.kafka@prueba.local");
        especialista = especialistaRepository.save(especialista);

        // 2. La clienta crea la cita (POST /v1/citas) -> Kafka recibe CREADA
        Instant manana = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        String body = """
                {"servicioId": %d, "especialistaId": %d, "inicio": "%s", "notasCliente": "prueba Kafka"}
                """.formatted(servicio.getId(), especialista.getId(), manana);

        String respuesta = mockMvc.perform(post("/v1/citas")
                        .with(jwt().jwt(j -> j.subject("clienta-prueba-kafka"))) // token simulado de clienta
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Integer citaId = JsonPath.read(respuesta, "$.id");

        // 3. La aprobadora la aprueba (PATCH /v1/aprobaciones/{id}) -> Kafka recibe APROBADA
        mockMvc.perform(patch("/v1/aprobaciones/" + citaId)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_APROBADORES"))) // token simulado de aprobadora
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aprobar\": true, \"comentario\": \"aprobada en prueba Kafka\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("APROBADA"));

        // 4. El envío a Kafka es asíncrono: flush() espera a que los 2 mensajes lleguen a los brokers
        kafkaTemplate.flush();
    }
}
