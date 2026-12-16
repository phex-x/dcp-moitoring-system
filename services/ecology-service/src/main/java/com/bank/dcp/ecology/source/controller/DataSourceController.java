package com.bank.dcp.ecology.source.controller;

import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.source.dto.DataSourceCreateRequest;
import com.bank.dcp.ecology.source.dto.DataSourceFilter;
import com.bank.dcp.ecology.source.dto.DataSourcePatchRequest;
import com.bank.dcp.ecology.source.dto.DataSourceResponse;
import com.bank.dcp.ecology.source.service.DataSourceService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ecology/sources")
public class DataSourceController {
    private final DataSourceService service;

    public DataSourceController(DataSourceService service) { this.service = service; }

    @GetMapping
    public PageResponse<DataSourceResponse> list(@Valid @ModelAttribute DataSourceFilter filter,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "sort", defaultValue = "name,asc") String sort) {
        return service.list(filter, page, size, sort);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DataSourceResponse create(@Valid @RequestBody DataSourceCreateRequest request) {
        return service.create(request);
    }

    @GetMapping("/{id}")
    public DataSourceResponse getById(@PathVariable UUID id,
            @RequestParam(name = "includeInactive", defaultValue = "false") boolean includeInactive) {
        return service.getById(id, includeInactive);
    }

    @PatchMapping("/{id}")
    public DataSourceResponse patch(@PathVariable UUID id, @Valid @RequestBody DataSourcePatchRequest request) {
        return service.patch(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable UUID id) {
        service.deactivate(id);
    }
}
