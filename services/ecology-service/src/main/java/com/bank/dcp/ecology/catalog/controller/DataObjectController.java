package com.bank.dcp.ecology.catalog.controller;

import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.catalog.dto.DataObjectCreateRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectFilter;
import com.bank.dcp.ecology.catalog.dto.DataObjectPatchRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectResponse;
import com.bank.dcp.ecology.catalog.service.DataObjectService;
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
@RequestMapping("/api/v1/ecology/data-objects")
public class DataObjectController {
    private final DataObjectService service;

    public DataObjectController(DataObjectService service) { this.service = service; }

    @GetMapping
    public PageResponse<DataObjectResponse> list(@Valid @ModelAttribute DataObjectFilter filter,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "sort", defaultValue = "name,asc") String sort) {
        return service.list(filter, page, size, sort);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DataObjectResponse create(@Valid @RequestBody DataObjectCreateRequest request) {
        return service.create(request);
    }

    @GetMapping("/{id}")
    public DataObjectResponse getById(@PathVariable UUID id,
            @RequestParam(name = "includeInactive", defaultValue = "false") boolean includeInactive) {
        return service.getById(id, includeInactive);
    }

    @PatchMapping("/{id}")
    public DataObjectResponse patch(@PathVariable UUID id, @Valid @RequestBody DataObjectPatchRequest request) {
        return service.patch(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable UUID id) {
        service.deactivate(id);
    }
}
