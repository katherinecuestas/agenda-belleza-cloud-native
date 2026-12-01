# Crea los tópicos de Kafka del salón (comandos de la guía 3.2.1), dentro del contenedor kafka-1
# Uso (en kafka/, con los 3 brokers arriba): .\crear-topicos.ps1
# --if-not-exists: se puede ejecutar varias veces sin error
# 3 particiones: hasta 3 consumidores de un grupo en paralelo (guía 3.3.1)
# Réplica 3: una copia en cada broker (guía 3.3.1)
# min.insync.replicas=2: con RF=3 y min.insync=2, se tolera la caída de 1 broker sin perder mensajes (guía 3.3.1)
#   (con acks=all, el productor solo recibe OK si al menos 2 réplicas tienen el mensaje)
# Key de los mensajes = id de la cita: mismo orden por cita y una "fila" por cita en el compact

# Si un comando falla, el script se detiene
function Test-Paso($paso) {
    if ($LASTEXITCODE -ne 0) { Write-Host "ERROR en: $paso"; exit $LASTEXITCODE }
}

# Dentro del contenedor se usa la dirección interna kafka-1:29092. La guía 3.2.1 usa localhost:9092
# porque tiene 1 solo broker; con 3, "localhost:909X" de los otros brokers no existe dentro del contenedor.
# Tópico 1: historial (timeline) de cada cita. delete: borra por tiempo, 7 días = 604800000 ms (guía 3.3.1)
docker exec kafka-1 kafka-topics --create --if-not-exists `
    --topic salon.citas.historial `
    --bootstrap-server kafka-1:29092 `
    --partitions 3 --replication-factor 3 `
    --config cleanup.policy=delete --config retention.ms=604800000 `
    --config min.insync.replicas=2
Test-Paso "crear salon.citas.historial"

# Tópico 2: estado actual de cada cita. compact: guarda solo el último valor de cada key (guía 3.3.1)
docker exec kafka-1 kafka-topics --create --if-not-exists `
    --topic salon.citas.estado-actual `
    --bootstrap-server kafka-1:29092 `
    --partitions 3 --replication-factor 3 `
    --config cleanup.policy=compact `
    --config min.insync.replicas=2
Test-Paso "crear salon.citas.estado-actual"

# Tópico 3: pruebas de carga (perfil "carga" de ms-analitica, guía 3.3.2). Sin config propia:
# usa la retención por defecto del broker (7 días / 50MB por partición)
docker exec kafka-1 kafka-topics --create --if-not-exists `
    --topic salon.pruebas.carga `
    --bootstrap-server kafka-1:29092 `
    --partitions 3 --replication-factor 3
Test-Paso "crear salon.pruebas.carga"

# Tópico 4: Dead Letter Topic del historial (guía 3.3.3). Aquí llegan los mensajes que fallaron
# definitivamente (inválidos, JSON roto o error tras 3 reintentos), con headers que explican el error
docker exec kafka-1 kafka-topics --create --if-not-exists `
    --topic salon.citas.historial.DLT `
    --bootstrap-server kafka-1:29092 `
    --partitions 3 --replication-factor 3 `
    --config min.insync.replicas=2
Test-Paso "crear salon.citas.historial.DLT"

# Verificar: particiones, líder, réplicas e ISR de cada tópico (guía 3.2.1)
docker exec kafka-1 kafka-topics --describe --topic salon.citas.historial --bootstrap-server kafka-1:29092
Test-Paso "describe salon.citas.historial"
docker exec kafka-1 kafka-topics --describe --topic salon.citas.estado-actual --bootstrap-server kafka-1:29092
Test-Paso "describe salon.citas.estado-actual"
docker exec kafka-1 kafka-topics --describe --topic salon.pruebas.carga --bootstrap-server kafka-1:29092
Test-Paso "describe salon.pruebas.carga"
docker exec kafka-1 kafka-topics --describe --topic salon.citas.historial.DLT --bootstrap-server kafka-1:29092
Test-Paso "describe salon.citas.historial.DLT"
