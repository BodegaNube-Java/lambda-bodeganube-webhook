package cl.duoc.lambda_webhook;

import cl.duoc.lambda_webhook.AvisoVenta.ItemAviso;

import java.util.List;
import java.util.UUID;

/** Operaciones de ms-inventario que usa la Lambda. */
public interface InventarioPort {

    /** PRODUCTO_INEXISTENTE: algún productoId no existe en el catálogo (error de negocio). */
    enum ResultadoReserva { RESERVADO, SIN_STOCK, PRODUCTO_INEXISTENTE }

    /**
     * Reserva stock para la orden. Es idempotente por ordenId.
     * @throws FalloTecnicoException ante errores técnicos
     */
    ResultadoReserva reservar(UUID ordenId, List<ItemAviso> items);

    /**
     * Libera las reservas de una orden (compensación).
     * @throws FalloTecnicoException ante errores técnicos
     */
    void liberar(UUID ordenId);
}
