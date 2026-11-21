package cl.duoc.lambda_webhook;

/**
 * Error técnico (timeout, servicio caído, respuesta inesperada).
 * El mensaje SQS se reintenta y, tras agotar reintentos, va a la DLQ.
 */
public class FalloTecnicoException extends RuntimeException {

    public FalloTecnicoException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }

    public FalloTecnicoException(String mensaje) {
        super(mensaje);
    }
}
