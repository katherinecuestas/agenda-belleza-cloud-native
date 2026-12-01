package com.belleza.kafkaadmin.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Pattern;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Nombre válido para un tópico de Kafka: hasta 249 caracteres, solo letras sin tilde, números,
 * punto, guion y guion bajo (las mismas reglas que valida Kafka). null es válido: para campos
 * obligatorios se combina con @NotBlank.
 */
@Documented
@Constraint(validatedBy = {})
@Target({ FIELD, METHOD, PARAMETER, ANNOTATION_TYPE, TYPE_USE })
@Retention(RUNTIME)
@Pattern(regexp = "^[a-zA-Z0-9._-]{1,249}$",
        message = "debe tener entre 1 y 249 caracteres: letras sin tilde, números, punto, guion o guion bajo")
@Pattern(regexp = "^(?!\\.{1,2}$).*$", message = "no puede ser '.' ni '..'")
public @interface NombreTopico {

    String message() default "nombre de tópico inválido";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
