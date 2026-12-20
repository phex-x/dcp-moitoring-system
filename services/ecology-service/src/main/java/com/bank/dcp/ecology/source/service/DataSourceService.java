package com.bank.dcp.ecology.source.service;

import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.bank.dcp.ecology.common.validation.CatalogValidation;
import com.bank.dcp.ecology.source.dto.DataSourceCreateRequest;
import com.bank.dcp.ecology.source.dto.DataSourceFilter;
import com.bank.dcp.ecology.source.dto.DataSourcePatchRequest;
import com.bank.dcp.ecology.source.dto.DataSourceResponse;
import com.bank.dcp.ecology.source.entity.DataSource;
import com.bank.dcp.ecology.source.repository.DataSourceRepository;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class DataSourceService {
    private static final Set<String> SORT_FIELDS = Set.of("name", "type", "status", "department", "createdAt", "updatedAt");
    private final DataSourceRepository sources;

    private final AuditService audit;

    public DataSourceService(DataSourceRepository sources, AuditService audit) { this.sources = sources; this.audit = audit; }

    public PageResponse<DataSourceResponse> list(DataSourceFilter filter, int page, int size, String sort) {
        var pageable = CatalogValidation.page(page, size, sort, SORT_FIELDS);
        return PageResponse.from(sources.findAll(DataSourceSpecifications.matching(filter), pageable).map(DataSourceService::response));
    }

    public DataSourceResponse getById(UUID id, boolean includeInactive) {
        var source = sources.findById(id).orElseThrow(() -> notFound(id));
        if (!includeInactive && source.getStatus() != DataSourceStatus.ACTIVE) throw notFound(id);
        return response(source);
    }

    @Transactional
    public DataSourceResponse create(DataSourceCreateRequest request) {
        if (request.type() == null) throw new InvalidRequestException("type: обязательное значение");
        var source = new DataSource();
        source.setName(CatalogValidation.required(request.name(), 150, "name"));
        source.setType(request.type());
        source.setExternalRef(CatalogValidation.optional(request.externalRef(), 255, "externalRef"));
        source.setOwnerUserId(request.ownerUserId());
        source.setDepartment(CatalogValidation.optional(request.department(), 150, "department"));
        source.setStatus(DataSourceStatus.ACTIVE);
        var result = response(sources.saveAndFlush(source));
        audit.recordChange("DATA_SOURCE_CREATED", "DATA_SOURCE", result.id(), null, result);
        return result;
    }

    @Transactional
    public DataSourceResponse patch(UUID id, DataSourcePatchRequest request) {
        var source = sources.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        var before = response(source);
        if (request.name() != null) source.setName(CatalogValidation.required(request.name(), 150, "name"));
        if (request.type() != null) source.setType(request.type());
        if (request.externalRef() != null) source.setExternalRef(CatalogValidation.optional(request.externalRef(), 255, "externalRef"));
        if (request.ownerUserId() != null) source.setOwnerUserId(request.ownerUserId());
        if (request.department() != null) source.setDepartment(CatalogValidation.optional(request.department(), 150, "department"));
        if (request.status() != null) source.setStatus(request.status());
        if (before.equals(response(source))) return before;
        var result = response(sources.saveAndFlush(source));
        audit.recordChange("DATA_SOURCE_UPDATED", "DATA_SOURCE", id, before, result);
        return result;
    }

    @Transactional
    public void deactivate(UUID id) {
        var source = sources.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        if (source.getStatus() != DataSourceStatus.INACTIVE) {
            var before = response(source);
            source.setStatus(DataSourceStatus.INACTIVE);
            sources.saveAndFlush(source);
            audit.recordChange("DATA_SOURCE_DEACTIVATED", "DATA_SOURCE", id, before, response(source));
        }
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Источник не найден: " + id);
    }

    private static DataSourceResponse response(DataSource source) {
        return new DataSourceResponse(source.getId(), source.getName(), source.getType(), source.getExternalRef(),
                source.getOwnerUserId(), source.getDepartment(), source.getStatus(), source.getCreatedAt(), source.getUpdatedAt());
    }
}
