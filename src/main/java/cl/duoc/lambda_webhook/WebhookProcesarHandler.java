package cl.duoc.lambda_webhook;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Handler de AWS Lambda para los avisos de venta encolados en SQS.
 *
 * Reglas de reintento (ReportBatchItemFailures):
 *  - Mensaje malformado o sin stock: se confirma (no se reintenta, no va a DLQ).
 *  - Fallo técnico: se reporta como fallido y SQS lo reintenta; tras agotar
 *    los reintentos, va a la DLQ bodeganube-avisos-venta-dlq.
 */
public class WebhookProcesarHandler implements RequestHandler<SQSEvent, SQSBatchResponse> {

    private final ProcesadorAviso procesador;
    private final ObjectMapper mapper;

    /**
     * Mapper tolerante: si el canal externo agrega campos nuevos al webhook, el aviso
     * no se descarta por eso. Lo que sí falla es un JSON inválido o un aviso incompleto.
     */
    public static ObjectMapper crearMapper() {
        return new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    /** Constructor usado por AWS Lambda: lee las URLs de los servicios desde el entorno. */
    public WebhookProcesarHandler() {
        this.mapper = crearMapper();
        this.procesador = new ProcesadorAviso(
                HttpInventarioClient.desdeEntorno(mapper),
                HttpOrdenesClient.desdeEntorno(mapper),
                HttpPickingClient.desdeEntorno(mapper));
    }

    /** Constructor para pruebas o inyección de dependencias. */
    public WebhookProcesarHandler(ProcesadorAviso procesador, ObjectMapper mapper) {
        this.procesador = procesador;
        this.mapper = mapper;
    }

    @Override
    public SQSBatchResponse handleRequest(SQSEvent event, Context context) {
        List<SQSBatchResponse.BatchItemFailure> fallos = new ArrayList<>();

        for (SQSMessage mensaje : event.getRecords()) {
            try {
                AvisoVenta aviso = mapper.readValue(mensaje.getBody(), AvisoVenta.class);
                if (!aviso.esValido()) {
                    log(context, "Mensaje inválido, se descarta sin reintento: " + mensaje.getMessageId());
                    continue;
                }
                ProcesadorAviso.Resultado r = procesador.procesar(aviso);
                log(context, "Aviso " + aviso.codigoPedido() + " -> " + r);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException e) {
                // JSON inválido o productoId que no es UUID: reintentar no lo arregla.
                log(context, "Mensaje malformado, se descarta: " + mensaje.getMessageId() + " (" + e.getMessage() + ")");
            } catch (FalloTecnicoException e) {
                log(context, "Fallo técnico, se reintenta: " + mensaje.getMessageId() + " (" + e.getMessage() + ")");
                fallos.add(new SQSBatchResponse.BatchItemFailure(mensaje.getMessageId()));
            }
        }

        return new SQSBatchResponse(fallos);
    }

    private static void log(Context context, String texto) {
        if (context != null && context.getLogger() != null) {
            context.getLogger().log(texto + "\n");
        } else {
            System.out.println(texto);
        }
    }
}
