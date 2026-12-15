package com.bank.dcp.monitoring.server.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.server.dto.ServerPatchRequest;
import com.bank.dcp.monitoring.server.dto.ServerRequest;
import com.bank.dcp.monitoring.server.dto.ServerResponse;
import com.bank.dcp.monitoring.server.service.ServerService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@Tag(name = "Серверы")
@RestController
@RequestMapping(Constants.Api.SERVERS)
@RequiredArgsConstructor
public class ServerController {
    private final ServerService serverService;

    @GetMapping
    @Operation(summary = "Получить список серверов", description = "Постраничный список. page начинается с 0; size по умолчанию 20, максимум 100. Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public Page<ServerResponse> list(@ParameterObject @PageableDefault(size = Constants.Pagination.DEFAULT_PAGE_SIZE) Pageable pageable) {
        return serverService.list(pageable);
    }

    @GetMapping(Constants.Api.RESOURCE_ID)
    @Operation(summary = "Получить сервер по UUID", description = "Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public ServerResponse getById(@PathVariable UUID id) {
        return serverService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Создать сервер", description = "Роли: ADMIN, STORAGE_ADMIN.")
    public ServerResponse create(@Valid @RequestBody ServerRequest request) {
        return serverService.create(request);
    }

    @PatchMapping(Constants.Api.RESOURCE_ID)
    @Operation(summary = "Частично обновить сервер", description = "Поля со значением null пропускаются. Роли: ADMIN, STORAGE_ADMIN.")
    public ServerResponse patch(@PathVariable UUID id, @Valid @RequestBody ServerPatchRequest request) {
        return serverService.patch(id, request);
    }

    @DeleteMapping(Constants.Api.RESOURCE_ID)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Деактивировать сервер", description = "Логическая деактивация; запись сохраняется. Роли: ADMIN, STORAGE_ADMIN.")
    public void deactivate(@PathVariable UUID id) {
        serverService.deactivate(id);
    }
}
