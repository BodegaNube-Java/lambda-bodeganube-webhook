package cl.duoc.lambda_webhook;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Orquestación del aviso de venta:
 *  1. reserva stock en ms-inventario (idempotente por ordenId);
 *  2. crea la orden en ms-ordenes con el mismo ordenId (idempotente por codigoPedido + comercioId);
 *  3. notifica la orden a ms-picking-service (idempotente por ordenId de ms-ordenes).
 * Si el paso 2 falla por error técnico, libera la reserva (compensación).
 * Si el paso 3 falla, NO libera: la orden ya existe y el reintento completo es seguro.
 */
public class ProcesadorAviso {

    public enum Resultado { CREADA, SIN_STOCK, PRODUCTO_INEXISTENTE, YA_EXISTE }

    private final InventarioPort inventario;
    private final OrdenesPort ordenes;
    private final PickingPort picking;

    public ProcesadorAviso(InventarioPort inventario, OrdenesPort ordenes, PickingPort picking) {
        this.inventario = inventario;
        this.ordenes = ordenes;
        this.picking = picking;
    }

    public Resultado procesar(AvisoVenta aviso) {
        UUID ordenId = ordenIdPara(aviso);

        // Sin stock o producto inexistente: resultado de negocio, no se crea la orden
        switch (inventario.reservar(ordenId, aviso.items())) {
            case SIN_STOCK -> { return Resultado.SIN_STOCK; }
            case PRODUCTO_INEXISTENTE -> { return Resultado.PRODUCTO_INEXISTENTE; }
            case RESERVADO -> { }
        }

        OrdenesPort.OrdenCreada orden;
        try {
            // Mismo ordenId de la reserva: así el descuento en inventario calza con la orden
            orden = ordenes.crear(ordenId, aviso);
        } catch (FalloTecnicoException e) {
            // Compensación: la orden no se creó, así que se libera el stock reservado.
            inventario.liberar(ordenId);
            throw e;
        }

        // Si picking falla aquí, se propaga sin liberar: el reintento vuelve a reservar
        // (idempotente), recupera la misma orden y vuelve a notificar.
        picking.notificar(orden.id(), aviso.comercioId());

        return orden.resultado() == OrdenesPort.ResultadoCreacion.CREADA
                ? Resultado.CREADA
                : Resultado.YA_EXISTE;
    }

    /**
     * ordenId determinista a partir de comercioId + codigoPedido: un mismo aviso
     * reintentado siempre produce el mismo ordenId, así la reserva es idempotente.
     */
    static UUID ordenIdPara(AvisoVenta aviso) {
        String clave = aviso.comercioId() + "|" + aviso.codigoPedido();
        return UUID.nameUUIDFromBytes(clave.getBytes(StandardCharsets.UTF_8));
    }
}
