package com.bank.dcp.monitoring.collector;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import com.bank.dcp.monitoring.measurement.dto.EnergyMeasurementRequest;
import com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement;
import com.bank.dcp.monitoring.server.entity.Server;
import com.bank.dcp.monitoring.server.repository.ServerRepository;
import com.bank.dcp.monitoring.source.entity.MeasurementSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Primary
@RequiredArgsConstructor
public class ExternalTelemetryCollector implements TelemetryCollector {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ROWS = 10000;
    private static final List<String> FIELDS = List.of("serverId", "measuredAt", "powerW", "energyIntervalKwh",
            "cpuLoadPct", "memoryUsagePct", "temperatureC", "qualityStatus", "checksum");
    private final SimulatorTelemetryCollector simulator;
    private final ServerRepository servers;
    private final ObjectMapper json;
    private final Validator validator;
    private final Environment environment;

    @Override
    public List<EnergyMeasurement> collect(MeasurementSource source, int samplesPerServer) {
        try {
            var rows = switch (source.getType()) {
                case SIMULATOR -> null;
                case CSV -> csv(source.getEndpoint());
                case HTTP_API -> http(source.getEndpoint());
                case POSTGRESQL -> postgres(source.getEndpoint(), samplesPerServer);
            };
            if (rows == null) return simulator.collect(source, samplesPerServer);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException();
            var active = servers.getAllByDataCenterIdAndStatus(source.getDataCenter().getId(), InfrastructureStatus.ACTIVE)
                    .stream().collect(Collectors.toMap(Server::getId, Function.identity()));
            Map<SampleKey, EnergyMeasurement> unique = new LinkedHashMap<>();
            for (var row : rows) {
                EnergyMeasurement measurement = toMeasurement(row, source, active);
                var key = new SampleKey(measurement.getServer().getId(), measurement.getMeasuredAt());
                var existing = unique.putIfAbsent(key, measurement);
                if (existing != null && !sameValues(existing, measurement)) throw new IllegalArgumentException();
            }
            var counts = new HashMap<UUID, Integer>();
            return unique.values().stream().sorted(Comparator.comparing(EnergyMeasurement::getMeasuredAt).reversed())
                    .filter(sample -> counts.merge(sample.getServer().getId(), 1, Integer::sum) <= samplesPerServer)
                    .toList();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Collector failed");
        } catch (Exception failure) {
            throw new IllegalStateException("Collector failed");
        }
    }

    private List<Map<String, String>> csv(String endpoint) throws Exception {
        Path root = Path.of(environment.getRequiredProperty("monitoring.collector.csv-root")).toRealPath();
        Path file = root.resolve(endpoint).toRealPath();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new IllegalArgumentException();
        String contents;
        try (InputStream stream = Files.newInputStream(file)) {
            contents = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bounded(stream))).toString();
        }
        if (contents.startsWith("\uFEFF")) contents = contents.substring(1);
        var lines = contents.lines().toList();
        if (lines.isEmpty() || !java.util.Arrays.stream(lines.getFirst().split(",", -1))
                .map(this::unquote).toList().equals(FIELDS)) throw new IllegalArgumentException();
        List<Map<String, String>> rows = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (rows.size() >= MAX_ROWS) throw new IllegalArgumentException();
            String[] values = line.split(",", -1);
            if (values.length != FIELDS.size()) throw new IllegalArgumentException();
            var row = new HashMap<String, String>();
            for (int i = 0; i < values.length; i++) {
                String value = unquote(values[i]);
                row.put(FIELDS.get(i), value.isEmpty() ? null : value);
            }
            rows.add(row);
        }
        return rows;
    }

    private String unquote(String value) {
        return value.length() >= 2 && value.charAt(0) == '"' && value.charAt(value.length() - 1) == '"'
                ? value.substring(1, value.length() - 1) : value;
    }

    private List<Map<String, String>> http(String endpoint) throws Exception {
        String allowlist = environment.getProperty("monitoring.collector.http-endpoints", "");
        if (!List.of(allowlist.split(",", -1)).contains(endpoint)) throw new IllegalArgumentException();
        URI uri = URI.create(endpoint);
        if (!List.of("http", "https").contains(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getHost() == null || uri.getFragment() != null) throw new IllegalArgumentException();
        // The socket read timeout covers response bodies as well as headers.
        var connection = (java.net.HttpURLConnection) uri.toURL().openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200) throw new IllegalArgumentException();
            JsonNode data;
            try (var stream = connection.getInputStream()) {
                data = json.readerFor(JsonNode.class)
                        .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                              com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(bounded(stream));
            }
            if (!data.isArray() || data.size() > MAX_ROWS) throw new IllegalArgumentException();
            List<Map<String, String>> rows = new ArrayList<>();
            for (JsonNode node : data) {
                if (!node.isObject()) throw new IllegalArgumentException();
                var row = new HashMap<String, String>();
                var fields = node.fields();
                while (fields.hasNext()) {
                    var field = fields.next();
                    if (!FIELDS.contains(field.getKey()) || !field.getValue().isValueNode()) throw new IllegalArgumentException();
                    row.put(field.getKey(), field.getValue().isNull() ? null : field.getValue().asText());
                }
                rows.add(row);
            }
            return rows;
        } finally {
            connection.disconnect();
        }
    }

    private List<Map<String, String>> postgres(String endpoint, int samplesPerServer) throws Exception {
        if (endpoint == null || !endpoint.matches("[a-zA-Z0-9_-]{1,64}")) throw new IllegalArgumentException();
        String prefix = "monitoring.collector.postgres." + endpoint + ".";
        String url = environment.getRequiredProperty(prefix + "url");
        if (!url.startsWith("jdbc:postgresql:")) throw new IllegalArgumentException();
        var properties = new java.util.Properties();
        properties.setProperty("user", environment.getRequiredProperty(prefix + "username"));
        properties.setProperty("password", environment.getProperty(prefix + "password", ""));
        properties.setProperty("connectTimeout", "3");
        properties.setProperty("socketTimeout", "3");
        properties.setProperty("loginTimeout", "3");
        List<Map<String, String>> rows = new ArrayList<>();
        try (var connection = DriverManager.getConnection(url, properties)) {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement("""
                    SELECT server_id, measured_at, power_w, energy_interval_kwh, cpu_load_pct,
                           memory_usage_pct, temperature_c, quality_status, checksum
                    FROM (
                        SELECT *, DENSE_RANK() OVER (PARTITION BY server_id ORDER BY measured_at DESC) AS sample_rank
                        FROM telemetry_measurements
                    ) samples WHERE sample_rank <= ? ORDER BY measured_at DESC LIMIT ?
                    """)) {
                statement.setInt(1, samplesPerServer);
                statement.setInt(2, MAX_ROWS + 1);
                statement.setQueryTimeout(5);
                try (var result = statement.executeQuery()) {
                    while (result.next()) {
                        var row = new HashMap<String, String>();
                        for (int i = 0; i < FIELDS.size(); i++) row.put(FIELDS.get(i), result.getString(i + 1));
                        var timestamp = result.getObject(2, java.time.OffsetDateTime.class);
                        row.put("measuredAt", timestamp == null ? null : timestamp.toInstant().toString());
                        rows.add(row);
                    }
                }
            }
            connection.rollback();
        }
        return rows;
    }

    private byte[] bounded(InputStream stream) throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        int read;
        while ((read = stream.read(buffer)) != -1) {
            if (System.nanoTime() > deadline || output.size() + read > MAX_BYTES) throw new IllegalArgumentException();
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private EnergyMeasurement toMeasurement(Map<String, String> row, MeasurementSource source, Map<UUID, Server> active) {
        var request = new EnergyMeasurementRequest(UUID.fromString(row.get("serverId")), source.getId(),
                Instant.parse(row.get("measuredAt")), decimal(row, "powerW"), decimal(row, "energyIntervalKwh"),
                decimal(row, "cpuLoadPct"), decimal(row, "memoryUsagePct"), decimal(row, "temperatureC"),
                MeasurementQualityStatus.valueOf(row.get("qualityStatus")), row.get("checksum"));
        if (!validator.validate(request).isEmpty()) throw new IllegalArgumentException();
        var server = active.get(request.serverId());
        if (server == null) throw new IllegalArgumentException();
        return EnergyMeasurement.builder().server(server).source(source)
                .measuredAt(request.measuredAt().truncatedTo(ChronoUnit.MICROS))
                .powerW(fit(request.powerW(), 14, 3)).energyIntervalKwh(fit(request.energyIntervalKwh(), 14, 6))
                .cpuLoadPct(fit(request.cpuLoadPct(), 5, 2)).memoryUsagePct(fit(request.memoryUsagePct(), 5, 2))
                .temperatureC(fit(request.temperatureC(), 5, 2)).qualityStatus(request.qualityStatus())
                .checksum(request.checksum()).build();
    }

    private BigDecimal decimal(Map<String, String> row, String name) {
        return row.get(name) == null ? null : new BigDecimal(row.get(name));
    }

    private BigDecimal fit(BigDecimal value, int precision, int scale) {
        if (value == null) return null;
        if (value.precision() > 64 || Math.abs((long) value.scale()) > 64) throw new IllegalArgumentException();
        BigDecimal normalized = value.setScale(scale, RoundingMode.HALF_UP);
        if (normalized.precision() > precision) throw new IllegalArgumentException();
        return normalized;
    }

    static boolean sameValues(EnergyMeasurement first, EnergyMeasurement second) {
        return java.util.Objects.equals(first.getPowerW(), second.getPowerW())
                && java.util.Objects.equals(first.getEnergyIntervalKwh(), second.getEnergyIntervalKwh())
                && java.util.Objects.equals(first.getCpuLoadPct(), second.getCpuLoadPct())
                && java.util.Objects.equals(first.getMemoryUsagePct(), second.getMemoryUsagePct())
                && java.util.Objects.equals(first.getTemperatureC(), second.getTemperatureC())
                && first.getQualityStatus() == second.getQualityStatus()
                && java.util.Objects.equals(first.getChecksum(), second.getChecksum());
    }

    private record SampleKey(UUID serverId, Instant measuredAt) {}
}
