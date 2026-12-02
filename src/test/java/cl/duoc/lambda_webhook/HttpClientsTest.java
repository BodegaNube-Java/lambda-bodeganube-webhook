package cl.duoc.lambda_webhook;

import cl.duoc.lambda_webhook.AvisoVenta.ItemAviso;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Prueba los clientes HTTP contra un servidor local: rutas, métodos, body y códigos de respuesta. */
class HttpClientsTest {

    private static final String PRODUCTO = "7f1c2a3e-1111-4a2b-9c3d-000000000001";
    private final ObjectMapper mapper = WebhookProcesarHandler.crearMapper();

    private HttpServer server;
    private String baseUrl;
    /** Respuesta que devolverá el servidor en la próxima llamada. */
    private final AtomicReference<int[]> codigo = new AtomicReference<>(new int[]{200});
    private final AtomicReference<String> ultimoMetodo = new AtomicReference<>();
    private final AtomicReference<String> ultimaRuta = new AtomicReference<>();
    private final AtomicReference<String> ultimoBody = new AtomicReference<>();
    /** Cuerpo que devolverá el servidor (null = sin cuerpo). */
    private final AtomicReference<String> cuerpoRespuesta = new AtomicReference<>();

    @BeforeEach
    void levantarServidor() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            ultimoMetodo.set(exchange.getRequestMethod());
            ultimaRuta.set(exchange.getRequestURI().getPath());
            try (InputStream in = exchange.getRequestBody()) {
                ultimoBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            String cuerpo = cuerpoRespuesta.get();
            if (cuerpo == null) {
                exchange.sendResponseHeaders(codigo.get()[0], -1);
            } else {
                byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(codigo.get()[0], bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void apagarServidor() {
        server.stop(0);
    }

    private HttpClient cliente() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    private HttpInventarioClient inventario() {
        return new HttpInventarioClient(cliente(), baseUrl, mapper);
    }

    private HttpOrdenesClient ordenes() {
        return new HttpOrdenesClient(cliente(), baseUrl, mapper);
    }

    private HttpPickingClient picking() {
        return new HttpPickingClient(cliente(), baseUrl, mapper);
    }

    private static AvisoVenta aviso() {
        return new AvisoVenta("PED-1", "COM-1", List.of(new ItemAviso(PRODUCTO, 2)));
    }

    // ---- ms-inventario ----

    @Test
    void reservarEnviaPostConBodyYDevuelveReservadoCon200() {
        codigo.set(new int[]{200});
        UUID ordenId = UUID.randomUUID();

        var r = inventario().reservar(ordenId, aviso().items());

        assertEquals(InventarioPort.ResultadoReserva.RESERVADO, r);
        assertEquals("POST", ultimoMetodo.get());
        assertEquals("/api/v1/inventario/reservar", ultimaRuta.get());
        assertTrue(ultimoBody.get().contains("\"ordenId\":\"" + ordenId + "\""));
        assertTrue(ultimoBody.get().contains("\"productoId\":\"" + PRODUCTO + "\""));
    }

    @Test
    void reservarDevuelveSinStockCon409() {
        codigo.set(new int[]{409});

        assertEquals(InventarioPort.ResultadoReserva.SIN_STOCK,
                inventario().reservar(UUID.randomUUID(), aviso().items()));
    }

    @Test
    void reservarLanzaFalloTecnicoAnte500() {
        codigo.set(new int[]{500});

        assertThrows(FalloTecnicoException.class,
                () -> inventario().reservar(UUID.randomUUID(), aviso().items()));
    }

    @Test
    void reservarDevuelveProductoInexistenteCon404DeInventario() {
        codigo.set(new int[]{404});
        cuerpoRespuesta.set("{\"status\":404,\"error\":\"Producto no encontrado: " + PRODUCTO + "\"}");

        assertEquals(InventarioPort.ResultadoReserva.PRODUCTO_INEXISTENTE,
                inventario().reservar(UUID.randomUUID(), aviso().items()));
    }

    @Test
    void reservarLanzaFalloTecnicoAnte404DeRutaInexistente() {
        codigo.set(new int[]{404});
        cuerpoRespuesta.set("{\"status\":404,\"error\":\"Not Found\",\"path\":\"/api/v1/inventario/reservar\"}");

        assertThrows(FalloTecnicoException.class,
                () -> inventario().reservar(UUID.randomUUID(), aviso().items()));
    }

    @Test
    void reservarRechazaProductoIdQueNoEsUuid() {
        List<ItemAviso> items = List.of(new ItemAviso("no-es-uuid", 1));

        assertThrows(IllegalArgumentException.class,
                () -> inventario().reservar(UUID.randomUUID(), items));
    }

    @Test
    void liberarUsaDeleteYAceptaDosCientos() {
        codigo.set(new int[]{204});
        UUID ordenId = UUID.randomUUID();

        assertDoesNotThrow(() -> inventario().liberar(ordenId));
        assertEquals("DELETE", ultimoMetodo.get());
        assertEquals("/api/v1/inventario/reservas/" + ordenId, ultimaRuta.get());
    }

    @Test
    void liberarLanzaFalloTecnicoAnte500() {
        codigo.set(new int[]{500});

        assertThrows(FalloTecnicoException.class, () -> inventario().liberar(UUID.randomUUID()));
    }

    // ---- ms-ordenes ----

    private static final String ORDEN_JSON = "{\"id\":\"orden-123\",\"codigoPedido\":\"PED-1\"}";

    @Test
    void crearEnviaPostAApiV1OrdenesConElOrdenIdYDevuelveIdConCreada() {
        codigo.set(new int[]{201});
        cuerpoRespuesta.set(ORDEN_JSON);
        UUID ordenId = UUID.randomUUID();

        var r = ordenes().crear(ordenId, aviso());

        assertEquals(OrdenesPort.ResultadoCreacion.CREADA, r.resultado());
        assertEquals("orden-123", r.id());
        assertEquals("POST", ultimoMetodo.get());
        assertEquals("/api/v1/ordenes", ultimaRuta.get());
        assertTrue(ultimoBody.get().contains("\"id\":\"" + ordenId + "\""));
        assertTrue(ultimoBody.get().contains("\"codigoPedido\":\"PED-1\""));
        assertTrue(ultimoBody.get().contains("\"comercioId\":\"COM-1\""));
    }

    @Test
    void crearDevuelveYaExisteCon200YElIdExistente() {
        codigo.set(new int[]{200});
        cuerpoRespuesta.set(ORDEN_JSON);

        var r = ordenes().crear(UUID.randomUUID(), aviso());

        assertEquals(OrdenesPort.ResultadoCreacion.YA_EXISTE, r.resultado());
        assertEquals("orden-123", r.id());
    }

    @Test
    void crearSinIdEnLaRespuestaLanzaFalloTecnico() {
        codigo.set(new int[]{201});
        cuerpoRespuesta.set("{\"codigoPedido\":\"PED-1\"}");

        assertThrows(FalloTecnicoException.class, () -> ordenes().crear(UUID.randomUUID(), aviso()));
    }

    @Test
    void crearLanzaFalloTecnicoAnte500() {
        codigo.set(new int[]{500});

        assertThrows(FalloTecnicoException.class, () -> ordenes().crear(UUID.randomUUID(), aviso()));
    }

    // ---- ms-picking ----

    @Test
    void notificarEnviaPostAApiV1PickingConOrdenIdYComercio() {
        codigo.set(new int[]{201});

        assertDoesNotThrow(() -> picking().notificar("orden-123", "COM-1"));

        assertEquals("POST", ultimoMetodo.get());
        assertEquals("/api/v1/picking/ordenes", ultimaRuta.get());
        assertTrue(ultimoBody.get().contains("\"ordenId\":\"orden-123\""));
        assertTrue(ultimoBody.get().contains("\"comercioId\":\"COM-1\""));
    }

    @Test
    void notificarAceptaYaRegistradaCon409() {
        codigo.set(new int[]{409});

        assertDoesNotThrow(() -> picking().notificar("orden-123", "COM-1"));
    }

    @Test
    void notificarLanzaFalloTecnicoAnte500() {
        codigo.set(new int[]{500});

        assertThrows(FalloTecnicoException.class, () -> picking().notificar("orden-123", "COM-1"));
    }
}
