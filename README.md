# lambda-bodeganube-webhook

Función AWS Lambda que procesa de forma asíncrona los avisos de venta encolados en Amazon SQS y orquesta la reserva de stock, la creación de la orden y la notificación al servicio de picking.

**Versión actual: 1.0.0**

## Tecnologías

- Java 21
- AWS Lambda (`aws-lambda-java-core`, `aws-lambda-java-events`)
- Jackson (lectura del mensaje)
- Amazon SQS (trigger) + DLQ
- JUnit 5 (pruebas)

## Flujo (orquestación secuencial)

```
Shopify → Amazon API Gateway (POST /webhook/ventas, integración directa a SQS)
        → Amazon SQS (bodeganube-avisos-venta) → AWS Lambda

AWS Lambda
   1. reserva stock   ──► ms-inventario  POST /api/v1/inventario/reservar
        │
        ├─ 409 sin stock → resultado de negocio: no se crea la orden,
        │                  se confirma el mensaje SQS (no reintenta, no va a DLQ)
        │
        └─ 200 reservado → 2. crea la orden ──► ms-ordenes  POST /api/v1/ordenes
                 │
                 ├─ 201 creada     → continúa al paso 3
                 ├─ 200 ya existe  → continúa al paso 3 (aviso reintentado, no se duplica)
                 └─ error técnico  → compensa: DELETE /api/v1/inventario/reservas/{ordenId}
                                     y el mensaje vuelve a SQS
                          │
                          3. notifica a picking ──► ms-picking  POST /api/v1/picking/ordenes
                                 ├─ 200/201 notificada → OK
                                 ├─ 409 ya existe      → OK (no se duplica)
                                 └─ error técnico      → el mensaje vuelve a SQS (sin compensar,
                                                         el reintento completo es seguro)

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
| Procesado (orden creada o ya existente, y picking notificado) | Se confirma el mensaje | No |
| Sin stock (409 de inventario) | Se confirma el mensaje | No |
| JSON inválido, aviso incompleto o `productoId` que no es UUID | Se descarta y se registra en el log | No |
| Error técnico (timeout, 5xx, servicio caído) | Se reporta con `ReportBatchItemFailures` | Sí, luego DLQ |

Los mensajes malformados no se reintentan porque reintentar no los arregla.

## Identificador de la orden

El `ordenId` se calcula de forma determinista como `UUID.nameUUIDFromBytes(comercioId + "|" + codigoPedido)`. Un mismo aviso reintentado produce siempre el mismo `ordenId`, por eso la reserva en inventario, la creación en ms-ordenes y la notificación a picking son idempotentes.

## Compensación y limitaciones conocidas

Si la creación de la orden falla por error técnico, la Lambda intenta liberar la reserva con `DELETE /api/v1/inventario/reservas/{ordenId}`.

- **Deuda técnica de compensación:** si esa liberación también falla, el stock queda reservado. El reintento de SQS volverá a reservar (la operación es idempotente) y, si la orden se crea, el stock queda correctamente asociado. Pero si el mensaje termina en la DLQ, la reserva queda huérfana: hoy no existe un proceso automático que la libere. Se debe revisar la DLQ manualmente o implementar un proceso de conciliación.
- **Mapeo SKU → UUID pendiente:** Shopify identifica los productos por SKU, mientras que la Lambda espera `productoId` en formato UUID. Hoy no existe el mapeo, por lo que el flujo se probó con avisos en el formato interno.
- **Formato de Shopify no transformado:** API Gateway no transforma el cuerpo de la petición, así que el JSON original de Shopify no es compatible con el formato anterior sin una capa de transformación.

## Variables de entorno

```env
MS_INVENTARIO_URL=http://<host-ms-inventario>:8083
MS_ORDENES_URL=http://<host-ms-ordenes>:8082
MS_PICKING_URL=http://<host-ms-picking>:8084
```

Las URLs se leen al iniciar la función. En la configuración actual de la Lambda, `terraform` las toma desde `terraform.tfvars` de `infra-bodeganube`.

## Pruebas

```bash
mvn -B verify
```

Incluyen:
- `ProcesadorAvisoTest`: reglas de orquestación, compensación e idempotencia.
- `WebhookProcesarHandlerTest`: reglas de reintento por tipo de mensaje.
- `HttpClientsTest`: rutas, métodos, body y códigos de respuesta de los clientes HTTP, contra un servidor HTTP local.

## Build

```bash
mvn clean package
```

Genera `target/lambda-bodeganube-webhook.jar`, con las dependencias incluidas (plugin shade), listo para subir como código de la función Lambda. El handler es `cl.duoc.lambda_webhook.WebhookProcesarHandler::handleRequest`.
