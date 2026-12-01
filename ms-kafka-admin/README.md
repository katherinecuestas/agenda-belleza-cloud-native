# ms-kafka-admin

API REST para **administrar Kafka** del sistema de reservas de belleza: crear, consultar, modificar y borrar tópicos, aumentar particiones e inspeccionar consumer groups con su LAG. Usa el **`Admin` (AdminClient) de Kafka**, el mismo que usan por dentro `kafka-topics`, `kafka-configs`, `kafka-consumer-groups` y Kafka UI.

- Puerto **8084**.
- Se conecta a los **3 brokers** (`localhost:9092,9093,9094`; fuera de local, `KAFKA_BOOTSTRAP_SERVERS`).
- Protegida con el **JWT de Cognito**: solo el grupo **aprobadores** (`ROLE_APROBADORES`) puede usar `/v1/admin/**`.
- `/actuator/health` es público.

```text
AdminController ──► KafkaAdminService ──► Admin (AdminClient) ──► Kafka (3 brokers)
 (valida @Valid)     (toda la lógica,       (kafka-clients)
                      traduce errores)
```

El controller solo valida y delega: no conoce el `Admin` ni las excepciones de Kafka. Tiene la misma estructura que [ms-rabbit-admin](../ms-rabbit-admin/README.md).

## Endpoints (`/v1/admin`)

| Método | Ruta | Body | Respuesta | Equivale a | Kafka UI |
|---|---|---|---|---|---|
| `POST` | `/topics` | `CrearTopicoRequest` | **201** · 400 · 409 (ya existe) | `kafka-topics --create` | Topics → Add a Topic |
| `GET` | `/topics` | — | **200** (sin internos `__...`) | `kafka-topics --list` | Topics |
| `GET` | `/topics/{nombre}` | — | **200** particiones (líder, réplicas, ISR) + configs · 404 | `kafka-topics --describe` + `kafka-configs --describe` | Topics → X |
| `PUT` | `/topics/{nombre}/config` | `ConfigsRequest` | **200** detalle actualizado · 400 · 404 | `kafka-configs --alter --add-config` | Topics → X → Edit settings |
| `PUT` | `/topics/{nombre}/particiones` | `ParticionesRequest` | **200** `{antes, ahora}` · 400 (si no aumenta) · 404 | `kafka-topics --alter --partitions` | Topics → X → Edit settings |
| `DELETE` | `/topics/{nombre}` | — | **204** · 404 · 409 (interno o protegido) | `kafka-topics --delete` | Topics → X → Remove topic |
| `GET` | `/groups` | — | **200** `[{id, estado, miembros}]` | `kafka-consumer-groups --list` | Consumers |
| `GET` | `/groups/{id}` | — | **200** miembros + offsets y LAG por partición · 404 | `kafka-consumer-groups --describe` | Consumers → X |

**LAG = LOG-END-OFFSET − CURRENT-OFFSET** (guía 3.3.1): los mensajes que el grupo todavía no procesó en esa partición. Si el grupo nunca confirmó un offset en una partición, `currentOffset` y `lag` son `null` (`kafka-consumer-groups` muestra `-`).

**Las particiones solo se pueden aumentar.** Ojo: al agregarlas cambia `hash(key) % particiones`, así que una misma key puede empezar a caer en otra partición.

### Bodies

```jsonc
// CrearTopicoRequest
{
  "nombre": "salon.prueba.admin",   // obligatorio, 1-249 caracteres [a-zA-Z0-9._-], no empieza con "__"
  "particiones": 3,                 // default 3 (1-1000)
  "replicas": 3,                    // factor de réplica, default 3 (1-10; no puede superar la cantidad de brokers)
  "configs": {                      // opcional
    "cleanup.policy": "delete",
    "retention.ms": "3600000",
    "min.insync.replicas": "2"
  }
}

// ConfigsRequest: solo cambia las que vienen (incrementalAlterConfigs, SET)
{ "configs": { "retention.ms": "7200000" } }

// ParticionesRequest: cantidad FINAL, no cuántas se agregan
{ "total": 5 }
```

### Errores (ProblemDetail, RFC 9457, mismo formato que ms-rabbit-admin)

| HTTP | Cuándo | Ejemplo de `detail` |
|---|---|---|
| 400 | validación del body o de la URL, JSON inválido | `"La solicitud tiene 2 error(es) de validación"` + `errores: [{campo, mensaje}]` |
| 400 | Kafka no la puede cumplir: bajar particiones, RF > brokers, config desconocida | `"... en Kafka las particiones solo se pueden aumentar"` |
| 404 | el tópico o el consumer group no existe | `"El tópico 'x' no existe"` |
| 409 | el tópico ya existe, o es interno / protegido | `"'__consumer_offsets' es un tópico interno de Kafka o de Kafka Streams: ..."` |
| 502 | Kafka rechazó la operación con otro error | texto del broker |
| 503 | Kafka no disponible (timeout de 5 s) | `"Kafka no está disponible: no se pudo listar los tópicos"` |
| 401 / 403 | sin token / sin el rol APROBADORES | — |

### Tópicos protegidos (no se pueden borrar)
- **Internos de Kafka y de Kafka Streams:** empiezan con `__` (`__consumer_offsets`) o terminan en `-changelog` / `-repartition`.
- **Del sistema de reservas:** la lista `salon.admin.protegidos` de `application.yml` (`salon.citas.historial`, `salon.citas.estado-actual`, `salon.citas.historial.DLT`).

Es el mismo criterio de "recurso protegido" que ms-rabbit-admin: se pueden consultar y modificar, pero no borrar.

## Cómo probarlo

1. Cluster Kafka local arriba (`docker compose up -d` en [kafka/](../kafka)).
2. Con seguridad (por defecto), con un **access token** de Cognito de una usuaria del grupo `aprobadores`:
   ```bash
   ./mvnw spring-boot:run
   curl -H "Authorization: Bearer $TOKEN" http://localhost:8084/v1/admin/topics
   ```
3. Solo para pruebas locales sin token: el perfil **`local-sin-seguridad`** (nunca en un entorno compartido):
   ```bash
   SPRING_PROFILES_ACTIVE=local-sin-seguridad ./mvnw spring-boot:run      # bash
   $env:SPRING_PROFILES_ACTIVE="local-sin-seguridad"; .\mvnw.cmd spring-boot:run   # PowerShell
   ```

### Ejemplos curl (con el perfil local)

```bash
API=http://localhost:8084/v1/admin
J='Content-Type: application/json'

curl -i -X POST $API/topics -H "$J" -d '{"nombre":"salon.prueba.admin","particiones":3,"replicas":3,"configs":{"retention.ms":"3600000"}}'  # 201
curl -i $API/topics                                                                                  # 200
curl -i $API/topics/salon.prueba.admin                                                               # 200
curl -i -X PUT $API/topics/salon.prueba.admin/config -H "$J" -d '{"configs":{"retention.ms":"7200000"}}'      # 200
curl -i -X PUT $API/topics/salon.prueba.admin/particiones -H "$J" -d '{"total":5}'                   # 200
curl -i -X PUT $API/topics/salon.prueba.admin/particiones -H "$J" -d '{"total":2}'                   # 400
curl -i $API/groups                                                                                  # 200
curl -i $API/groups/analitica                                                                        # 200 con LAG
curl -i -X DELETE $API/topics/__consumer_offsets                                                     # 409
curl -i -X DELETE $API/topics/salon.prueba.admin                                                     # 204
```

## Tests

```bash
./mvnw test
```
No necesitan Kafka ni Cognito, así que corren en CI:
- **Contexto completo:** el `Admin` de Kafka es `@Lazy` (se crea en la primera operación) y el `JwtDecoder` es perezoso.
- **Servicio** (`KafkaAdminServiceTest`), con el `Admin` mockeado: crear, particiones menores → 400, borrar internos/protegidos → 409, 404 y cálculo del LAG.
- **Controller** (`AdminControllerTest`), con el servicio mockeado y `jwt()`: 201/204, validación 400, 404, 409, 503, 401 sin token, 403 con el rol `CLIENTES` y health público.
