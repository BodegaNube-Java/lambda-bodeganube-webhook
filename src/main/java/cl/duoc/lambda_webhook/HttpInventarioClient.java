package cl.duoc.lambda_webhook;

import cl.duoc.lambda_webhook.AvisoVenta.ItemAviso;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Cliente HTTP de ms-inventario. Base URL desde la variable MS_INVENTARIO_URL. */
public class HttpInventarioClient implements InventarioPort {

    private final HttpClient http;
    private final URI base;
    private final ObjectMapper mapper;

    public HttpInventarioClient(HttpClient http, String baseUrl, ObjectMapper mapper) {
        this.http = http;
        this.base = URI.create(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
        this.mapper = mapper;
    }

    public static HttpInventarioClient desdeEntorno(ObjectMapper mapper) {
        return new HttpInventarioClient(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(),
                System.getenv("MS_INVENTARIO_URL"),
                mapper);
    }

    @Override
    public ResultadoReserva reservar(UUID ordenId, List<ItemAviso> items) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("ordenId", ordenId.toString());
            ArrayNode arr = body.putArray("items");
            for (ItemAviso item : items) {
                ObjectNode n = arr.addObject();
                // UUID.fromString lanza IllegalArgumentException si el productoId no es un UUID;
                // el handler lo trata como mensaje malformado (no se reintenta).
                n.put("productoId", UUID.fromString(item.productoId()).toString());
                n.put("cantidad", item.cantidad());
            }

            HttpRequest req = HttpRequest.newBuilder(base.resolve("/api/v1/inventario/reservar"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return switch (res.statusCode()) {
                case 200 -> ResultadoReserva.RESERVADO;
                case 409 -> ResultadoReserva.SIN_STOCK;
                case 404 -> {
                    // Solo es de negocio si inventario dice que el producto no existe.
                    // Otro 404 (por ejemplo una URL mal configurada) se reintenta.
                    if (esProductoInexistente(res.body())) {
                        yield ResultadoReserva.PRODUCTO_INEXISTENTE;
                    }
                    throw new FalloTecnicoException(
                            "ms-inventario respondió 404 al reservar " + ordenId);
                }
                default -> throw new FalloTecnicoException(
                        "ms-inventario respondió " + res.statusCode() + " al reservar " + ordenId);
            };
        } catch (IOException e) {
            throw new FalloTecnicoException("Error de red al reservar en ms-inventario", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalloTecnicoException("Interrumpido al reservar en ms-inventario", e);
        }
    }

    /** ms-inventario responde {"error":"Producto no encontrado: <uuid>"} cuando falta un producto. */
    private boolean esProductoInexistente(String body) {
        try {
            return mapper.readTree(body == null ? "" : body)
                    .path("error").asText("")
                    .startsWith("Producto no encontrado");
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void liberar(UUID ordenId) {
        try {
            HttpRequest req = HttpRequest.newBuilder(base.resolve("/api/v1/inventario/reservas/" + ordenId))
                    .timeout(Duration.ofSeconds(5))
                    .DELETE()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                throw new FalloTecnicoException(
                        "ms-inventario respondió " + res.statusCode() + " al liberar " + ordenId);
            }
        } catch (IOException e) {
            throw new FalloTecnicoException("Error de red al liberar en ms-inventario", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalloTecnicoException("Interrumpido al liberar en ms-inventario", e);
        }
    }
}
