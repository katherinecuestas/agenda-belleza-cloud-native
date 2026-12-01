package com.belleza.analitica.historial;

import com.belleza.analitica.idempotencia.ProcessedMessage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.sql.SQLException;
import java.time.Instant;

/**
 * Procesa cada evento del historial UNA sola vez (guía 3.3.3, idempotencia con processed_messages).
 *
 * enable.idempotence del productor solo protege de duplicados de red productor -> broker.
 * Esto protege la lógica del consumidor: si Kafka entrega el mismo mensaje 2 veces
 * (reintento, rebalance, reinicio antes del commit del offset), se procesa una sola vez.
 */
@Service
public class ProcesadorHistorial {

    private static final Logger log = LoggerFactory.getLogger(ProcesadorHistorial.class);

    // SQLState estándar de "clave duplicada" (H2 y PostgreSQL)
    private static final String SQLSTATE_CLAVE_DUPLICADA = "23505";

    @PersistenceContext
    private EntityManager entityManager;

    // Solo existe con el perfil "demo-errores"; sin él, getIfAvailable() devuelve null
    private final ObjectProvider<SimuladorFalloDemo> simuladorFallo;

    public ProcesadorHistorial(ObjectProvider<SimuladorFalloDemo> simuladorFallo) {
        this.simuladorFallo = simuladorFallo;
    }

    /**
     * Todo en UNA transacción: el INSERT en processed_messages y el procesamiento.
     * Si el procesamiento falla, se deshace también el INSERT, y el reintento puede volver a procesar.
     *
     * @return true si se procesó; false si era un duplicado y se ignoró
     */
    @Transactional
    public boolean procesarUnaVez(CitaHistorialEvento evento) {
        // CHECK: intenta registrar el eventoId. Si ya existe, la PK lo rechaza (clave duplicada)
        try {
            entityManager.persist(new ProcessedMessage(evento.getEventoId(), Instant.now()));
            entityManager.flush(); // el INSERT se ejecuta aquí, no al final de la transacción
        } catch (PersistenceException e) {
            if (!esClaveDuplicada(e)) {
                throw e; // otro error de base de datos: que lo maneje el DefaultErrorHandler (reintentos)
            }
            // No hay nada que guardar: se deshace la transacción sin lanzar error
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            log.info("Mensaje duplicado, se ignora: eventoId={} citaId={} tipo={}",
                    evento.getEventoId(), evento.getCitaId(), evento.getTipo());
            return false;
        }

        // ACT: procesar el evento (por ahora, la analítica es registrarlo en el log)
        SimuladorFalloDemo simulador = simuladorFallo.getIfAvailable();
        if (simulador != null) {
            simulador.verificar(evento); // solo con el perfil "demo-errores"
        }
        log.info("Evento procesado: eventoId={} citaId={} tipo={}",
                evento.getEventoId(), evento.getCitaId(), evento.getTipo());
        return true;
    }

    /** Busca en la cadena de causas un SQLException con el código de clave duplicada. */
    private boolean esClaveDuplicada(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && SQLSTATE_CLAVE_DUPLICADA.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
