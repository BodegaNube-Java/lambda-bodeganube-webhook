package cl.duoc.lambda_webhook;

/** Operaciones de ms-ordenes que usa la Lambda. */
public interface OrdenesPort {

    enum ResultadoCreacion { CREADA, YA_EXISTE }

    /**
     * Crea la orden. Si ya existe para el mismo codigoPedido y comercioId, devuelve YA_EXISTE.
     * @throws FalloTecnicoException ante errores técnicos
     */
    ResultadoCreacion crear(AvisoVenta aviso);
}
