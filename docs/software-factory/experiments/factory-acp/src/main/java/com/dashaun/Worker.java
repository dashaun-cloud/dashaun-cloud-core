package com.dashaun;

import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springaicommunity.acp.harness.client.AcpHarnessClient;
import org.springaicommunity.acp.harness.event.AcpHarnessEvent;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import tools.jackson.databind.json.JsonMapper;

@SpringBootApplication
public class Worker {
  static final String MODEL = "DeepSeek-V4.1-Flash-1214";
  static final Path DIR = Path.of("/tmp/assignment");
  static final JsonMapper JSON = new JsonMapper();
  static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  static int calls, tools;
  static long usage = -1;

  static void log(String s) {
    System.out.println("F16 " + s);
  }

  static void relay(HttpExchange e) {
    try (e) {
      String path = e.getRequestURI().getPath();
      if (path.equals("/v1/models")) {
        byte[] data =
            JSON.writeValueAsBytes(
                Map.of("object", "list", "data", List.of(Map.of("id", MODEL, "object", "model"))));
        e.getResponseHeaders().set("Content-Type", "application/json");
        e.sendResponseHeaders(200, data.length);
        e.getResponseBody().write(data);
        return;
      }
      byte[] body = e.getRequestBody().readNBytes(1048577);
      if (!path.equals("/v1/chat/completions")
          || !e.getRequestMethod().equals("POST")
          || body.length > 1048576
          || !JSON.readTree(body).path("model").asString("").equals(MODEL)
          || ++calls > 6) {
        e.sendResponseHeaders(403, -1);
        log("refused");
        return;
      }
      var req =
          HttpRequest.newBuilder(URI.create(System.getenv("F16_GATEWAY_URL") + "/v1/chat/completions"))
              .timeout(Duration.ofSeconds(50))
              .header("Content-Type", "application/json")
              .header("Authorization", "Bearer " + System.getenv("F16_ACCESS"))
              .POST(HttpRequest.BodyPublishers.ofByteArray(body))
              .build();
      var res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
      log("gateway=" + res.statusCode() + " call=" + calls);
      try (var in = res.body()) {
        e.getResponseHeaders()
            .set(
                "Content-Type",
                res.headers().firstValue("content-type").orElse("application/json"));
        e.sendResponseHeaders(res.statusCode(), 0);
        in.transferTo(e.getResponseBody());
      }
    } catch (Exception ex) {
      log("relay=" + ex.getClass().getSimpleName());
    }
  }

  static void run() throws Exception {
    Files.createDirectory(DIR);
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 19091), 0);
    server.createContext("/", Worker::relay);
    server.start();
    try {
      var denial =
          HTTP.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:19091/v1/chat/completions"))
                  .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"unsupported\"}"))
                  .build(),
              HttpResponse.BodyHandlers.discarding());
      if (denial.statusCode() != 403) throw new IllegalStateException();
      try (var ctx = SpringApplication.run(Worker.class)) {
        log("starter ready " + MODEL);
        ctx
            .getBean(AcpHarnessClient.class)
            .prompt()
            .user(
                "Use the write tool once to create hello.txt in the current workspace containing"
                    + " only Hello from Tetsube with no newline. Do not run commands or create"
                    + " other files. Then stop.")
            .stream()
            .events()
            .doOnNext(ev -> {
              if (ev instanceof AcpHarnessEvent.ToolCallStarted) tools++;
              if (ev instanceof AcpHarnessEvent.UsageUpdated u) usage = u.contextUsed();
            })
            .blockLast(Duration.ofSeconds(75));
      }
    } finally {
      server.stop(0);
    }
    var file = DIR.resolve("hello.txt");
    try (var files = Files.list(DIR)) {
      if (files.count() != 1
          || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
          || Files.size(file) != 18
          || !Files.readString(file).equals("Hello from Tetsube")
          || tools == 0
          || calls == 0) throw new IllegalStateException("validation");
    }
    log("verified bytes=18 tools=" + tools + " contextUsed=" + usage);
  }

  public static void main(String[] args) {
    Thread.ofPlatform()
        .daemon()
        .start(() -> {
          try {
            Thread.sleep(95000);
            log("timeout");
            Runtime.getRuntime().halt(124);
          } catch (Exception ignored) {
          }
        });
    int code = 0;
    try {
      run();
    } catch (Throwable t) {
      code = 1;
      for (; t != null; t = t.getCause())
        log(
            "error="
                + t.getClass().getSimpleName()
                + " at="
                + (t.getStackTrace().length == 0 ? "unknown" : t.getStackTrace()[0]));
    }
    ProcessHandle.current().descendants().forEach(ProcessHandle::destroyForcibly);
    System.exit(code);
  }
}
