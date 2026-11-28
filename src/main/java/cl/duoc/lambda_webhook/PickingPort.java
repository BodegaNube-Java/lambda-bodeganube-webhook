package cl.duoc.lambda_webhook;

/** Notificación a ms-picking-service de que una orden quedó disponible. */
public interface PickingPort {

    /**
     * Registra la orden en picking. Ya registrada (409) se considera éxito.
     * @throws FalloTecnicoException ante errores técnicos
     */
    void notificar(String ordenId, String comercioId);
}
