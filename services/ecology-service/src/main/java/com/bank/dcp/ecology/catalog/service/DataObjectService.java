package com.bank.dcp.ecology.catalog.service;

import com.bank.dcp.ecology.catalog.dto.DataObjectCreateRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectFilter;
import com.bank.dcp.ecology.catalog.dto.DataObjectPatchRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectResponse;
import com.bank.dcp.ecology.catalog.entity.DataObject;
import com.bank.dcp.ecology.catalog.repository.DataObjectRepository;
import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.common.exception.ResourceConflictException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.bank.dcp.ecology.common.validation.CatalogValidation;
import com.bank.dcp.ecology.source.repository.DataSourceRepository;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class DataObjectService {
    private static final Set<String> SORT_FIELDS = Set.of("name", "sizeBytes", "recordCount", "createdAtSource",
            "modifiedAtSource", "lastAccessedAt", "discoveredAt", "updatedAt", "status", "versionNo");
    private final DataObjectRepository objects;
    private final DataSourceRepository sources;

    private final AuditService audit;

    public DataObjectService(DataObjectRepository objects, DataSourceRepository sources, AuditService audit) {
        this.audit = audit;
        this.objects = objects;
        this.sources = sources;
    }

    public PageResponse<DataObjectResponse> list(DataObjectFilter filter, int page, int size, String sort) {
        var pageable = CatalogValidation.page(page, size, sort, SORT_FIELDS);
        CatalogValidation.timeRange(filter.getCreatedFrom(), filter.getCreatedTo(), "createdAtSource");
        CatalogValidation.timeRange(filter.getModifiedFrom(), filter.getModifiedTo(), "modifiedAtSource");
        CatalogValidation.timeRange(filter.getLastAccessedFrom(), filter.getLastAccessedTo(), "lastAccessedAt");
        CatalogValidation.nonNegative(filter.getMinSizeBytes(), "minSizeBytes");
        CatalogValidation.nonNegative(filter.getMaxSizeBytes(), "maxSizeBytes");
        if (filter.getMinSizeBytes() != null && filter.getMaxSizeBytes() != null && filter.getMinSizeBytes() > filter.getMaxSizeBytes())
            throw new InvalidRequestException("minSizeBytes превышает maxSizeBytes");
        return PageResponse.from(objects.findAll(DataObjectSpecifications.matching(filter), pageable).map(DataObjectService::response));
    }

    public DataObjectResponse getById(UUID id, boolean includeInactive) {
        var object = objects.findById(id).orElseThrow(() -> notFound(id));
        if (!includeInactive && object.getStatus() != DataObjectStatus.ACTIVE) throw notFound(id);
        return response(object);
    }

    @Transactional
    public DataObjectResponse create(DataObjectCreateRequest request) {
        if (request.sourceId() == null) throw new InvalidRequestException("sourceId: обязательное значение");
        lockSource(request.sourceId(), true);
        String externalId = CatalogValidation.required(request.externalObjectId(), 255, "externalObjectId");
        if (objects.existsBySourceIdAndExternalObjectId(request.sourceId(), externalId))
            throw new ResourceConflictException("Объект с таким внешним идентификатором уже существует в источнике");
        if (request.parentObjectId() != null) {
            var parent = objects.findById(request.parentObjectId())
                    .orElseThrow(() -> new ResourceNotFoundException("Родительский объект не найден"));
            if (!parent.getSourceId().equals(request.sourceId()) || parent.getStatus() != DataObjectStatus.ACTIVE)
                throw new BusinessRuleViolationException("Родитель должен быть активным объектом того же источника");
        }
        var object = new DataObject();
        object.setSourceId(request.sourceId());
        object.setExternalObjectId(externalId);
        object.setName(CatalogValidation.required(request.name(), 255, "name"));
        object.setDataType(CatalogValidation.required(request.dataType(), 64, "dataType"));
        object.setCategory(CatalogValidation.optional(request.category(), 100, "category"));
        object.setOwnerRef(CatalogValidation.optional(request.ownerRef(), 255, "ownerRef"));
        object.setSizeBytes(request.sizeBytes());
        object.setRecordCount(request.recordCount());
        object.setCreatedAtSource(request.createdAtSource());
        object.setModifiedAtSource(request.modifiedAtSource());
        object.setLastAccessedAt(request.lastAccessedAt());
        object.setRetentionUntil(request.retentionUntil());
        object.setChecksumSha256(CatalogValidation.checksum(request.checksumSha256()));
        object.setParentObjectId(request.parentObjectId());
        object.setVersionNo(request.versionNo());
        object.setDerived(Boolean.TRUE.equals(request.isDerived()));
        object.setMetadata(request.metadata() == null ? null : new LinkedHashMap<>(request.metadata()));
        object.setStatus(DataObjectStatus.ACTIVE);
        validate(object);
        var result = response(objects.saveAndFlush(object));
        audit.recordChange("DATA_OBJECT_CREATED", "DATA_OBJECT", result.id(), null, result);
        return result;
    }

    @Transactional
    public DataObjectResponse patch(UUID id, DataObjectPatchRequest request) {
        UUID sourceId = objects.findSourceIdById(id).orElseThrow(() -> notFound(id));
        lockSource(sourceId, true);
        var object = objects.findById(id).orElseThrow(() -> notFound(id));
        var before = response(object);
        if (request.name() != null) object.setName(CatalogValidation.required(request.name(), 255, "name"));
        if (request.dataType() != null) object.setDataType(CatalogValidation.required(request.dataType(), 64, "dataType"));
        if (request.category() != null) object.setCategory(CatalogValidation.optional(request.category(), 100, "category"));
        if (request.ownerRef() != null) object.setOwnerRef(CatalogValidation.optional(request.ownerRef(), 255, "ownerRef"));
        if (request.sizeBytes() != null) object.setSizeBytes(request.sizeBytes());
        if (request.recordCount() != null) object.setRecordCount(request.recordCount());
        if (request.createdAtSource() != null) object.setCreatedAtSource(request.createdAtSource());
        if (request.modifiedAtSource() != null) object.setModifiedAtSource(request.modifiedAtSource());
        if (request.lastAccessedAt() != null) object.setLastAccessedAt(request.lastAccessedAt());
        if (request.retentionUntil() != null) object.setRetentionUntil(request.retentionUntil());
        if (request.checksumSha256() != null) object.setChecksumSha256(CatalogValidation.checksum(request.checksumSha256()));
        if (request.versionNo() != null) object.setVersionNo(request.versionNo());
        if (request.isDerived() != null) object.setDerived(request.isDerived());
        if (request.metadata() != null) object.setMetadata(new LinkedHashMap<>(request.metadata()));
        if (request.status() != null) object.setStatus(request.status());
        validate(object);
        if (before.equals(response(object))) return before;
        var result = response(objects.saveAndFlush(object));
        audit.recordChange("DATA_OBJECT_UPDATED", "DATA_OBJECT", id, before, result);
        return result;
    }

    @Transactional
    public void deactivate(UUID id) {
        UUID sourceId = objects.findSourceIdById(id).orElseThrow(() -> notFound(id));
        lockSource(sourceId, false);
        var object = objects.findById(id).orElseThrow(() -> notFound(id));
        if (object.getStatus() != DataObjectStatus.INACTIVE) {
            var before = response(object);
            object.setStatus(DataObjectStatus.INACTIVE);
            objects.saveAndFlush(object);
            audit.recordChange("DATA_OBJECT_DEACTIVATED", "DATA_OBJECT", id, before, response(object));
        }
    }

    private void lockSource(UUID id, boolean requireActive) {
        var source = sources.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Источник не найден: " + id));
        if (requireActive && source.getStatus() != DataSourceStatus.ACTIVE)
            throw new BusinessRuleViolationException("Для создания или изменения объекта требуется активный источник");
    }

    private static void validate(DataObject object) {
        CatalogValidation.nonNegative(object.getSizeBytes(), "sizeBytes");
        CatalogValidation.nonNegative(object.getRecordCount(), "recordCount");
        if (object.getVersionNo() != null && object.getVersionNo() < 1)
            throw new InvalidRequestException("versionNo должен быть положительным");
        CatalogValidation.timeRange(object.getCreatedAtSource(), object.getModifiedAtSource(), "createdAtSource/modifiedAtSource");
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Объект каталога не найден: " + id);
    }

    private static DataObjectResponse response(DataObject object) {
        return new DataObjectResponse(object.getId(), object.getSourceId(), object.getExternalObjectId(), object.getName(),
                object.getDataType(), object.getCategory(), object.getOwnerRef(), object.getSizeBytes(), object.getRecordCount(),
                object.getCreatedAtSource(), object.getModifiedAtSource(), object.getLastAccessedAt(), object.getRetentionUntil(),
                object.getChecksumSha256(), object.getParentObjectId(), object.getVersionNo(), object.isDerived(), object.getMetadata(),
                object.getDiscoveredAt(), object.getUpdatedAt(), object.getStatus());
    }
}
