package com.belleza.analitica.streams;

import com.belleza.analitica.historial.CitaHistorialEvento;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.KStream;
import org.apache.kafka.streams.kstream.Produced;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaStreams;
import org.springframework.kafka.support.serializer.JacksonJsonSerde;

/**
 * Pipeline de Kafka Streams (guía 3.2.2):
 * salon.citas.historial (cada evento de la cita) -> salon.citas.estado-actual (último estado por cita)
 */
@Configuration
@EnableKafkaStreams // activa Kafka Streams: Spring crea el StreamsBuilder y arranca el pipeline
public class PipelineTopology {

    private static final Logger log = LoggerFactory.getLogger(PipelineTopology.class);

    @Bean
    public KStream<String, CitaHistorialEvento> pipelineEstadoActual(StreamsBuilder builder,
            @Value("${salon.kafka.topico.historial}") String topicoHistorial,
            @Value("${salon.kafka.topico.estado-actual}") String topicoEstadoActual) {

        // Serde de entrada: ignora el header __TypeId__ (trae la clase de ms-reservas, que aquí no existe)
        // y usa siempre el DTO propio de ms-analitica
        JacksonJsonSerde<CitaHistorialEvento> serdeHistorial =
                new JacksonJsonSerde<>(CitaHistorialEvento.class).ignoreTypeHeaders();
        // Serde de salida: no agrega el header __TypeId__ (quien lea estado-actual no depende de nuestras clases)
        JacksonJsonSerde<EstadoCita> serdeEstado =
                new JacksonJsonSerde<>(EstadoCita.class).noTypeInfo();

        // PASO 1: LEER (Source)
        KStream<String, CitaHistorialEvento> historial = builder.stream(topicoHistorial,
                Consumed.with(Serdes.String(), serdeHistorial));

        historial
                // PASO 2: PROCESAR
                // Descarta los eventos incompletos (sin datos no se puede calcular el estado)
                .filter((key, ev) -> {
                    boolean valido = ev != null && ev.getCitaId() != null && ev.getTipo() != null;
                    if (!valido) {
                        log.warn("[STREAMS] Descartado key={} evento={}", key, ev);
                    }
                    return valido;
                })
                // Convierte cada evento del historial en el estado actual de la cita
                .mapValues(ev -> new EstadoCita(ev.getCitaId(), ev.getTipo(), ev.getTimestamp()))
                // peek: solo mira lo que sale, no lo cambia
                .peek((key, estado) -> log.info("[STREAMS] key={} -> estado={} citaId={} actualizadoEn={}",
                        key, estado.getEstado(), estado.getCitaId(), estado.getActualizadoEn()))
                // PASO 3: ESCRIBIR (Sink)
                // La key NO cambia: sigue siendo el id de la cita. estado-actual es "compact" y guarda
                // solo el último mensaje de cada key, así queda una "fila" por cita con su estado más reciente
                .to(topicoEstadoActual, Produced.with(Serdes.String(), serdeEstado));

        return historial;
    }
}
