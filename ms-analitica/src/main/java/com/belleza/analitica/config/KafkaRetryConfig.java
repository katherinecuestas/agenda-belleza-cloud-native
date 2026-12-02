package com.belleza.analitica.config;

import com.belleza.analitica.historial.CitaHistorialConsumidor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListenerConfigurer;
import org.springframework.kafka.config.KafkaListenerEndpointRegistrar;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Manejo de errores del consumidor (guía 3.3.3): validación, reintentos con backoff y Dead Letter Topic.
 *
 * Camino de un mensaje que falla:
 * - Inválido (validación), JSON roto (deserialización) o IllegalArgumentException: NO se reintenta,
 *   nunca va a funcionar -> DLT
 * - Error transitorio (otra excepción): 4 reintentos con 1s, 2s, 4s, 8s -> si sigue fallando -> DLT
 */
@Configuration
public class KafkaRetryConfig implements KafkaListenerConfigurer {

    private static final Logger log = LoggerFactory.getLogger(KafkaRetryConfig.class);

    // Máximo de reintentos (además del primer intento)
    private static final int MAX_REINTENTOS = 4;

    private final jakarta.validation.Validator validator;

    public KafkaRetryConfig(jakarta.validation.Validator validator) {
        this.validator = validator;
    }

    /**
     * VALIDACIÓN (guía 3.3.3): "Se debe configurar un Validator en el contenedor de Kafka".
     * Sin esto, el @Valid del listener no hace nada.
     */
    @Override
    public void configureKafkaListeners(KafkaListenerEndpointRegistrar registrar) {
        registrar.setValidator(new SpringValidatorAdapter(validator));
    }

    /**
     * Productor que usa el DeadLetterPublishingRecoverer para publicar en la DLT.
     * El valor puede llegar de 2 formas:
     * - byte[]: los bytes originales de un mensaje que no se pudo deserializar (JSON roto) -> se copian tal cual
     * - el DTO (objeto): un mensaje que se leyó bien pero falló después -> se vuelve a escribir como JSON
     */
    @Bean
    public ProducerFactory<String, Object> dltProducerFactory(
            @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);

        JacksonJsonSerializer<Object> json = new JacksonJsonSerializer<>();
        json.setAddTypeInfo(false); // sin header __TypeId__: la DLT no depende de las clases de ms-analitica

        Map<Class<?>, Serializer<?>> porTipo = new LinkedHashMap<>();
        porTipo.put(byte[].class, new ByteArraySerializer()); // primero byte[] (el orden importa)
        porTipo.put(Object.class, json);                      // cualquier otro objeto -> JSON
        return new DefaultKafkaProducerFactory<>(config, new StringSerializer(),
                new DelegatingByTypeSerializer(porTipo, true));
    }

    @Bean
    public KafkaTemplate<String, Object> dltKafkaTemplate(ProducerFactory<String, Object> dltProducerFactory) {
        return new KafkaTemplate<>(dltProducerFactory);
    }

    /**
     * DefaultErrorHandler: Spring Boot lo conecta solo al contenedor de los @KafkaListener.
     */
    @Bean
    public DefaultErrorHandler errorHandler(KafkaTemplate<String, Object> dltKafkaTemplate) {
        // DLT (guía 3.3.3): el mensaje fallido va a "<tópico>.DLT", en la misma partición.
        // Header Enrichment: Spring agrega headers con la excepción, el tópico/partición/offset original, etc.
        DeadLetterPublishingRecoverer dlt = new DeadLetterPublishingRecoverer(dltKafkaTemplate,
                (record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition()));

        // ERROR: fallo definitivo, requiere atención (guía 3.3.3, niveles de log)
        ConsumerAwareRecordRecoverer recuperador = (registro, consumidor, error) -> {
            conCorrelationId(registro, () -> log.error(
                    "Fallo definitivo, enviando a DLT '{}.DLT': partición={} offset={} key={} causa={}",
                    registro.topic(), registro.partition(), registro.offset(), registro.key(), causaRaiz(error)));
            dlt.accept(registro, consumidor, error);
        };

        // REINTENTOS (guía 3.3.3). Retry Storm: siempre usa Backoff. Reintentar sin esperar satura
        // al servicio que ya está fallando.
        // Es un Blocking Retry: mientras espera, el hilo del consumidor no lee NINGÚN otro mensaje
        // (de ninguna de sus particiones). Se mantiene el orden por cita, pero se frena todo lo demás.

        // Opción A - Fixed Backoff: 3 reintentos, 1 segundo entre cada uno
        BackOff backOffFixed = new FixedBackOff(1000L, 3);

        // Opción B - Exponential Backoff: 1s, 2s, 4s, 8s
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(MAX_REINTENTOS);
        backOff.setInitialInterval(1000L);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(10000L); // tope: ningún intervalo pasa de 10 s

        // Se usa la Opción B (como la guía); la A queda definida para comparar
        DefaultErrorHandler handler = new DefaultErrorHandler(recuperador, backOff);

        // Errores no transitorios: no tiene sentido reintentar
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        // Tampoco un mensaje inválido o un JSON roto: va a fallar siempre igual -> directo a la DLT
        handler.addNotRetryableExceptions(MethodArgumentNotValidException.class, DeserializationException.class);

        // WARN: algo falló pero se va a reintentar (guía 3.3.3, niveles de log)
        handler.setRetryListeners((registro, error, intento) -> {
            if (intento <= MAX_REINTENTOS && esReintentable(error)) {
                conCorrelationId(registro, () -> log.warn(
                        "Fallo al procesar, reintentando (intento {}/{}): partición={} offset={} key={} causa={}",
                        intento, MAX_REINTENTOS, registro.partition(), registro.offset(), registro.key(),
                        causaRaiz(error)));
            }
        });
        return handler;
    }

    /** Las mismas reglas que addNotRetryableExceptions, para no escribir "reintentando" cuando no se reintenta. */
    private static boolean esReintentable(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof IllegalArgumentException || t instanceof MethodArgumentNotValidException
                    || t instanceof DeserializationException) {
                return false;
            }
        }
        return true;
    }

    /** Clase y mensaje de la causa más profunda (la que explica el error). */
    private static String causaRaiz(Throwable error) {
        // Validación: se muestran solo los campos que fallaron (el mensaje completo es muy largo)
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof MethodArgumentNotValidException invalido && invalido.getBindingResult() != null) {
                return "Validación: " + invalido.getBindingResult().getFieldErrors().stream()
                        .map(e -> e.getField() + " " + e.getDefaultMessage())
                        .sorted()
                        .toList();
            }
        }
        Throwable raiz = error;
        while (raiz.getCause() != null && raiz.getCause() != raiz) {
            raiz = raiz.getCause();
        }
        String mensaje = String.valueOf(raiz.getMessage()).replaceAll("\\s+", " ");
        return raiz.getClass().getSimpleName() + ": " + (mensaje.length() > 200 ? mensaje.substring(0, 200) + "..." : mensaje);
    }

    /** Pone el correlationId del header en el MDC mientras se escribe el log (y lo limpia al final). */
    private static void conCorrelationId(ConsumerRecord<?, ?> registro, Runnable accion) {
        Header header = registro.headers().lastHeader(CitaHistorialConsumidor.CORRELATION_ID);
        if (header != null) {
            MDC.put(CitaHistorialConsumidor.CORRELATION_ID, new String(header.value(), StandardCharsets.UTF_8));
        }
        try {
            accion.run();
        } finally {
            MDC.remove(CitaHistorialConsumidor.CORRELATION_ID);
        }
    }
}
