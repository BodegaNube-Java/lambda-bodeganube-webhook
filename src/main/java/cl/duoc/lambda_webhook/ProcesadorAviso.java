package cl.duoc.lambda_webhook;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Orquestación secuencial del aviso de venta:
 *  1. reserva stock en ms-inventario (idempotente por ordenId);
 *  2. crea la orden en ms-ordenes.
 * Si el paso 2 falla por error técnico, libera la reserva (compensación)
 * y propaga el error para que SQS reintente.
 */
public class ProcesadorAviso {

    public enum Resultado { CREADA, SIN_STOCK, YA_EXISTE }

    private final InventarioPort inventario;
    private final OrdenesPort ordenes;

    public ProcesadorAviso(InventarioPort inventario, OrdenesPort ordenes) {
        this.inventario = inventario;
        this.ordenes = ordenes;
    }

    public Resultado procesar(AvisoVenta aviso) {
        UUID ordenId = ordenIdPara(aviso);

        if (inventario.reservar(ordenId, aviso.items()) == InventarioPort.ResultadoReserva.SIN_STOCK) {
            return Resultado.SIN_STOCK;
        }

        try {
            OrdenesPort.ResultadoCreacion creacion = ordenes.crear(aviso);
            return creacion == OrdenesPort.ResultadoCreacion.CREADA
                    ? Resultado.CREADA
                    : Resultado.YA_EXISTE;
        } catch (FalloTecnicoException e) {
            // Compensación: la orden no se creó, así que se libera el stock reservado.
            // Si la liberación también falla, el error original igual se reintenta.
            inventario.liberar(ordenId);
            throw e;
        }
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
