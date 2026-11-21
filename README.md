# lambda-bodeganube-webhook

Función AWS Lambda que procesa de forma asíncrona los avisos de venta encolados en Amazon SQS.

**Versión actual: 1.0.0**

## Tecnologías

- Java 21
- AWS Lambda (`aws-lambda-java-core`, `aws-lambda-java-events`)
- Jackson (lectura del mensaje)
- Amazon SQS (trigger) + DLQ
- JUnit 5 (pruebas)

## Flujo (orquestación secuencial)

```
Amazon API Gateway → Amazon SQS (bodeganube-avisos-venta) → AWS Lambda

AWS Lambda
   1. reserva stock  ──► ms-inventario   POST /inventario/reservar
        │
        ├─ 409 sin stock → resultado de negocio: no se crea la orden,
        │                  se confirma el mensaje SQS (no reintenta, no va a DLQ)
        │
        └─ 200 reservado → 2. crea la orden ──► ms-ordenes   POST /ordenes
                 │
                 ├─ 201 creada          → OK
                 ├─ 409 ya existe       → OK (aviso reintentado, no se duplica)
                 └─ error técnico       → compensa: DELETE /inventario/reservas/{ordenId}
                                          y el mensaje vuelve a SQS

DLQ (bodeganube-avisos-venta-dlq) ← solo fallos técnicos, tras agotar reintentos
```

## Formato del mensaje SQS

El cuerpo del mensaje debe ser JSON con esta forma:

```json
{
  "codigoPedido": "PED-1001",
  "comercioId": "COM-001",
  "items": [
    { "productoId": "7f1c2a3e-1111-4a2b-9c3d-000000000001", "cantidad": 2 }
  ]
}
```

- `codigoPedido`, `comercioId` e `items` son obligatorios. `items` debe tener al menos un elemento con `cantidad` mayor a 0.
- `productoId` debe ser un UUID válido.
- Los campos adicionales se ignoran: si el canal externo agrega campos nuevos, el aviso sigue procesándose.

## Reglas de reintento

| Caso | Resultado | Se reintenta |
|---|---|---|
| Procesado (creado o ya existente) | Se confirma el mensaje | No |
| Sin stock (409 de inventario) | Se confirma el mensaje | No |
| JSON inválido, aviso incompleto o `productoId` que no es UUID | Se descarta y se registra en el log | No |
| Error técnico (timeout, 5xx, servicio caído) | Se reporta con `ReportBatchItemFailures` | Sí, luego DLQ |

Los mensajes malformados no se reintentan porque reintentar no los arregla.

## Identificador de la orden

El `ordenId` se calcula de forma determinista como `UUID.nameUUIDFromBytes(comercioId + "|" + codigoPedido)`. Un mismo aviso reintentado produce siempre el mismo `ordenId`, por eso la reserva en inventario y la creación en ms-ordenes son idempotentes.

## Compensación y limitación conocida

Si la creación de la orden falla por error técnico, la Lambda intenta liberar la reserva con `DELETE /inventario/reservas/{ordenId}`.

**Deuda técnica:** si esa liberación también falla, el stock queda reservado. El reintento de SQS volverá a reservar (la operación es idempotente) y, si la orden se crea, el stock queda correctamente asociado. Pero si el mensaje termina en la DLQ, la reserva queda huérfana: hoy no existe un proceso automático que la libere. Se debe revisar la DLQ manualmente o implementar un proceso de conciliación.

## Variables de entorno

```env
MS_INVENTARIO_URL=http://<host-ms-inventario>:8083
MS_ORDENES_URL=http://<host-ms-ordenes>:8082
```

Las URLs se leen al iniciar la función. En producción apuntan a los servicios dentro de la VPC.

## Pruebas

```bash
mvn -B verify
```

Incluyen:
- `ProcesadorAvisoTest`: reglas de orquestación, compensación e idempotencia.
- `WebhookProcesarHandlerTest`: reglas de reintento por tipo de mensaje.
- `HttpClientsTest`: rutas, métodos, body y códigos de respuesta de ms-inventario y ms-ordenes, contra un servidor HTTP local.

## Build

```bash
mvn clean package
```

Genera `target/lambda-bodeganube-webhook.jar`, con las dependencias incluidas (plugin shade), listo para subir como código de la función Lambda. El handler es `cl.duoc.lambda_webhook.WebhookProcesarHandler::handleRequest`.
