package com.belleza.analitica.carga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Prueba de carga (guía 3.3.2): POST /api/carga?cantidad=N envía N mensajes a salon.pruebas.carga.
 * Solo existe con el perfil "carga".
 */
@RestController
@RequestMapping("/api/carga")
@Profile("carga")
public class LoadTestController {

    private static final Logger log = LoggerFactory.getLogger(LoadTestController.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String topico;

    public LoadTestController(KafkaTemplate<String, String> cargaKafkaTemplate,
            @Value("${salon.kafka.topico.carga}") String topico) {
        this.kafkaTemplate = cargaKafkaTemplate;
        this.topico = topico;
    }

    @PostMapping
    public Map<String, Object> enviar(@RequestParam(defaultValue = "1000") int cantidad) {
        long inicio = System.currentTimeMillis();
        for (int i = 0; i < cantidad; i++) {
            // Key "sensor-0" a "sensor-4" (como la guía): 5 keys -> cada key siempre en la misma partición
            kafkaTemplate.send(topico, "sensor-" + (i % 5), "mensaje-" + i);
        }
        // send() es asíncrono: flush() espera a que todos los batches lleguen a los brokers
        kafkaTemplate.flush();
        long duracionMs = System.currentTimeMillis() - inicio;

        log.info("[CARGA] Enviados {} mensajes a '{}' en {} ms", cantidad, topico, duracionMs);
        return Map.of("cantidad", cantidad, "topico", topico, "duracionMs", duracionMs);
    }
}
