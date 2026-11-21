package cl.duoc.lambda_webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Cliente HTTP de ms-ordenes. Base URL desde la variable MS_ORDENES_URL. */
public class HttpOrdenesClient implements OrdenesPort {

    private final HttpClient http;
    private final URI base;
    private final ObjectMapper mapper;

    public HttpOrdenesClient(HttpClient http, String baseUrl, ObjectMapper mapper) {
        this.http = http;
        this.base = URI.create(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
        this.mapper = mapper;
    }

    public static HttpOrdenesClient desdeEntorno(ObjectMapper mapper) {
        return new HttpOrdenesClient(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(),
                System.getenv("MS_ORDENES_URL"),
                mapper);
    }

    @Override
    public ResultadoCreacion crear(AvisoVenta aviso) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("codigoPedido", aviso.codigoPedido());
            body.put("comercioId", aviso.comercioId());
            ArrayNode arr = body.putArray("items");
            aviso.items().forEach(i -> arr.addObject()
                    .put("productoId", i.productoId())
                    .put("cantidad", i.cantidad()));

            HttpRequest req = HttpRequest.newBuilder(base.resolve("/ordenes"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return switch (res.statusCode()) {
                case 200, 201 -> ResultadoCreacion.CREADA;
                // Duplicado: la restricción única de ms-ordenes ya tiene esa orden.
                case 409 -> ResultadoCreacion.YA_EXISTE;
                default -> throw new FalloTecnicoException(
                        "ms-ordenes respondió " + res.statusCode() + " al crear " + aviso.codigoPedido());
            };
        } catch (IOException e) {
            throw new FalloTecnicoException("Error de red al crear en ms-ordenes", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalloTecnicoException("Interrumpido al crear en ms-ordenes", e);
        }
    }
}
