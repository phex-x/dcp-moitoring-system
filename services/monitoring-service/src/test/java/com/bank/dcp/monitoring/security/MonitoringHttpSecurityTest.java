package com.bank.dcp.monitoring.security;

import com.bank.dcp.monitoring.collector.CollectorJobController;
import com.bank.dcp.monitoring.collector.CollectorJobService;
import com.bank.dcp.monitoring.dashboard.DashboardController;
import com.bank.dcp.monitoring.dashboard.DashboardService;
import com.bank.dcp.monitoring.datacenter.controller.DataCenterController;
import com.bank.dcp.monitoring.datacenter.controller.RackController;
import com.bank.dcp.monitoring.datacenter.service.DataCenterService;
import com.bank.dcp.monitoring.datacenter.service.RackService;
import com.bank.dcp.monitoring.measurement.controller.MeasurementController;
import com.bank.dcp.monitoring.measurement.service.MeasurementService;
import com.bank.dcp.monitoring.server.controller.ServerController;
import com.bank.dcp.monitoring.server.service.ServerService;
import com.bank.dcp.monitoring.source.controller.MeasurementSourceController;
import com.bank.dcp.monitoring.source.service.MeasurementSourceService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {DataCenterController.class, RackController.class, ServerController.class,
        MeasurementController.class, MeasurementSourceController.class,
        CollectorJobController.class, DashboardController.class})
@Import(MonitoringSecurityConfiguration.class)
class MonitoringHttpSecurityTest {
    private static final String ID = "d5c6e19c-cba8-4ed1-b33e-88b39a9c4877";
    private static final String PERIOD = "?from=2025-01-01T00:00:00Z&to=2025-01-02T00:00:00Z";
    private static final List<String> READ_PATHS = List.of("/api/v1/data-centers", "/api/v1/racks",
            "/api/v1/servers", "/api/v1/sources", "/api/v1/collector/jobs",
            "/api/v1/dashboard/data-centers/" + ID + "/summary" + PERIOD,
            "/api/v1/dashboard/data-centers/" + ID + "/power-energy-series" + PERIOD,
            "/api/v1/dashboard/data-centers/" + ID + "/server-status",
            "/api/v1/measurements", "/api/v1/measurements/series", "/api/v1/measurements/" + ID);

    @Autowired MockMvc mvc;
    @MockitoBean JwtDecoder decoder;
    @MockitoBean DataCenterService dataCenters;
    @MockitoBean RackService racks;
    @MockitoBean ServerService servers;
    @MockitoBean MeasurementService measurements;
    @MockitoBean MeasurementSourceService sources;
    @MockitoBean CollectorJobService jobs;
    @MockitoBean DashboardService dashboard;

    @BeforeEach
    void tokens() {
        when(decoder.decode(any())).thenAnswer(invocation -> Jwt.withTokenValue(invocation.getArgument(0))
                .header("alg", "RS256").subject(ID).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .claim("roles", List.of(invocation.getArgument(0, String.class))).build());
    }

    static Stream<Arguments> reads() {
        return Stream.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")
                .flatMap(role -> READ_PATHS.stream().map(path -> Arguments.of(role, path,
                        role.equals("USER") || role.equals("DATA_STEWARD") && !path.startsWith("/api/v1/measurements")
                                ? 403 : 200)));
    }

    @ParameterizedTest(name = "{0} GET {1} => {2}")
    @MethodSource("reads")
    void realReadEndpointsEnforceRoles(String role, String path, int expected) throws Exception {
        var result = mvc.perform(get(path).header("Authorization", "Bearer " + role));
        result.andExpect(status().is(expected));
        if (expected == 403) {
            result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("AUTHORIZATION_ERROR"));
            verifyNoInteractions(dataCenters, racks, servers, measurements, sources, jobs, dashboard);
        }
    }

    @Test
    void anonymousAndForgedIdentityCannotReadOrWrite() throws Exception {
        for (String path : READ_PATHS) {
            mvc.perform(get(path).header("X-User-Roles", "ADMIN").header("X-User-Id", ID))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_ERROR"))
                    .andExpect(jsonPath("$.traceId").isNotEmpty());
        }
        mvc.perform(post("/api/v1/sources/" + ID + "/sync"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(dataCenters, racks, servers, measurements, sources, jobs, dashboard);
    }

    static Stream<Arguments> mutations() {
        return Stream.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")
                .flatMap(role -> Stream.of("POST", "PATCH", "DELETE")
                        .map(method -> Arguments.of(role, method, role.equals("ADMIN") || role.equals("STORAGE_ADMIN"))));
    }

    @ParameterizedTest
    @MethodSource("mutations")
    void infrastructureMutationsEnforceRoles(String role, String method, boolean allowed) throws Exception {
        var request = switch (method) {
            case "POST" -> post("/api/v1/data-centers").content("{\"code\":\"DC1\",\"name\":\"DC One\",\"status\":\"ACTIVE\"}");
            case "PATCH" -> patch("/api/v1/data-centers/" + ID).content("{\"name\":\"Updated\"}");
            default -> delete("/api/v1/data-centers/" + ID);
        };
        int expected = !allowed ? 403 : method.equals("POST") ? 201 : method.equals("DELETE") ? 204 : 200;
        mvc.perform(request.header("Authorization", "Bearer " + role).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().is(expected));
        if (!allowed) verifyNoInteractions(dataCenters);
    }

    @ParameterizedTest
    @MethodSource("writeRoles")
    void sourceSyncAndMeasurementImportUseWriteRoles(String role, boolean allowed) throws Exception {
        mvc.perform(post("/api/v1/sources/" + ID + "/sync").header("Authorization", "Bearer " + role))
                .andExpect(status().is(allowed ? 200 : 403));
        String measurement = "{\"serverId\":\"" + ID + "\",\"sourceId\":\"" + ID
                + "\",\"measuredAt\":\"2025-01-01T00:00:00Z\",\"powerW\":100,\"qualityStatus\":\"VALID\"}";
        mvc.perform(post("/api/v1/measurements").header("Authorization", "Bearer " + role)
                        .contentType(MediaType.APPLICATION_JSON).content(measurement))
                .andExpect(status().is(allowed ? 201 : 403));
        if (allowed) verify(sources).synchronize(UUID.fromString(ID), null);
        else verifyNoInteractions(sources, measurements);
    }

    static Stream<Arguments> writeRoles() {
        return Stream.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")
                .map(role -> Arguments.of(role, role.equals("ADMIN") || role.equals("STORAGE_ADMIN")));
    }

    @Test
    void unknownPathsAreClosedEvenForAdmin() throws Exception {
        mvc.perform(get("/api/v1/unconfigured").header("Authorization", "Bearer ADMIN"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTHORIZATION_ERROR"));
        mvc.perform(get("/unconfigured").header("Authorization", "Bearer ADMIN"))
                .andExpect(status().isForbidden());
    }
}
