package com.belleza.analitica.historial;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * SOLO PARA LA DEMO de errores (perfil "demo-errores"): simula un error transitorio
 * (por ejemplo, una base de datos caída) para ver los reintentos y la DLT.
 * Sin ese perfil, esta clase no existe y nada falla a propósito.
 */
@Component
@Profile("demo-errores")
public class SimuladorFalloDemo {

    public static final String TIPO_FALLO = "SIMULAR_FALLO";

    public void verificar(CitaHistorialEvento evento) {
        if (TIPO_FALLO.equals(evento.getTipo())) {
            throw new IllegalStateException("Fallo simulado para la demo (tipo SIMULAR_FALLO)");
        }
    }
}
