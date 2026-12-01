package com.belleza.kafkaadmin.controller;

import com.belleza.kafkaadmin.dto.CrearTopicoRequest;
import com.belleza.kafkaadmin.dto.TopicoCreadoResponse;
import com.belleza.kafkaadmin.exception.BrokerNoDisponibleException;
import com.belleza.kafkaadmin.exception.ConflictoException;
import com.belleza.kafkaadmin.exception.RecursoNoEncontradoException;
import com.belleza.kafkaadmin.exception.SolicitudInvalidaException;
import com.belleza.kafkaadmin.service.KafkaAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Casos exitosos y de error de AdminController con KafkaAdminService mockeado:
 * pasa por la seguridad real (JWT con rol APROBADORES), @Valid y ManejadorErrores,
 * pero no toca Kafka.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KafkaAdminService servicio;

    private static JwtRequestPostProcessor aprobadora() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_APROBADORES"));
    }

    // ───────────── Éxito ─────────────

    @Test
    void crearTopico_conDatosValidos_responde201() throws Exception {
        when(servicio.crearTopico(any(CrearTopicoRequest.class))).thenReturn(
                new TopicoCreadoResponse("salon.prueba", 3, 3, Map.of("retention.ms", "3600000")));

        mvc.perform(post("/v1/admin/topics").with(aprobadora())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"salon.prueba\",\"particiones\":3,\"replicas\":3,"
                                + "\"configs\":{\"retention.ms\":\"3600000\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nombre").value("salon.prueba"))
                .andExpect(jsonPath("$.configs['retention.ms']").value("3600000"));
    }

    @Test
    void eliminarTopico_responde204() throws Exception {
        mvc.perform(delete("/v1/admin/topics/salon.prueba").with(aprobadora()))
                .andExpect(status().isNoContent());
        verify(servicio).eliminarTopico("salon.prueba");
    }

    // ───────────── Validación (400) ─────────────

    @Test
    void crearTopico_conNombreInternoYParticionesCero_responde400ConLosCampos() throws Exception {
        mvc.perform(post("/v1/admin/topics").with(aprobadora())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"__mio\",\"particiones\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Datos inválidos"))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("nombre")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("particiones")));
        verify(servicio, never()).crearTopico(any());
    }

    @Test
    void modificarConfigs_sinConfigs_responde400() throws Exception {
        mvc.perform(put("/v1/admin/topics/salon.prueba/config").with(aprobadora())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"configs\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("configs")));
    }

    @Test
    void aumentarParticiones_aMenos_responde400ConElMensaje() throws Exception {
        when(servicio.aumentarParticiones("salon.prueba", 2)).thenThrow(new SolicitudInvalidaException(
                "El tópico 'salon.prueba' tiene 5 particiones y pediste 2: en Kafka las particiones solo se pueden aumentar"));

        mvc.perform(put("/v1/admin/topics/salon.prueba/particiones").with(aprobadora())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"total\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("solo se pueden aumentar")));
    }

    @Test
    void nombreInvalidoEnLaUrl_responde400() throws Exception {
        mvc.perform(get("/v1/admin/topics/con espacio").with(aprobadora()))
                .andExpect(status().isBadRequest());
    }

    // ───────────── Errores de Kafka (404, 409, 503) ─────────────

    @Test
    void detalleTopico_queNoExiste_responde404() throws Exception {
        when(servicio.detalleTopico("no.existe"))
                .thenThrow(new RecursoNoEncontradoException("El tópico 'no.existe' no existe"));

        mvc.perform(get("/v1/admin/topics/no.existe").with(aprobadora()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("No existe"));
    }

    @Test
    void eliminarTopico_interno_responde409() throws Exception {
        doThrow(new ConflictoException("'__consumer_offsets' es un tópico interno de Kafka"))
                .when(servicio).eliminarTopico("__consumer_offsets");

        mvc.perform(delete("/v1/admin/topics/__consumer_offsets").with(aprobadora()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Conflicto"));
    }

    @Test
    void kafkaApagado_responde503() throws Exception {
        when(servicio.listarTopicos()).thenThrow(
                new BrokerNoDisponibleException("Kafka no está disponible: no se pudo listar los tópicos", null));

        mvc.perform(get("/v1/admin/topics").with(aprobadora()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Kafka no disponible"));
    }

    // ───────────── Seguridad ─────────────

    @Test
    void sinToken_responde401() throws Exception {
        mvc.perform(get("/v1/admin/topics")).andExpect(status().isUnauthorized());
    }

    @Test
    void conRolClientes_responde403() throws Exception {
        mvc.perform(get("/v1/admin/topics").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENTES"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void health_esPublico() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
