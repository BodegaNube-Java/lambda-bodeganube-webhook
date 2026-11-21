package cl.duoc.lambda_webhook;

import java.util.List;

/**
 * Aviso de venta recibido desde el canal externo a través de SQS.
 * Formato del cuerpo del mensaje (JSON):
 * {"codigoPedido":"...","comercioId":"...","items":[{"productoId":"<uuid>","cantidad":1}]}
 */
public record AvisoVenta(String codigoPedido, String comercioId, List<ItemAviso> items) {

    public record ItemAviso(String productoId, Integer cantidad) {
    }

    /** Un aviso es válido si trae los campos obligatorios y al menos un item con cantidad positiva. */
    public boolean esValido() {
        return codigoPedido != null && !codigoPedido.isBlank()
                && comercioId != null && !comercioId.isBlank()
                && items != null && !items.isEmpty()
                && items.stream().allMatch(i -> i.productoId() != null
                        && i.cantidad() != null && i.cantidad() > 0);
    }
}
