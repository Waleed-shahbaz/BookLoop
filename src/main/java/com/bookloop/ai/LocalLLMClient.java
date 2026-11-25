package com.bookloop.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public final class LocalLLMClient {
    private final URI endpoint;
    private final String model;
    private final Duration requestTimeout;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public LocalLLMClient() {
        this(URI.create(System.getenv().getOrDefault("BOOKLOOP_OLLAMA_URL", "http://localhost:11434")),
                System.getenv().getOrDefault("BOOKLOOP_OLLAMA_MODEL", "qwen2.5:3b"), Duration.ofSeconds(60));
    }

    public LocalLLMClient(URI baseUrl, String model, Duration requestTimeout) {
        String host = baseUrl.getHost();
        if (!"http".equalsIgnoreCase(baseUrl.getScheme()) || host == null
                || !Set.of("localhost", "127.0.0.1", "::1", "[::1]").contains(host.toLowerCase(java.util.Locale.ROOT))
                || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null
                || (!baseUrl.getPath().isEmpty() && !"/".equals(baseUrl.getPath()))) {
            throw new IllegalArgumentException("Configure a loopback HTTP URL for Ollama");
        }
        if (model == null || model.isBlank() || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("Configure a model name and positive Ollama timeout");
        }
        this.endpoint = baseUrl.resolve("/api/generate");
        this.model = model;
        this.requestTimeout = requestTimeout;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    JsonNode generate(String system, String metadata) {
        ObjectNode body = json.createObjectNode()
                .put("model", model).put("system", system).put("prompt", metadata).put("stream", false);
        body.putObject("options").put("temperature", 0).put("num_predict", 64);
        ObjectNode format = body.putObject("format");
        format.put("type", "object").put("additionalProperties", false);
        format.putArray("required").add("points");
        format.putObject("properties").putObject("points").put("type", "integer").put("minimum", 1).put("maximum", 80);

        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException failure) {
            throw new IllegalStateException("Local valuation timed out. Please retry.", failure);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not reach Ollama. Start Ollama and retry.", failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Local valuation was interrupted. Please retry.", failure);
        }

        if (response.statusCode() == 404) {
            throw new IllegalStateException("The configured Ollama model is unavailable. Install it and retry.");
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Ollama could not complete valuation (HTTP " + response.statusCode() + "). Please retry.");
        }

        try {
            JsonNode envelope = json.readTree(response.body());
            if (envelope == null || !envelope.path("done").asBoolean(false) || !envelope.path("response").isTextual()) {
                throw invalidResponse();
            }
            return json.readTree(envelope.get("response").textValue());
        } catch (IOException failure) {
            throw invalidResponse();
        }
    }

    static IllegalStateException invalidResponse() {
        return new IllegalStateException("Ollama returned an invalid valuation. Please retry.");
    }
}
