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
import java.util.UUID;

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
    public OrdenCreada crear(UUID ordenId, AvisoVenta aviso) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("id", ordenId.toString());
            body.put("codigoPedido", aviso.codigoPedido());
            body.put("comercioId", aviso.comercioId());
            ArrayNode arr = body.putArray("items");
            aviso.items().forEach(i -> arr.addObject()
                    .put("productoId", i.productoId())
                    .put("cantidad", i.cantidad()));

            HttpRequest req = HttpRequest.newBuilder(base.resolve("/api/v1/ordenes"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            ResultadoCreacion resultado = switch (res.statusCode()) {
                case 201 -> ResultadoCreacion.CREADA;
                case 200 -> ResultadoCreacion.YA_EXISTE; // idempotente: ms-ordenes devolvió la existente
                default -> throw new FalloTecnicoException(
                        "ms-ordenes respondió " + res.statusCode() + " al crear " + aviso.codigoPedido());
            };

            String id = mapper.readTree(res.body()).path("id").asText("");
            if (id.isBlank()) {
                throw new FalloTecnicoException("ms-ordenes no devolvió id para " + aviso.codigoPedido());
            }
            return new OrdenCreada(resultado, id);
        } catch (IOException e) {
            throw new FalloTecnicoException("Error de red al crear en ms-ordenes", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalloTecnicoException("Interrumpido al crear en ms-ordenes", e);
        }
    }
}
