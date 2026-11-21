package cl.duoc.lambda_webhook;

import cl.duoc.lambda_webhook.AvisoVenta.ItemAviso;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProcesadorAvisoTest {

    private static final String PRODUCTO = "7f1c2a3e-1111-4a2b-9c3d-000000000001";

    private static AvisoVenta aviso(String codigo) {
        return new AvisoVenta(codigo, "COM-001", List.of(new ItemAviso(PRODUCTO, 2)));
    }

    /** Inventario falso: responde según la configuración y registra las llamadas. */
    static class InventarioFalso implements InventarioPort {
        InventarioPort.ResultadoReserva resultado = ResultadoReserva.RESERVADO;
        RuntimeException error;
        final List<UUID> reservas = new ArrayList<>();
        final List<UUID> liberaciones = new ArrayList<>();

        @Override
        public ResultadoReserva reservar(UUID ordenId, List<ItemAviso> items) {
            reservas.add(ordenId);
            if (error != null) throw error;
            return resultado;
        }

        @Override
        public void liberar(UUID ordenId) {
            liberaciones.add(ordenId);
        }
    }

    /** Órdenes falsas: responde según la configuración. */
    static class OrdenesFalsas implements OrdenesPort {
        OrdenesPort.ResultadoCreacion resultado = ResultadoCreacion.CREADA;
        RuntimeException error;
        int llamadas = 0;

        @Override
        public ResultadoCreacion crear(AvisoVenta aviso) {
            llamadas++;
            if (error != null) throw error;
            return resultado;
        }
    }

    @Test
    void creaLaOrdenCuandoHayStock() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();

        var r = new ProcesadorAviso(inv, ord).procesar(aviso("PED-1"));

        assertEquals(ProcesadorAviso.Resultado.CREADA, r);
        assertEquals(1, ord.llamadas);
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void sinStockNoCreaOrdenNiLibera() {
        InventarioFalso inv = new InventarioFalso();
        inv.resultado = InventarioPort.ResultadoReserva.SIN_STOCK;
        OrdenesFalsas ord = new OrdenesFalsas();

        var r = new ProcesadorAviso(inv, ord).procesar(aviso("PED-2"));

        assertEquals(ProcesadorAviso.Resultado.SIN_STOCK, r);
        assertEquals(0, ord.llamadas);
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void ordenDuplicadaNoLiberaLaReserva() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        ord.resultado = OrdenesPort.ResultadoCreacion.YA_EXISTE;

        var r = new ProcesadorAviso(inv, ord).procesar(aviso("PED-3"));

        assertEquals(ProcesadorAviso.Resultado.YA_EXISTE, r);
        assertTrue(inv.liberaciones.isEmpty());
    }

    @Test
    void falloAlCrearOrdenLiberaLaReservaYPropaga() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        ord.error = new FalloTecnicoException("ms-ordenes caído");

        var procesador = new ProcesadorAviso(inv, ord);
        assertThrows(FalloTecnicoException.class, () -> procesador.procesar(aviso("PED-4")));

        assertEquals(1, inv.liberaciones.size());
        assertEquals(inv.reservas.get(0), inv.liberaciones.get(0));
    }

    @Test
    void mismoAvisoGeneraMismoOrdenId() {
        InventarioFalso inv = new InventarioFalso();
        OrdenesFalsas ord = new OrdenesFalsas();
        var procesador = new ProcesadorAviso(inv, ord);

        procesador.procesar(aviso("PED-5"));
        procesador.procesar(aviso("PED-5"));

        assertEquals(inv.reservas.get(0), inv.reservas.get(1));
    }
}
