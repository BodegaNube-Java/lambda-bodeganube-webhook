package cl.duoc.lambda_webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Cliente HTTP de ms-picking-service. Base URL desde la variable MS_PICKING_URL. */
public class HttpPickingClient implements PickingPort {

    private final HttpClient http;
    private final URI base;
    private final ObjectMapper mapper;

    public HttpPickingClient(HttpClient http, String baseUrl, ObjectMapper mapper) {
        this.http = http;
        this.base = URI.create(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
        this.mapper = mapper;
    }

    public static HttpPickingClient desdeEntorno(ObjectMapper mapper) {
        return new HttpPickingClient(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(),
                System.getenv("MS_PICKING_URL"),
                mapper);
    }

    @Override
    public void notificar(String ordenId, String comercioId) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("ordenId", ordenId);
            body.put("comercioId", comercioId);

            HttpRequest req = HttpRequest.newBuilder(base.resolve("/api/v1/picking/ordenes"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            switch (res.statusCode()) {
                case 200, 201, 409 -> { /* registrada, o ya estaba registrada: éxito */ }
                default -> throw new FalloTecnicoException(
                        "ms-picking respondió " + res.statusCode() + " al notificar la orden " + ordenId);
            }
        } catch (IOException e) {
            throw new FalloTecnicoException("Error de red al notificar a ms-picking", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalloTecnicoException("Interrumpido al notificar a ms-picking", e);
        }
    }
}
