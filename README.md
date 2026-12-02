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
        ├─ 404 producto no encontrado → igual que sin stock: se confirma sin reintentar
        │
        └─ 200 reservado → 2. crea la orden ──► ms-ordenes  POST /api/v1/ordenes
                                                (con "id" = el mismo ordenId de la reserva)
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
| Producto inexistente (404 de inventario con `"error": "Producto no encontrado..."`) | Se confirma el mensaje | No |
| JSON inválido, aviso incompleto o `productoId` que no es UUID | Se descarta y se registra en el log | No |
| Error técnico (timeout, 5xx, servicio caído, otro 404) | Se reporta con `ReportBatchItemFailures` | Sí, luego DLQ |

Los mensajes malformados no se reintentan porque reintentar no los arregla. Un `404` de inventario solo se trata como producto inexistente si el cuerpo lo dice. Cualquier otro `404` (por ejemplo, una `MS_INVENTARIO_URL` mal configurada) se reintenta y termina en la DLQ, para que el error quede a la vista en vez de descartar avisos en silencio.

## Identificador de la orden

El `ordenId` se calcula de forma determinista como `UUID.nameUUIDFromBytes(comercioId + "|" + codigoPedido)`. Un mismo aviso reintentado produce siempre el mismo `ordenId`, por eso la reserva en inventario, la creación en ms-ordenes y la notificación a picking son idempotentes.

La Lambda envía ese `ordenId` como `id` al crear la orden, así **la reserva, la orden y picking comparten un solo id**. El operario puede confirmar el descuento de stock (`PATCH /api/v1/inventario/{productoId}/descuento`) con el id que ve en picking.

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

## Despliegue y prueba

La Lambda se despliega con Terraform desde `infra-bodeganube`, que toma el JAR de este repo.

1. Generar el JAR en este repo:

   ```bash
   mvn clean package
   ```

2. En `infra-bodeganube/terraform`, copiar `terraform.tfvars.example` a `terraform.tfvars` (no versionado) y completar las URLs de los microservicios. Luego aplicar:

   ```bash
   cd infra-bodeganube/terraform
   terraform init
   terraform plan
   terraform apply
   ```

   `lambda_jar_path` apunta por defecto a `../../lambda-bodeganube-webhook/target/lambda-bodeganube-webhook.jar`. Si el repo está en otra carpeta, hay que ajustar esa variable.

3. Probar el flujo completo enviando un aviso al webhook. La URL pública del API Gateway la entrega Terraform:

   ```bash
   export WEBHOOK_URL=$(terraform output -raw webhook_ventas_url)
   ```

   Luego, enviar el aviso a `POST /webhook/ventas`:

   ```bash
   curl -i -X POST "$WEBHOOK_URL/webhook/ventas" \
     -H "Content-Type: application/json" \
     -d '{"codigoPedido":"PED-TEST-1","comercioId":"COM-01","items":[{"productoId":"<uuid-de-un-producto>","cantidad":1}]}'
   ```

   La respuesta debe ser `200`, y la Lambda procesa el mensaje de forma asíncrona.

4. Revisar el resultado:
   - Logs de la Lambda en CloudWatch (`/aws/lambda/lambda-bodeganube-webhook`).
   - La cola `bodeganube-avisos-venta` debe quedar vacía, y la DLQ `bodeganube-avisos-venta-dlq` debe estar en 0 mensajes.
   - La orden debe aparecer en `GET /api/v1/ordenes` de ms-ordenes con estado `LISTA_PARA_PICKING`.

Las pruebas unitarias y de integración se ejecutan con `mvn -B verify`, como se indicó arriba.
