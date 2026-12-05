# Agenda Belleza · sistema de reservas cloud native

Sistema de reservas para un salón de belleza, al estilo AgendaPro. Proyecto de **DSY1107 Desarrollo Cloud Native I**.

Hay dos roles, que salen de los grupos de Amazon Cognito:

- **Clienta** (grupo `clientes`): reserva una hora eligiendo servicio, especialista y horario, y puede editar o cancelar sus citas mientras estén pendientes.
- **Aprobadora** (grupo `aprobadores`): revisa las citas pendientes y las aprueba o rechaza con un comentario. También administra el catálogo y la mensajería (RabbitMQ y Kafka).

Cada cambio de una cita genera un **evento** que se publica en dos sistemas de mensajería:
- **RabbitMQ:** llega a los consumidores de notificaciones (avisos a la clienta, aviso a la aprobadora y comprobante de reserva).
- **Kafka:** queda en el historial de la cita, que alimenta la analítica y una vista con el estado actual de cada cita.

---

## Arquitectura

```mermaid
flowchart LR
  subgraph EC2["EC2 · docker compose"]
    direction TB
    MQ["RabbitMQ<br/>cluster de 3 nodos<br/>colas quorum"]
    NOT["ms-notificaciones<br/>:8081 (solo interno)"]
    ADM["ms-rabbit-admin<br/>:8082"]
  end

  U["Clienta / Aprobadora"] --> FE["Angular<br/>AWS Amplify"]
  FE -- "login<br/>Authorization Code + PKCE" --> COG["Amazon Cognito<br/>grupos y scopes"]
  FE -- "Bearer access token" --> GW["API Gateway HTTP<br/>authorizer JWT + scopes"]
  GW -- "/v1/** · reservas/citas<br/>/v1/aprobaciones/** · reservas/aprobaciones" --> RES["ms-reservas<br/>ECS Fargate :8080"]
  GW -- "/v1/admin/** · reservas/aprobaciones" --> ADM
  RES --> RDS[("RDS PostgreSQL")]
  RES -- "eventos AMQP<br/>IP privada de la VPC" --> MQ
  MQ --> NOT
  ADM -- "RabbitAdmin" --> MQ

  subgraph LOCAL["Local · docker compose (kafka/)"]
    direction TB
    ZK["ZooKeeper<br/>ensemble de 3"]
    KB["Kafka<br/>3 brokers · RF 3"]
    UI["Kafka UI<br/>:8090"]
    ANA["ms-analitica<br/>:8083"]
    KADM["ms-kafka-admin<br/>:8084"]
    ZK --- KB
    UI --> KB
    KB -- "historial" --> ANA
    ANA -- "estado-actual" --> KB
    KADM -- "AdminClient" --> KB
  end
  RES -- "eventos Kafka<br/>salon.citas.historial" --> KB
```

- **Infraestructura:** está toda en Terraform ([infra/](infra)) y se aplica a mano, con estado local.
- **Despliegue del código:** el backend se publica en ECS con un script o con GitHub Actions; el front, en Amplify; RabbitMQ y los dos microservicios de RabbitMQ los levanta la EC2 con `docker compose`.
- **Kafka:** el clúster, ms-analitica y ms-kafka-admin corren **en local** (todavía no se despliegan en AWS). En ECS, ms-reservas sigue funcionando aunque no haya Kafka: el envío falla en 3 s, queda en el log y la cita se guarda igual (ver [Mensajería con Kafka](#mensajería-con-kafka)).

## Microservicios

| Microservicio | Carpeta | Puerto | Responsabilidad | Despliegue |
|---|---|---|---|---|
| **ms-reservas** | [raíz (`/`)](src/main/java/com/belleza/reservas) | 8080 | Citas (crear, editar, cancelar), aprobaciones, catálogo de servicios y especialistas. **Productor** de los eventos de citas en RabbitMQ y en Kafka. | ECS Fargate (imagen en ECR) con [scripts/publicar-ecs.ps1](scripts/publicar-ecs.ps1) o el pipeline *Back · Deploy* |
| **ms-notificaciones** | [ms-notificaciones/](ms-notificaciones) | 8081 | **Consumidores** de RabbitMQ (aviso a la clienta, aviso a la aprobadora, comprobante), las DLQ y un ejemplo *Hello World* (`salon.saludos`). | EC2, con `docker compose` |
| **ms-rabbit-admin** | [ms-rabbit-admin/](ms-rabbit-admin) | 8082 | API REST para administrar colas, exchanges y bindings en tiempo de ejecución, con `RabbitAdmin`. | EC2, con `docker compose`, detrás del API Gateway |
| **ms-analitica** | [ms-analitica/](ms-analitica) | 8083 | **Consumidor de Kafka** del historial de citas (`@KafkaListener`, con reintentos, DLT e idempotencia) y **pipeline de Kafka Streams** que mantiene el estado actual de cada cita. | Local, con Maven |
| **ms-kafka-admin** | [ms-kafka-admin/](ms-kafka-admin) | 8084 | API REST para **administrar Kafka** con el `AdminClient`: tópicos, configs, particiones y consumer groups con su lag. | Local, con Maven |
| **frontend** | [frontend/](frontend) | 4200 (local) | SPA Angular 22: login, *Mis citas* (clienta), *Pendientes* (aprobadora) e *Identidad* (demo de los tokens). | AWS Amplify, con el pipeline *Front · Deploy* |

Los cinco microservicios usan Spring Boot 4.1.1 y Java 21, y cada uno es un proyecto Maven independiente con su propio `mvnw`.

---

## Mensajería con RabbitMQ

### Topología

| Exchange | Tipo | Routing key / patrón | Cola (quorum) | DLQ (quorum) | Consumidor |
|---|---|---|---|---|---|
| `salon.citas.eventos` | **TOPIC** | `cita.*` | `salon.notificaciones` | `salon.notificaciones.dlq` | [NotificacionClienteConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/notificacion/NotificacionClienteConsumidor.java) |
| `salon.citas.eventos` | **TOPIC** | `cita.aprobada` | `salon.comprobantes` | `salon.comprobantes.dlq` | [ComprobanteConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/comprobante/ComprobanteConsumidor.java) |
| `salon.citas.directo` | **DIRECT** | `cita.creada` | `salon.aprobaciones` | `salon.aprobaciones.dlq` | [AvisoAprobadoraConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/aprobacion/AvisoAprobadoraConsumidor.java) |
| `salon.citas.dlx` | **DIRECT** (dead letter) | `notificaciones` / `comprobantes` / `aprobaciones` | las 3 DLQ | — | [DlqConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/dlq/DlqConsumidor.java) |
| *(default)* | direct | `salon.saludos` | `salon.saludos` | — | [SaludoConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/saludo/SaludoConsumidor.java) (ejemplo *Hello World*) |

- **Colas principales:** tienen `x-dead-letter-exchange`, `x-dead-letter-routing-key`, `x-message-ttl` (5 min) y `x-max-length` (1000).
- **DLQ:** guardan los mensajes 24 h (`x-message-ttl`).
- **Durabilidad:** todo es durable y quorum, es decir, replicado en los 3 nodos. Los mensajes se publican **persistentes**.

### Flujo de los eventos

```mermaid
flowchart LR
  P["ms-reservas<br/>CitaEventoPublicador"]
  P -- "cita.creada" --> D{{"salon.citas.directo<br/>DIRECT"}}
  P -- "cita.creada · cita.aprobada<br/>cita.rechazada · cita.cancelada" --> T{{"salon.citas.eventos<br/>TOPIC"}}

  D -- "cita.creada" --> QA["salon.aprobaciones"]
  T -- "cita.*" --> QN["salon.notificaciones"]
  T -- "cita.aprobada" --> QC["salon.comprobantes"]

  QA --> CA["AvisoAprobadoraConsumidor"]
  QN --> CN["NotificacionClienteConsumidor"]
  QC --> CC["ComprobanteConsumidor"]

  QA -. "nack · TTL · max-length" .-> X{{"salon.citas.dlx<br/>DIRECT"}}
  QN -.-> X
  QC -.-> X
  X --> DQ["3 DLQ<br/>DlqConsumidor"]
```

| Evento | Cuándo | Llega a |
|---|---|---|
| `cita.creada` | la clienta reserva | `salon.aprobaciones` (por el DIRECT) y `salon.notificaciones` (por el TOPIC) |
| `cita.aprobada` | la aprobadora aprueba | `salon.notificaciones` y `salon.comprobantes` |
| `cita.rechazada` | la aprobadora rechaza, con comentario obligatorio | `salon.notificaciones` |
| `cita.cancelada` | la clienta cancela una cita pendiente | `salon.notificaciones` |

### Fiabilidad
- **La cita se guarda aunque RabbitMQ falle.** [CitaService](src/main/java/com/belleza/reservas/service/CitaService.java) solo publica un evento de Spring. [CitaEventoPublicador](src/main/java/com/belleza/reservas/mensajeria/CitaEventoPublicador.java) lo envía a RabbitMQ **después del commit** (`@TransactionalEventListener(AFTER_COMMIT)`). Si RabbitMQ no responde, registra `log.error` con `eventoId` y `citaId` y **no** propaga la excepción: la API responde bien y la cita ya está guardada.
- **Publisher confirms (broker → productor):** `publisher-confirm-type=correlated`, `publisher-returns=true` y `mandatory=true`. [ConfirmacionesRabbitConfig](src/main/java/com/belleza/reservas/mensajeria/ConfirmacionesRabbitConfig.java) registra el ack o nack del broker y los mensajes que no encontraron cola. Cada mensaje lleva `messageId = eventoId`.
- **ACK manual (consumidor → broker):** los consumidores de citas usan `AcknowledgeMode.MANUAL` y `prefetch 1`. Siempre responden `basicAck` o `basicNack`; nunca dejan un mensaje colgado.
- **Error transitorio o permanente:** [ConsumoConAck](ms-notificaciones/src/main/java/com/belleza/notificaciones/evento/ConsumoConAck.java) documenta la decisión en una tabla dentro del código.

  | Situación | Decisión |
  |---|---|
  | `ErrorTransitorio` (recuperable) | Reintenta con **backoff exponencial**: 1 s, 2 s y 4 s, hasta 3 reintentos. Si se agotan, `basicNack(tag, false, false)` y el mensaje va a la **DLQ**. |
  | `ErrorPermanente` o datos inválidos | `basicNack` inmediato y el mensaje va a la DLQ, sin reintentar. |
  | Error inesperado | Se trata como permanente. |
  | JSON que no se puede convertir | Spring AMQP lo rechaza sin reencolar y termina en la DLQ. |

- **DLQ y logs:** [DlqConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/dlq/DlqConsumidor.java) registra cada mensaje muerto con la cola de origen, `eventoId`, `citaId`, el motivo y la cantidad de veces que llegó a la DLQ (headers `x-death`), y le hace ACK.
- **Idempotencia:** la entrega es *at-least-once*, así que [RegistroEventosProcesados](ms-notificaciones/src/main/java/com/belleza/notificaciones/evento/RegistroEventosProcesados.java) guarda los `eventoId` ya procesados **por cola**. Si un evento llega repetido, se registra como "duplicado ignorado" y se confirma con ACK sin reprocesarlo.
- **Alta disponibilidad:** el cluster tiene 3 nodos ([rabbitmq/](rabbitmq)) y las colas son quorum. Un nodo puede caer sin perder mensajes: la cola elige un líder nuevo y los microservicios se reconectan a otro nodo (`spring.rabbitmq.addresses`). El procedimiento de failover está en [rabbitmq/README.md](rabbitmq/README.md).
- **Simulación de fallos para la demo:** si un mensaje trae el header `x-simular-fallo` con el valor `transitorio` o `permanente`, se fuerza ese error. Sin ese header, el procesamiento es normal.

---

## Mensajería con Kafka

Kafka funciona **en paralelo** a RabbitMQ: ms-reservas publica cada cambio de una cita en los dos. RabbitMQ sigue a cargo de las notificaciones. Kafka guarda el **historial** de cada cita, que alimenta la analítica y una vista con el estado actual de cada cita. Los dos son independientes: si uno está apagado, el otro sigue funcionando.

### Arquitectura del clúster

```text
   zookeeper-1 (2181)   zookeeper-2 (2182)   zookeeper-3 (2183)    ensemble: 1 leader + 2 followers
          └────────────────────┼────────────────────┘             quórum = 2 de 3
                               │ registro de brokers · elección del controller · metadata de tópicos
          ┌────────────────────┼────────────────────┐
     kafka-1 (9092)       kafka-2 (9093)       kafka-3 (9094)      guardan los mensajes (RF 3)
                               │
                        Kafka UI (8090)                            interfaz web del clúster
```

Todo está en [kafka/docker-compose.yml](kafka/docker-compose.yml): **3 ZooKeeper, 3 brokers y Kafka UI**, 7 contenedores.

- **Qué hace cada uno:** ZooKeeper coordina (registra los brokers, elige el controller y guarda la metadata de los tópicos). Los brokers guardan y entregan los mensajes.
- **Tolerancia a fallos de ZooKeeper:** el ensemble decide por mayoría. Con 3 nodos la mayoría es 2, así que **se puede caer 1 ZooKeeper** sin que el clúster se detenga. Cada broker conoce los 3 (`KAFKA_ZOOKEEPER_CONNECT`): si el suyo cae, se reconecta a otro.
- **Tolerancia a fallos de los brokers:** cada partición tiene 3 copias (RF 3). Los datos sobreviven a la caída de 2 brokers. Pero como el productor usa `acks=all` y los tópicos `min.insync.replicas=2`, para **seguir escribiendo** solo se puede caer 1 broker: con 2 caídos, Kafka rechaza las escrituras en vez de aceptar un mensaje con una sola copia.

### Flujo de los eventos

```text
                       ┌──────────────────────── RabbitMQ ──► ms-notificaciones
                       │
 ms-reservas (8080) ───┤ key = citaId · headers: correlationId, __TypeId__
 crear / cancelar /    │ acks=all + idempotencia · se envía después del commit
 aprobar / rechazar    ▼
                ┌───────────────────────────┐
                │  salon.citas.historial    │  delete · 7 días · 3 particiones · RF 3
                └─────────────┬─────────────┘
          ┌───────────────────┴────────────────────┐
          ▼                                        ▼
 ms-analitica (8083)                      ms-analitica (8083)
 @KafkaListener · grupo "analitica"       Kafka Streams · app "salon-pipeline-app"
 @Valid · idempotencia (H2) · MDC         filter → mapValues
          │ falla definitiva                       │
          ▼                                        ▼
 ┌───────────────────────────┐            ┌───────────────────────────┐
 │ salon.citas.historial.DLT │            │ salon.citas.estado-actual │  compact: último estado por cita
 └───────────────────────────┘            └───────────────────────────┘

 ms-kafka-admin (8084) ──► AdminClient: tópicos, configs, particiones y consumer groups con LAG
```

1. **Productor:** cuando una cita se crea, cancela, aprueba o rechaza, [CitaHistorialPublicador](src/main/java/com/belleza/reservas/mensajeria/CitaHistorialPublicador.java) envía un `CitaHistorialEvento` a `salon.citas.historial`. El envío espera a que la cita quede guardada en la base (`afterCommit`): si la transacción falla, no se publica nada.
2. **Consumidor:** [CitaHistorialConsumidor](ms-analitica/src/main/java/com/belleza/analitica/historial/CitaHistorialConsumidor.java) (grupo `analitica`) valida cada evento, lo procesa una sola vez y escribe el `correlationId` en sus logs.
3. **Pipeline de Kafka Streams:** [PipelineTopology](ms-analitica/src/main/java/com/belleza/analitica/streams/PipelineTopology.java) lee el mismo tópico con su propio grupo (`salon-pipeline-app`), descarta los eventos incompletos (`filter`), los convierte en `EstadoCita` (`mapValues`) y los escribe en `salon.citas.estado-actual`. La key sigue siendo el id de la cita.

### Tópicos

Se crean con [kafka/crear-topicos.ps1](kafka/crear-topicos.ps1) (o `.sh`). El broker tiene `auto.create.topics.enable=false`: ningún tópico se crea por accidente.

| Tópico | Particiones | RF | cleanup.policy | Retención | min.insync | Key |
|---|---|---|---|---|---|---|
| `salon.citas.historial` | 3 | 3 | `delete` | 7 días (`retention.ms`) | 2 | id de la cita |
| `salon.citas.estado-actual` | 3 | 3 | `compact` | el último valor de cada key | 2 | id de la cita |
| `salon.citas.historial.DLT` | 3 | 3 | `delete` | la del broker (7 días / 50 MB) | 2 | la del mensaje original |
| `salon.pruebas.carga` | 3 | 3 | `delete` | la del broker (7 días / 50 MB) | — | `sensor-0` a `sensor-4` |

**Por qué 3 particiones y 3 réplicas:**
- **3 particiones:** permiten hasta 3 consumidores del mismo grupo leyendo en paralelo, uno por partición. Con más instancias que particiones, las sobrantes quedan sin trabajo.
- **3 réplicas:** una copia en cada broker, así ninguna partición depende de un solo broker. Junto con `min.insync.replicas=2` y `acks=all`, un mensaje confirmado está en al menos 2 brokers.
- **Key = id de la cita:** Kafka manda todos los mensajes con la misma key a la misma partición, así que los eventos de una cita se leen en el orden en que ocurrieron.

**Retención y compactación:**
- **`delete` (historial):** guarda todos los eventos de cada cita y borra los que tienen más de 7 días. Sirve para reconstruir lo que pasó con una cita.
- **`compact` (estado-actual):** con el tiempo, Kafka deja solo el **último** mensaje de cada key: una "fila" por cita con su estado más reciente. La compactación no es inmediata: mientras tanto se pueden ver también los estados anteriores.
- **Default del broker:** 7 días o 50 MB por partición, lo que ocurra primero. Se aplica a los tópicos que no tienen retención propia (la DLT y el de carga).

### El evento `CitaHistorialEvento`

Cada mensaje de `salon.citas.historial` es un JSON con estos campos. No lleva contraseñas ni datos sensibles.

| Campo | Tipo | Contenido |
|---|---|---|
| `eventoId` | UUID | ID único del mensaje; el consumidor lo usa para no procesarlo dos veces |
| `citaId` | número | Id de la cita (también es la key del mensaje) |
| `tipo` | texto | `CREADA`, `APROBADA`, `RECHAZADA` o `CANCELADA` |
| `clienta` | texto | El `sub` del token de Cognito de la clienta (un identificador, no el email) |
| `especialista` | texto | Nombre de la especialista |
| `servicio` | texto | Nombre del servicio |
| `fechaHora` | fecha ISO-8601 | Fecha y hora de la cita |
| `timestamp` | número | Cuándo se publicó el evento, en milisegundos |

Además del cuerpo, cada mensaje lleva el header **`correlationId`** (un UUID por mensaje), que ms-analitica escribe en todas las líneas de log de ese mensaje para seguirlo de punta a punta.

En `salon.citas.estado-actual`, el pipeline escribe un `EstadoCita` más pequeño: `citaId`, `estado` (el `tipo` del último evento) y `actualizadoEn` (el `timestamp` de ese evento).

### Consumer groups

Cada grupo lleva su propia posición (offset) en el tópico, así que todos reciben todos los mensajes sin interferir entre sí. Dentro de un grupo, Kafka reparte las particiones entre las instancias.

| Grupo | Quién | Lee |
|---|---|---|
| `analitica` | `@KafkaListener` de ms-analitica | `salon.citas.historial` |
| `salon-pipeline-app` | Kafka Streams de ms-analitica (su `application-id`) | `salon.citas.historial` |
| `carga-lento` | `SlowConsumer`, solo con el perfil `carga` | `salon.pruebas.carga` |

Con 2 instancias de ms-analitica, cada grupo reparte sus 3 particiones entre las 2 (por ejemplo 2 y 1). Si una instancia se detiene, Kafka hace un *rebalance* y la otra se queda con las 3.

### Offsets y lag

El **LAG** es cuántos mensajes le faltan a un grupo por procesar en una partición: **LAG = LOG-END-OFFSET − CURRENT-OFFSET**. Si crece sin bajar, el consumidor no da abasto.

```powershell
# Por terminal
docker exec kafka-1 kafka-consumer-groups --bootstrap-server kafka-1:29092 --describe --group analitica

# Por la API de ms-kafka-admin (la misma información, en JSON)
curl http://localhost:8084/v1/admin/groups/analitica
```

También se ve en Kafka UI (http://localhost:8090 → Consumers).

### Manejo de errores

La configuración está en [KafkaRetryConfig](ms-analitica/src/main/java/com/belleza/analitica/config/KafkaRetryConfig.java):

| Qué falla | Qué pasa |
|---|---|
| El evento no pasa la validación (`@Valid`: falta `eventoId`, `citaId`, `tipo` o `timestamp`) | Va directo a la DLT, sin reintentos: nunca va a funcionar |
| El JSON no se puede leer | `ErrorHandlingDeserializer` lo entrega al manejador de errores, que lo manda a la DLT sin reintentos. Sin él, el consumidor quedaría atascado en ese mensaje |
| `IllegalArgumentException` | Error no transitorio: directo a la DLT |
| Cualquier otro error (transitorio) | **4 reintentos** esperando **1 s, 2 s, 4 s y 8 s** (backoff exponencial, tope de 10 s por espera). Si sigue fallando, va a la DLT |

- **DLT:** los mensajes que fallaron definitivamente quedan en `salon.citas.historial.DLT`, en la misma partición y con headers `kafka_dlt-*` que dicen qué excepción hubo y de qué tópico, partición y offset venían. Un JSON roto se guarda con sus bytes originales.
- **Reintentos bloqueantes:** mientras espera para reintentar, ese consumidor no lee otros mensajes. Mantiene el orden por cita a costa de frenar el resto, y el backoff evita saturar a un servicio que ya está fallando.
- **Idempotencia:** cada `eventoId` procesado se guarda en la tabla `processed_messages` (H2, en `ms-analitica/data/`). Si el mismo mensaje llega dos veces, la segunda se ignora. El INSERT y el procesamiento van en una sola transacción: si el procesamiento falla, el reintento puede volver a procesarlo.
- **Pipeline de Streams:** un JSON roto se registra en el log y se salta (`LogAndContinueExceptionHandler`), para que no detenga el pipeline.

**Un fallo de Kafka no afecta la creación de citas.** Si Kafka no responde, el envío se rinde a los **3 s** (`max.block.ms=3000`) en vez de los 60 s por defecto, deja un `ERROR` en el log y la petición sigue: la cita ya está guardada, y la clienta recibe su respuesta normal, nunca un 500. RabbitMQ funciona igual. Fuera de local, la dirección de los brokers se indica con la variable `KAFKA_BOOTSTRAP_SERVERS`.

### ms-kafka-admin

[ms-kafka-admin](ms-kafka-admin) (puerto 8084) es una API REST para administrar Kafka con el `AdminClient`, protegida con el JWT de Cognito (solo el grupo **aprobadores**). Cada endpoint equivale a un comando de Kafka:

| Método | Ruta (`/v1/admin`) | Qué hace | Equivale a |
|---|---|---|---|
| `POST` | `/topics` | Crear un tópico con particiones, réplicas y configs | `kafka-topics --create` |
| `GET` | `/topics` | Listar tópicos (sin los internos `__...`) | `kafka-topics --list` |
| `GET` | `/topics/{nombre}` | Particiones (líder, réplicas, ISR) y configs | `kafka-topics --describe` |
| `PUT` | `/topics/{nombre}/config` | Cambiar configs (por ejemplo `retention.ms`) | `kafka-configs --alter` |
| `PUT` | `/topics/{nombre}/particiones` | Aumentar particiones (bajar → 400) | `kafka-topics --alter --partitions` |
| `DELETE` | `/topics/{nombre}` | Borrar un tópico (internos y del salón → 409) | `kafka-topics --delete` |
| `GET` | `/groups` | Consumer groups con su estado | `kafka-consumer-groups --list` |
| `GET` | `/groups/{id}` | Miembros y, por partición, offsets y LAG | `kafka-consumer-groups --describe` |

Los errores siguen el formato de ms-rabbit-admin: 400 (validación), 404 (no existe), 409 (ya existe o protegido) y 503 (Kafka no disponible). El detalle está en su [README](ms-kafka-admin/README.md).

### Casos de uso

- **Historial de cada cita:** todos los cambios de una cita, en orden y con fecha, para saber qué pasó y cuándo (auditoría y soporte).
- **Estado actual de cada cita:** `salon.citas.estado-actual` sirve como una tabla siempre al día. Un panel o un servicio nuevo puede leerla desde el principio y reconstruir el estado de todas las citas sin consultar la base de ms-reservas.
- **Analítica sin tocar el sistema de reservas:** ms-analitica procesa los eventos por su cuenta; si se cae o va lento, las reservas siguen funcionando y el procesamiento se pone al día después (eso es el LAG).
- **Servicios nuevos sin cambiar ms-reservas:** basta con crear otro consumer group sobre `salon.citas.historial`. Como Kafka guarda los mensajes 7 días, el nuevo servicio puede leer también eventos pasados.
- **Operación del clúster:** ms-kafka-admin y Kafka UI permiten revisar tópicos, cambiar retenciones, ampliar particiones y vigilar el lag sin entrar a los contenedores.

### Microservicios y puertos

| Servicio | Puerto | Rol en Kafka |
|---|---|---|
| ms-reservas | 8080 | **Productor** del historial |
| ms-notificaciones | 8081 | — (solo RabbitMQ) |
| ms-rabbit-admin | 8082 | — (solo RabbitMQ) |
| [ms-analitica](ms-analitica) | 8083 | **Consumidor** (`@KafkaListener`) y pipeline de **Kafka Streams** |
| [ms-kafka-admin](ms-kafka-admin) | 8084 | API REST de administración con el `AdminClient` |
| Kafka UI | 8090 | Interfaz web del clúster |
| Brokers | 9092, 9093, 9094 | Desde tu PC. Dentro de Docker: `kafka-N:29092` |
| ZooKeeper | 2181, 2182, 2183 | Desde tu PC. Dentro de Docker: `zookeeper-N:2181` |

### Cómo levantar todo en local (PowerShell)

```powershell
# 1. Clúster Kafka: 3 ZooKeeper + 3 brokers + Kafka UI
cd kafka
docker compose up -d
docker compose ps                  # deben quedar 7 contenedores "Up"
# Si un broker queda "Exited", espera 1 minuto y repite: docker compose up -d
#   - NodeExistsException: pasa al reiniciar el PC; ZooKeeper todavía recuerda la sesión vieja del broker
#   - "Timed out waiting for connection to Zookeeper": el broker arrancó antes de que el ensemble tuviera quórum
# Ver qué ZooKeeper es leader y cuáles follower:
#   docker exec zookeeper-1 bash -c "echo srvr | nc localhost 2181" | Select-String Mode

# 2. Tópicos (se puede ejecutar varias veces: --if-not-exists)
.\crear-topicos.ps1

# 3. (Opcional) RabbitMQ, para ver los dos a la vez
cd ..\rabbitmq
docker compose up -d

# 4. ms-analitica (consumidor + Kafka Streams)
cd ..\ms-analitica
.\mvnw.cmd spring-boot:run

# 5. ms-kafka-admin, en otra terminal (sin token SOLO para probar en local)
cd ..\ms-kafka-admin
$env:SPRING_PROFILES_ACTIVE="local-sin-seguridad"; .\mvnw.cmd spring-boot:run

# 6. Producir eventos reales sin Cognito ni PostgreSQL: crea y aprueba la cita 1 (H2 + token simulado)
cd ..
.\mvnw.cmd test "-Dtest=KafkaHistorialManualIT" "-Dsurefire.failIfNoSpecifiedTests=false"

# 7. Ver los mensajes en Kafka UI: http://localhost:8090 → Topics
```

### Demos

| Demo | Cómo se corre | Qué se ve |
|---|---|---|
| **Prueba de carga** | ms-analitica con `--spring.profiles.active=carga` y luego `curl -X POST "http://localhost:8083/api/carga?cantidad=5000"` | 5000 mensajes en ~0,5 s (lotes de 32 KB, `linger.ms` 20, compresión snappy). El LAG de `carga-lento` baja a ~65 msg/s: `kafka-consumer-groups --describe --group carga-lento` |
| **Manejo de errores** | ms-analitica con `--spring.profiles.active=demo-errores`. Se envían mensajes con `kafka-console-producer` (`parse.key=true`, `parse.headers=true`) | Válido → procesado. Repetido → "duplicado, se ignora". Inválido o JSON roto → DLT sin reintentos. `tipo: "SIMULAR_FALLO"` → 4 reintentos (1 s, 2 s, 4 s, 8 s) y luego DLT, con los headers `kafka_dlt-*` |
| **Consumer groups** | Dos instancias: `java -jar ms-analitica.jar --server.port=8083` y `--server.port=8084` (con ms-kafka-admin detenido: también usa el 8084). Cada una con su propio `--spring.kafka.streams.state-dir` | Las 3 particiones se reparten entre las 2 instancias ("partitions assigned/revoked"). Al detener una, la otra recupera las 3 |
| **Tolerancia de ZooKeeper** | `docker stop zookeeper-1`, revisar, y `docker start zookeeper-1` | Los 3 brokers siguen respondiendo y `kafka-topics --describe` funciona. Al volver, `zookeeper-1` entra como follower y se sincroniza |
| **ms-kafka-admin** | Perfil `local-sin-seguridad` y los ejemplos curl de su [README](ms-kafka-admin/README.md) | Crear, consultar, modificar y borrar tópicos; aumentar particiones (bajar → 400); `__consumer_offsets` → 409; LAG por partición, igual que `kafka-consumer-groups` |

### Detalles de implementación con Spring Boot 4

- **`spring-boot-starter-kafka`** en vez de `spring-kafka` solo: en Spring Boot 4 la autoconfiguración de Kafka está en un módulo aparte. Sin el starter, las propiedades `spring.kafka.*` se ignoran.
- **`JacksonJsonSerializer`, `JacksonJsonDeserializer` y `JacksonJsonSerde`**: reemplazan a `JsonSerializer`, `JsonDeserializer` y `JsonSerde`, que en `spring-kafka 4` están deprecados y usan Jackson 2. Los nuevos usan Jackson 3, el de Spring Boot 4.
- **`deserialization.exception.handler`** en Kafka Streams: reemplaza a `default.deserialization.exception.handler`, deprecada en Kafka Streams 4.
- **`--bootstrap-server kafka-1:29092`** en los scripts: con 3 brokers, dentro de un contenedor `localhost:9093` y `localhost:9094` no existen.
- **Trusted packages** limitados a los paquetes de ms-analitica, en vez de `"*"`: el deserializador solo crea objetos de las clases propias.

---

## Seguridad

| Capa | Qué hace | Dónde |
|---|---|---|
| **Login** | Cognito Hosted UI con **Authorization Code + PKCE (S256)**, `state` y `nonce`. Es un cliente público, sin secreto. | [auth.service.ts](frontend/src/app/auth/auth.service.ts), [cognito.tf](infra/cognito.tf) |
| **Scopes de la API** | El *resource server* `reservas` publica `reservas/citas` y `reservas/aprobaciones`. | [cognito.tf](infra/cognito.tf#L80) |
| **API Gateway** | Un authorizer JWT valida firma, issuer, audiencia y vigencia, y exige un **scope por ruta**: `reservas/citas` en `/v1/**` y `reservas/aprobaciones` en `/v1/aprobaciones/**` y `/v1/admin/**`. | [apigateway.tf](infra/apigateway.tf#L63) |
| **Microservicios** | Resource server de Spring Security. Valida el JWT de nuevo (issuer, `client_id`, `token_use=access`) y convierte `cognito:groups` en **roles** `ROLE_CLIENTES` / `ROLE_APROBADORES`. La clienta se identifica por el `sub` del token, nunca por un dato que envíe ella. | [ms-reservas SecurityConfig](src/main/java/com/belleza/reservas/config/SecurityConfig.java#L36), [ms-rabbit-admin SecurityConfig](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/config/SecurityConfig.java#L43) |
| **Front** | Guards por grupo, solo para la navegación. La autorización real está en el Gateway y en el backend. | [guards.ts](frontend/src/app/auth/guards.ts) |

Los scopes no dependen del grupo: cualquier usuaria del cliente puede pedirlos. Por eso el control **definitivo** es el rol que revisa cada microservicio. Por ejemplo, una clienta recibe **403** en `/v1/aprobaciones/**` y en `/v1/admin/**`.

---

## Cómo ejecutar

### En local
Requisitos: Docker Desktop, JDK 21, Node 22 y PostgreSQL local (solo para ms-reservas).

```powershell
# 1. Cluster RabbitMQ (3 nodos)
cd rabbitmq
Copy-Item .env.example .env          # cambia clave y cookie
docker compose up -d                 # espera los 3 "healthy"

# 2. Cluster Kafka (3 ZooKeeper + 3 brokers + Kafka UI) y sus tópicos
cd ..\kafka
docker compose up -d                 # deben quedar 7 contenedores "Up"; si un broker cae, espera 1 min y repite
.\crear-topicos.ps1

# 3. ms-notificaciones (consumidores de RabbitMQ)
cd ..\ms-notificaciones
.\mvnw.cmd spring-boot:run

# 4. ms-rabbit-admin (con token de Cognito; o el perfil local-sin-seguridad SOLO para probar)
cd ..\ms-rabbit-admin
.\mvnw.cmd spring-boot:run

# 5. ms-analitica (consumidor de Kafka + pipeline de Kafka Streams)
cd ..\ms-analitica
.\mvnw.cmd spring-boot:run

# 6. ms-kafka-admin (con token de Cognito; o el perfil local-sin-seguridad SOLO para probar)
cd ..\ms-kafka-admin
.\mvnw.cmd spring-boot:run

# 7. ms-reservas (raiz). Usa la base db_belleza_reserva en localhost:5432
cd ..
.\mvnw.cmd spring-boot:run

# 8. Front: config.json a partir del output de Terraform
cd frontend
npm ci
terraform -chdir="..\infra" output -raw config_frontend | Out-File -Encoding ascii public\config.json
npx ng serve                          # http://localhost:4200
```

En local, los microservicios leen el usuario y la clave de RabbitMQ desde `rabbitmq/.env`, y se conectan a `localhost:5672,5673,5674`. Los de Kafka se conectan a `localhost:9092,9093,9094`. El detalle de Kafka (tópicos, consumer groups, errores y demos) está en [Mensajería con Kafka](#mensajería-con-kafka).

**Tests:** los cinco microservicios corren con `./mvnw test` **sin** RabbitMQ, Kafka, Cognito ni PostgreSQL; ms-reservas usa H2. El front, con `npx ng test --watch=false`.

### En la nube (AWS Academy)
1. **Infraestructura:** copia [infra/terraform.tfvars.example](infra/terraform.tfvars.example) como `infra/terraform.tfvars`, que queda fuera de git, y completa los valores. Después:
   ```powershell
   terraform -chdir="infra" init
   terraform -chdir="infra" plan -out=plan.tfplan
   terraform -chdir="infra" apply plan.tfplan
   ```
   Se crean Cognito, API Gateway, ECS, ECR, RDS, Amplify y la **EC2 de RabbitMQ**. El *user data* de la EC2 clona el repositorio y levanta el cluster, ms-notificaciones y ms-rabbit-admin con `docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build`. Con `terraform -chdir="infra" output` ves la URL del panel de RabbitMQ, el comando SSH, `RABBITMQ_ADDRESSES` para ECS y la URL de la API de administración.
2. **Backend en ECS:** [scripts/publicar-ecs.ps1](scripts/publicar-ecs.ps1). El script compila, sube la imagen a ECR, despliega la última revisión de la task definition y vuelve a apuntar el API Gateway a la tarea nueva.
3. **Pipelines (GitHub Actions):** hay builds de los 5 microservicios y del front, más los deploys a ECS y Amplify desde `main`. Los secrets y variables que necesitan, y cómo renovar las credenciales del lab, están en [docs/PIPELINES.md](docs/PIPELINES.md).

---

## Requisitos de la evaluación → dónde se cumplen

### RabbitMQ

| Requisito | Dónde |
|---|---|
| **Nombres de exchanges, colas y routing keys centralizados** | ms-reservas: [application.properties](src/main/resources/application.properties#L49) · ms-notificaciones: [application.yml](ms-notificaciones/src/main/resources/application.yml#L22) (incluye DLX, DLQ y reintentos) · las clases los leen con `${...}` |
| **Beans `Queue`, `Exchange` y `Binding`** | [CitasRabbitConfig](ms-notificaciones/src/main/java/com/belleza/notificaciones/config/CitasRabbitConfig.java#L105): colas con `QueueBuilder.durable().quorum()`, [bindings](ms-notificaciones/src/main/java/com/belleza/notificaciones/config/CitasRabbitConfig.java#L139) y [bindings de las DLQ](ms-notificaciones/src/main/java/com/belleza/notificaciones/config/CitasRabbitConfig.java#L157) · productor: [RabbitProductorConfig](src/main/java/com/belleza/reservas/mensajeria/RabbitProductorConfig.java) |
| **Configuración de mensajería separada del negocio** | El servicio solo hace [`publishEvent`](src/main/java/com/belleza/reservas/service/CitaService.java#L65); RabbitMQ vive en el paquete [mensajeria/](src/main/java/com/belleza/reservas/mensajeria). En ms-notificaciones, la configuración está en [config/](ms-notificaciones/src/main/java/com/belleza/notificaciones/config) y los consumidores, aparte. |
| **`@RabbitListener` agrupados por dominio** | [notificacion/](ms-notificaciones/src/main/java/com/belleza/notificaciones/notificacion) · [aprobacion/](ms-notificaciones/src/main/java/com/belleza/notificaciones/aprobacion) · [comprobante/](ms-notificaciones/src/main/java/com/belleza/notificaciones/comprobante) · [dlq/](ms-notificaciones/src/main/java/com/belleza/notificaciones/dlq) · [saludo/](ms-notificaciones/src/main/java/com/belleza/notificaciones/saludo) |
| **ACK explícito y manejo de errores** | [ConsumoConAck](ms-notificaciones/src/main/java/com/belleza/notificaciones/evento/ConsumoConAck.java#L18) (tabla de decisiones, [reintentos con backoff](ms-notificaciones/src/main/java/com/belleza/notificaciones/evento/ConsumoConAck.java#L112)) · [ErrorTransitorio](ms-notificaciones/src/main/java/com/belleza/notificaciones/error/ErrorTransitorio.java) / [ErrorPermanente](ms-notificaciones/src/main/java/com/belleza/notificaciones/error/ErrorPermanente.java) · [ACK MANUAL y prefetch 1](ms-notificaciones/src/main/java/com/belleza/notificaciones/config/CitasRabbitConfig.java#L188) |
| **DLQ y logs de mensajes no entregados** | [DLX y DLQ](ms-notificaciones/src/main/java/com/belleza/notificaciones/config/CitasRabbitConfig.java#L157) · [DlqConsumidor](ms-notificaciones/src/main/java/com/belleza/notificaciones/dlq/DlqConsumidor.java) (`x-death`) · [configuración](ms-notificaciones/src/main/resources/application.yml#L45) |
| **Idempotencia y publisher confirms** | [RegistroEventosProcesados](ms-notificaciones/src/main/java/com/belleza/notificaciones/evento/RegistroEventosProcesados.java) · [ConfirmacionesRabbitConfig](src/main/java/com/belleza/reservas/mensajeria/ConfirmacionesRabbitConfig.java) · [propiedades](src/main/resources/application.properties#L42) |
| **API REST de administración** | [AdminController](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/controller/AdminController.java): 8 endpoints en `/v1/admin` (`POST /queues`, `DELETE /queues/{nombre}`, purge, exchanges, bindings) · [tabla de endpoints](ms-rabbit-admin/README.md) |
| **Lógica en un servicio dedicado (`RabbitAdminService`)** | [RabbitAdminService](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/service/RabbitAdminService.java): todo el uso de `RabbitAdmin` y la traducción de errores del broker a 404, 409, 502 y 503. El controller no conoce AMQP. |
| **Validación con DTO y anotaciones, errores claros** | [CrearColaRequest](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/dto/CrearColaRequest.java), [@NombreRabbit](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/dto/NombreRabbit.java), [BindingRequest](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/dto/BindingRequest.java) · [ManejadorErrores](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/exception/ManejadorErrores.java) (ProblemDetail con lista de campos) · [tests](ms-rabbit-admin/src/test/java/com/belleza/rabbitadmin/controller/AdminControllerValidacionTest.java) |
| **El backend valida el JWT del IDaaS** | [ms-reservas](src/main/java/com/belleza/reservas/config/SecurityConfig.java) · [ms-rabbit-admin](ms-rabbit-admin/src/main/java/com/belleza/rabbitadmin/config/SecurityConfig.java) · [scopes en el Gateway](infra/apigateway.tf#L63) |
| **Cluster RabbitMQ (≥ 2 nodos) con docker compose** | [rabbitmq/docker-compose.yml](rabbitmq/docker-compose.yml) (3 nodos), [rabbitmq.conf](rabbitmq/rabbitmq.conf), [override para la nube](rabbitmq/docker-compose.cloud.yml), [EC2 en Terraform](infra/ec2-rabbitmq.tf) |
| **Secretos fuera del repositorio (`.gitignore`)** | [.gitignore](.gitignore#L36) (`.env`, `*.tfvars`, `*.tfstate`, `.terraform/`, `*.tfplan`) · [frontend/.gitignore](frontend/.gitignore#L47) (`config.json`) · `.gitignore` propio en [ms-notificaciones](ms-notificaciones/.gitignore) y [ms-rabbit-admin](ms-rabbit-admin/.gitignore) · plantillas sin valores: [rabbitmq/.env.example](rabbitmq/.env.example), [infra/terraform.tfvars.example](infra/terraform.tfvars.example) |

### Kafka

| Requisito | Dónde |
|---|---|
| **Productores y consumidores con DTO** | Productor: [CitaHistorialPublicador](src/main/java/com/belleza/reservas/mensajeria/CitaHistorialPublicador.java) con el DTO [CitaHistorialEvento](src/main/java/com/belleza/reservas/mensajeria/CitaHistorialEvento.java) · consumidor: [CitaHistorialConsumidor](ms-analitica/src/main/java/com/belleza/analitica/historial/CitaHistorialConsumidor.java) con su propia copia del [DTO](ms-analitica/src/main/java/com/belleza/analitica/historial/CitaHistorialEvento.java) (validado con `@Valid`) · pipeline: [PipelineTopology](ms-analitica/src/main/java/com/belleza/analitica/streams/PipelineTopology.java) → [EstadoCita](ms-analitica/src/main/java/com/belleza/analitica/streams/EstadoCita.java) |
| **Cliente Kafka configurado** | `spring-boot-starter-kafka` en [ms-reservas](pom.xml) y [ms-analitica](ms-analitica/pom.xml) · productor en [application.properties](src/main/resources/application.properties) (3 brokers, `KAFKA_BOOTSTRAP_SERVERS`, serializadores String/JSON, `acks=all`, idempotencia, `max.block.ms`, batch/linger/snappy) · consumidor y Streams en [application.properties](ms-analitica/src/main/resources/application.properties) |
| **Consumer groups** | `analitica` ([CitaHistorialConsumidor](ms-analitica/src/main/java/com/belleza/analitica/historial/CitaHistorialConsumidor.java)), `salon-pipeline-app` (Kafka Streams) y `carga-lento` ([SlowConsumer](ms-analitica/src/main/java/com/belleza/analitica/carga/SlowConsumer.java)) · reparto de particiones entre 2 instancias y lag: [Consumer groups](#consumer-groups) y [Offsets y lag](#offsets-y-lag) |
| **Parámetros de los tópicos** | [crear-topicos.ps1](kafka/crear-topicos.ps1) / [.sh](kafka/crear-topicos.sh): particiones, factor de réplica, `cleanup.policy` (`delete` y `compact`), `retention.ms` y `min.insync.replicas` · retención por defecto del broker en [docker-compose.yml](kafka/docker-compose.yml) |
| **2 tópicos con 3 particiones y 3 réplicas** | `salon.citas.historial` y `salon.citas.estado-actual` (más la DLT y el de carga), todos 3×3: [crear-topicos.ps1](kafka/crear-topicos.ps1) · [tabla de tópicos](#tópicos) |
| **Manejo de errores** | [KafkaRetryConfig](ms-analitica/src/main/java/com/belleza/analitica/config/KafkaRetryConfig.java): validación, `ErrorHandlingDeserializer`, 4 reintentos con backoff exponencial (1/2/4/8 s), no reintentables y DLT `salon.citas.historial.DLT` · idempotencia: [ProcesadorHistorial](ms-analitica/src/main/java/com/belleza/analitica/historial/ProcesadorHistorial.java) + [processed_messages](ms-analitica/src/main/java/com/belleza/analitica/idempotencia/ProcessedMessage.java) · correlation ID en el MDC |
| **API REST de administración (ms-kafka-admin)** | [AdminController](ms-kafka-admin/src/main/java/com/belleza/kafkaadmin/controller/AdminController.java) (8 endpoints en `/v1/admin`) · [KafkaAdminService](ms-kafka-admin/src/main/java/com/belleza/kafkaadmin/service/KafkaAdminService.java) con el `AdminClient` · [ManejadorErrores](ms-kafka-admin/src/main/java/com/belleza/kafkaadmin/exception/ManejadorErrores.java) · [tests](ms-kafka-admin/src/test/java/com/belleza/kafkaadmin) · [README](ms-kafka-admin/README.md) |
| **docker-compose con ZooKeeper y brokers** | [kafka/docker-compose.yml](kafka/docker-compose.yml): ensemble de 3 ZooKeeper (tolera la caída de 1) y 3 brokers |
| **Kafka UI** | Servicio `kafka-ui` en [kafka/docker-compose.yml](kafka/docker-compose.yml), en http://localhost:8090 |
| **Kafka no afecta a RabbitMQ** | ms-reservas publica en los dos de forma independiente ([CitaService](src/main/java/com/belleza/reservas/service/CitaService.java)). Si Kafka falla, [CitaHistorialPublicador](src/main/java/com/belleza/reservas/mensajeria/CitaHistorialPublicador.java) solo registra el error (en 3 s como máximo) y la cita y el evento de RabbitMQ siguen igual · [test](src/test/java/com/belleza/reservas/mensajeria/CitaHistorialPublicadorTest.java) |

---

## Limitaciones conocidas
- **La idempotencia de ms-notificaciones vive en memoria:** se pierde al reiniciarlo y no se comparte entre réplicas. En producción iría en una base de datos o en Redis. (ms-analitica ya la guarda en una tabla, `processed_messages`.)
- **Kafka solo corre en local:** el clúster, ms-analitica y ms-kafka-admin no están desplegados en AWS. Para llevarlos a la nube haría falta un clúster Kafka alcanzable desde ECS y la variable `KAFKA_BOOTSTRAP_SERVERS` en la task definition de ms-reservas.
- **Tráfico sin cifrar detrás del Gateway:** entre el API Gateway y los servicios (ECS y EC2) el tráfico va por HTTP. Sin balanceador ni VPC Link, los puertos 8080 y 8082 están expuestos; los protege la validación del JWT en cada microservicio.
- **Contraseñas como variables de entorno:** las de base de datos y RabbitMQ llegan a ECS y a la EC2 así. Lo recomendable sería usar Secrets Manager o SSM Parameter Store, pero AWS Academy limita los roles disponibles.

## Más documentación
- [rabbitmq/README.md](rabbitmq/README.md): el cluster de 3 nodos, cómo verlo y la prueba de failover.
- [ms-notificaciones/README.md](ms-notificaciones/README.md): los consumidores y el ejemplo *Hello World*.
- [ms-rabbit-admin/README.md](ms-rabbit-admin/README.md): los endpoints, los bodies, los errores y ejemplos con curl.
- [ms-kafka-admin/README.md](ms-kafka-admin/README.md): los endpoints de administración de Kafka, los errores y ejemplos con curl.
- [docs/PIPELINES.md](docs/PIPELINES.md): los workflows de GitHub Actions, los secrets y cómo renovar las credenciales del lab.
- [docs/PIPELINES.md](docs/PIPELINES.md): los 6 workflows de GitHub Actions, sus secrets y variables.
- [frontend/README.md](frontend/README.md): los comandos de Angular CLI.


**Autora:** Katherine Cuestas Blanco · DSY1107 Desarrollo Cloud Native I · DUOC UC
