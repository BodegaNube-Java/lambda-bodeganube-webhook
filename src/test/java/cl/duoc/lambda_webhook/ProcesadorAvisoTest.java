package cl.duoc.lambda_webhook;

import cl.duoc.lambda_webhook.AvisoVenta.ItemAviso;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProcesadorAvisoTest {

    private static final String PRODUCTO = "7f1c2a3e-1111-4a2b-9c3d-000000000001";
    private static final String ORDEN_ID = "9d2e0000-0000-4000-8000-00000000abcd";

    private static AvisoVenta aviso(String codigo) {
        return new AvisoVenta(codigo, "COM-001", List.of(new ItemAviso(PRODUCTO, 2)));
    }

    static class InventarioFalso implements InventarioPort {
        InventarioPort.ResultadoReserva resultado = ResultadoReserva.RESERVADO;
        final List<UUID> reservas = new ArrayList<>();
        final List<UUID> liberaciones = new ArrayList<>();

        @Override
        public ResultadoReserva reservar(UUID ordenId, List<ItemAviso> items) {
            reservas.add(ordenId);
            return resultado;
        }

        @Override
        public void liberar(UUID ordenId) {
            liberaciones.add(ordenId);
        }
    }

    static class OrdenesFalsas implements OrdenesPort {
        OrdenesPort.ResultadoCreacion resultado = ResultadoCreacion.CREADA;
        RuntimeException error;
        int llamadas = 0;
        final List<UUID> idsRecibidos = new ArrayList<>();

        @Override
        public OrdenCreada crear(UUID ordenId, AvisoVenta aviso) {
            llamadas++;
            idsRecibidos.add(ordenId);
            if (error != null) throw error;
            return new OrdenCreada(resultado, ORDEN_ID);
        }
    }

    static class PickingFalso implements PickingPort {
        RuntimeException error;
        final List<String> notificadas = new ArrayList<>();

        @Override
        public void notificar(String ordenId, String comercioId) {
            if (error != null) throw error;
            notificadas.add(ordenId + "|" + comercioId);
        }
    }

    @Test
    void creaLaOrdenNotificaAPickingYNoLibera() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        PickingFalso pick = new PickingFalso();

        var r = new ProcesadorAviso(inv, ord, pick).procesar(aviso("PED-1"));

        assertEquals(ProcesadorAviso.Resultado.CREADA, r);
        assertEquals(1, ord.llamadas);
        assertEquals(List.of(ORDEN_ID + "|COM-001"), pick.notificadas);
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void sinStockNoCreaOrdenNiNotificaNiLibera() {
        InventarioFalso inv = new InventarioFalso();
        inv.resultado = InventarioPort.ResultadoReserva.SIN_STOCK;
        OrdenesFalsas ord = new OrdenesFalsas();
        PickingFalso pick = new PickingFalso();

        var r = new ProcesadorAviso(inv, ord, pick).procesar(aviso("PED-2"));

        assertEquals(ProcesadorAviso.Resultado.SIN_STOCK, r);
        assertEquals(0, ord.llamadas);
        assertTrue(pick.notificadas.isEmpty());
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void laOrdenSeCreaConElMismoOrdenIdDeLaReserva() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();

        new ProcesadorAviso(inv, ord, new PickingFalso()).procesar(aviso("PED-7"));

        assertEquals(inv.reservas.get(0), ord.idsRecibidos.get(0));
    }

    @Test
    void productoInexistenteNoCreaOrdenNiLibera() {
        InventarioFalso inv = new InventarioFalso();
        inv.resultado = InventarioPort.ResultadoReserva.PRODUCTO_INEXISTENTE;
        OrdenesFalsas ord = new OrdenesFalsas();
        PickingFalso pick = new PickingFalso();

        var r = new ProcesadorAviso(inv, ord, pick).procesar(aviso("PED-8"));

        assertEquals(ProcesadorAviso.Resultado.PRODUCTO_INEXISTENTE, r);
        assertEquals(0, ord.llamadas);
        assertTrue(pick.notificadas.isEmpty());
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void ordenExistenteIgualNotificaAPicking() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        ord.resultado = OrdenesPort.ResultadoCreacion.YA_EXISTE;
        PickingFalso pick = new PickingFalso();

        var r = new ProcesadorAviso(inv, ord, pick).procesar(aviso("PED-3"));

        assertEquals(ProcesadorAviso.Resultado.YA_EXISTE, r);
        assertEquals(1, pick.notificadas.size());
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void falloAlCrearOrdenLiberaLaReservaYPropaga() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        ord.error = new FalloTecnicoException("ms-ordenes caído");
        PickingFalso pick = new PickingFalso();

        var procesador = new ProcesadorAviso(inv, ord, pick);
        assertThrows(FalloTecnicoException.class, () -> procesador.procesar(aviso("PED-4")));

        assertEquals(1, inv.liberaciones.size());
        assertEquals(inv.reservas.get(0), inv.liberaciones.get(0));
        assertTrue(pick.notificadas.isEmpty());
    }

    @Test
    void falloAlNotificarPickingPropagaSinLiberarStock() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        PickingFalso pick = new PickingFalso();
        pick.error = new FalloTecnicoException("ms-picking caído");

        var procesador = new ProcesadorAviso(inv, ord, pick);
        assertThrows(FalloTecnicoException.class, () -> procesador.procesar(aviso("PED-6")));

        assertEquals(1, ord.llamadas);
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void mismoAvisoGeneraMismoOrdenId() {
        InventarioFalso inv = new InventarioFalso();
        var procesador = new ProcesadorAviso(inv, new OrdenesFalsas(), new PickingFalso());

        procesador.procesar(aviso("PED-5"));
        procesador.procesar(aviso("PED-5"));

        assertEquals(inv.reservas.get(0), inv.reservas.get(1));
    }
}
