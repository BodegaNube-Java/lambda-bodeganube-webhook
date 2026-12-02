package cl.duoc.lambda_webhook;

import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WebhookProcesarHandlerTest {

    private static final String PRODUCTO = "7f1c2a3e-1111-4a2b-9c3d-000000000001";
    private final ObjectMapper mapper = WebhookProcesarHandler.crearMapper();

    private static SQSMessage mensaje(String id, String body) {
        SQSMessage m = new SQSMessage();
        m.setMessageId(id);
        m.setBody(body);
        return m;
    }

    private static SQSEvent evento(SQSMessage... mensajes) {
        SQSEvent e = new SQSEvent();
        e.setRecords(List.of(mensajes));
        return e;
    }

    /** Procesador que siempre responde según un resultado fijo o lanza un error. */
    private WebhookProcesarHandler handlerCon(RuntimeException error) {
        InventarioPort inv = new InventarioPort() {
            public ResultadoReserva reservar(java.util.UUID id, List<AvisoVenta.ItemAviso> items) {
                if (error != null) throw error;
                return ResultadoReserva.RESERVADO;
            }
            public void liberar(java.util.UUID id) { }
        };
        OrdenesPort ord = (ordenId, aviso) -> new OrdenesPort.OrdenCreada(OrdenesPort.ResultadoCreacion.CREADA, "orden-1");
        PickingPort pick = (ordenId, comercioId) -> { };
        return new WebhookProcesarHandler(new ProcesadorAviso(inv, ord, pick), mapper);
    }

    @Test
    void mensajeValidoNoGeneraFallos() {
        String body = "{\"codigoPedido\":\"PED-1\",\"comercioId\":\"COM-1\",\"items\":[{\"productoId\":\"" + PRODUCTO + "\",\"cantidad\":1}]}";

        var r = handlerCon(null).handleRequest(evento(mensaje("m1", body)), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
    }

    @Test
    void camposDesconocidosNoDescartanElAviso() {
        var ordenes = new java.util.concurrent.atomic.AtomicInteger();
        InventarioPort inv = new InventarioPort() {
            public ResultadoReserva reservar(java.util.UUID id, List<AvisoVenta.ItemAviso> items) {
                return ResultadoReserva.RESERVADO;
            }
            public void liberar(java.util.UUID id) { }
        };
        OrdenesPort ord = (ordenId, aviso) -> {
            ordenes.incrementAndGet();
            return new OrdenesPort.OrdenCreada(OrdenesPort.ResultadoCreacion.CREADA, "orden-6");
        };
        PickingPort pick = (ordenId, comercioId) -> { };
        var handler = new WebhookProcesarHandler(new ProcesadorAviso(inv, ord, pick), mapper);
        String body = "{\"codigoPedido\":\"PED-6\",\"comercioId\":\"COM-1\",\"campoNuevo\":\"x\",\"items\":[{\"productoId\":\"" + PRODUCTO + "\",\"cantidad\":1}]}";

        var r = handler.handleRequest(evento(mensaje("m6", body)), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
        assertEquals(1, ordenes.get());
    }

    @Test
    void jsonInvalidoSeDescartaSinReintento() {
        var r = handlerCon(null).handleRequest(evento(mensaje("m2", "{no es json")), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
    }

    @Test
    void avisoIncompletoSeDescartaSinReintento() {
        var r = handlerCon(null).handleRequest(evento(mensaje("m3", "{\"codigoPedido\":\"PED-3\"}")), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
    }

    @Test
    void falloTecnicoSeReportaParaReintento() {
        String body = "{\"codigoPedido\":\"PED-4\",\"comercioId\":\"COM-1\",\"items\":[{\"productoId\":\"" + PRODUCTO + "\",\"cantidad\":1}]}";

        var r = handlerCon(new FalloTecnicoException("timeout")).handleRequest(evento(mensaje("m4", body)), null);

        assertEquals(1, r.getBatchItemFailures().size());
        assertEquals("m4", r.getBatchItemFailures().get(0).getItemIdentifier());
    }
}
