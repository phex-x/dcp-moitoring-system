package com.bank.dcp.monitoring.blockers;

import com.bank.dcp.monitoring.common.MonitoringExceptionHandler;
import com.bank.dcp.monitoring.common.MonitoringRequestContextFilter;
import com.bank.dcp.monitoring.common.exception.BusinessRuleViolationException;
import com.bank.dcp.monitoring.common.exception.InvalidRequestException;
import com.bank.dcp.monitoring.common.exception.ResourceConflictException;
import com.bank.dcp.monitoring.common.exception.ResourceNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MonitoringErrorContractTest {
    private MockMvc mvc;
    @BeforeEach void setup() {
        mvc=MockMvcBuilders.standaloneSetup(new Errors())
                .setControllerAdvice(new MonitoringExceptionHandler())
                .addFilters(new MonitoringRequestContextFilter()).build();
    }
    static Stream<Arguments> errorCases() {
        return Stream.of(Arguments.of("invalid",400,"VALIDATION_ERROR"),Arguments.of("missing",404,"NOT_FOUND"),
                Arguments.of("conflict",409,"RESOURCE_CONFLICT"),Arguments.of("integrity",409,"RESOURCE_CONFLICT"),
                Arguments.of("business",422,"BUSINESS_RULE_VIOLATION"),Arguments.of("unexpected",500,"INTERNAL_ERROR"),
                Arguments.of("unavailable",503,"DEPENDENCY_UNAVAILABLE"));
    }
    @ParameterizedTest @MethodSource("errorCases")
    void consistentEnvelopeNeverReflectsInternalOrRejectedValues(String name,int status,String code)throws Exception {
        mvc.perform(get("/error/{kind}",name).header("X-Request-Id","request:42"))
                .andExpect(status().is(status)).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("X-Request-Id","request:42"))
                .andExpect(jsonPath("$.type").value("about:blank")).andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.status").value(status)).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isString()).andExpect(jsonPath("$.traceId").value("request:42"))
                .andExpect(jsonPath("$.timestamp").isString()).andExpect(jsonPath("$.details").isArray())
                .andExpect(content().string(not(containsString("private-value"))))
                .andExpect(content().string(not(containsString("SELECT secret"))));
        assertThat(MDC.get("traceId")).isNull();
    }
    @Test void parserAndBindingFailuresAreSafeAndCorrelated()throws Exception {
        for (String body:new String[]{"{\"count\":\"private-value\"}","{private-value", "{\"count\":-1}"}) {
            mvc.perform(post("/input").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.traceId").isString())
                    .andExpect(jsonPath("$.details").isArray())
                    .andExpect(content().string(not(containsString("private-value"))))
                    .andExpect(content().string(not(containsString("Cannot deserialize"))));
        }
        mvc.perform(get("/uuid/private-value")).andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("private-value"))));
        mvc.perform(get("/required")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
    @Test void invalidRequestIdGetsOneStableUuidAndMdcIsCleared()throws Exception {
        var response=mvc.perform(get("/error/invalid").header("X-Request-Id","bad id/private-value"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.traceId").isString()).andReturn().getResponse();
        String id=response.getHeader("X-Request-Id");
        UUID.fromString(id);
        assertThat(response.getContentAsString()).contains("\"traceId\":\""+id+"\"").doesNotContain("private-value");
        assertThat(MDC.get("traceId")).isNull();
        mvc.perform(get("/context").header("X-Request-Id","mdc-valid"))
                .andExpect(status().isOk()).andExpect(content().string("mdc-valid"));
        assertThat(MDC.get("traceId")).isNull();
    }
    @Test void methodAndMediaHaveSafeStandardEnvelope()throws Exception {
        mvc.perform(post("/context")).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post("/input").contentType(MediaType.TEXT_PLAIN).content("private-value"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }
    @RestController static class Errors {
        @GetMapping("/error/{kind}") void fail(@PathVariable String kind) {
            switch(kind) {
                case "invalid" -> throw new InvalidRequestException("private-value");
                case "missing" -> throw new ResourceNotFoundException("Server",UUID.randomUUID());
                case "conflict" -> throw new ResourceConflictException("private-value");
                case "integrity" -> throw new DataIntegrityViolationException("SELECT secret private-value");
                case "business" -> throw new BusinessRuleViolationException("Операция недоступна в текущем состоянии");
                case "unavailable" -> throw new DataAccessResourceFailureException("private-value");
                default -> throw new IllegalStateException("SELECT secret private-value");
            }
        }
        @GetMapping("/uuid/{id}") String uuid(@PathVariable UUID id){return id.toString();}
        @GetMapping("/required") String required(@RequestParam int page){return Integer.toString(page);}
        @GetMapping("/context") String context(){return MDC.get("traceId");}
        @PostMapping(value="/input",consumes=MediaType.APPLICATION_JSON_VALUE) String input(@Valid @RequestBody Input input){return "ok";}
        record Input(@Min(0) int count){}
    }
}
