package cl.duoc.lambda_webhook;

/** Operaciones de ms-ordenes que usa la Lambda. */
public interface OrdenesPort {

    enum ResultadoCreacion { CREADA, YA_EXISTE }

    /** Orden creada o ya existente, con el id que le asignó ms-ordenes. */
    record OrdenCreada(ResultadoCreacion resultado, String id) {}

    /**
     * Crea la orden. Si ya existe para el mismo codigoPedido y comercioId, ms-ordenes
     * devuelve la existente (200) y se reporta YA_EXISTE.
     * @throws FalloTecnicoException ante errores técnicos o si la respuesta no trae id
     */
    OrdenCreada crear(AvisoVenta aviso);
}
