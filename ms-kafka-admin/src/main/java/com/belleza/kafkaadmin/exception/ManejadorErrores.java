package com.belleza.kafkaadmin.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.List;

/**
 * Traduce los errores a ProblemDetail (RFC 9457) con mensajes claros (mismo formato que ms-rabbit-admin).
 *
 * | Error                                                           | HTTP |
 * |-----------------------------------------------------------------|------|
 * | validación del body / de la URL, JSON inválido                  | 400  |
 * | Kafka no puede cumplirla (bajar particiones, RF > brokers, ...) | 400  |
 * | el tópico o el consumer group no existe                         | 404  |
 * | el tópico ya existe o está protegido                            | 409  |
 * | Kafka rechazó la operación con otro error                       | 502  |
 * | Kafka no disponible                                             | 503  |
 */
@RestControllerAdvice
public class ManejadorErrores {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErrores.class);

    /** Un error de validación: qué campo y qué está mal. */
    public record ErrorCampo(String campo, String mensaje) {
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail cuerpoInvalido(MethodArgumentNotValidException ex) {
        List<ErrorCampo> errores = ex.getBindingResult().getAllErrors().stream()
                .map(e -> new ErrorCampo(e instanceof FieldError f ? f.getField() : e.getObjectName(),
                        e.getDefaultMessage()))
                .toList();
        return validacion(errores);
    }

    /**
     * Validaciones de @PathVariable (por ejemplo @NombreTopico en la URL).
     * Si el método valida la URL Y un body con @Valid (PUT /topics/{nombre}/config), Spring valida todo
     * el método junto y los errores del body llegan aquí: se informa el campo del body, no "req".
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail parametroInvalido(HandlerMethodValidationException ex) {
        List<ErrorCampo> errores = ex.getParameterValidationResults().stream()
                .flatMap(r -> r instanceof ParameterErrors body
                        ? body.getFieldErrors().stream().map(e -> new ErrorCampo(e.getField(), e.getDefaultMessage()))
                        : r.getResolvableErrors().stream()
                                .map(e -> new ErrorCampo(r.getMethodParameter().getParameterName(), e.getDefaultMessage())))
                .toList();
        return validacion(errores);
    }

    /** JSON mal formado o un valor que no calza con el tipo (por ejemplo particiones="tres"). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail jsonIlegible(HttpMessageNotReadableException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "El cuerpo de la solicitud no es un JSON válido o un valor no tiene el tipo esperado");
        pd.setTitle("Solicitud inválida");
        return pd;
    }

    /** Kafka no puede cumplir la solicitud: por ejemplo, bajar particiones. */
    @ExceptionHandler(SolicitudInvalidaException.class)
    public ProblemDetail solicitudInvalida(SolicitudInvalidaException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        pd.setTitle("Solicitud inválida");
        return pd;
    }

    @ExceptionHandler(RecursoNoEncontradoException.class)
    public ProblemDetail noEncontrado(RecursoNoEncontradoException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        pd.setTitle("No existe");
        return pd;
    }

    @ExceptionHandler(ConflictoException.class)
    public ProblemDetail conflicto(ConflictoException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setTitle("Conflicto");
        return pd;
    }

    @ExceptionHandler(ErrorBrokerException.class)
    public ProblemDetail errorBroker(ErrorBrokerException ex) {
        log.error(ex.getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, ex.getMessage());
        pd.setTitle("Kafka rechazó la operación");
        return pd;
    }

    @ExceptionHandler(BrokerNoDisponibleException.class)
    public ProblemDetail brokerNoDisponible(BrokerNoDisponibleException ex) {
        log.error("{}: {}", ex.getMessage(), ex.getCause() != null ? ex.getCause().getMessage() : "-");
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
        pd.setTitle("Kafka no disponible");
        return pd;
    }

    private static ProblemDetail validacion(List<ErrorCampo> errores) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "La solicitud tiene " + errores.size() + " error(es) de validación");
        pd.setTitle("Datos inválidos");
        pd.setProperty("errores", errores);
        return pd;
    }
}
