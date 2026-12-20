package com.bank.dcp.monitoring.datacenter.service;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.PageableValidator;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import com.bank.dcp.monitoring.common.exception.BusinessRuleViolationException;
import com.bank.dcp.monitoring.common.exception.ResourceNotFoundException;
import com.bank.dcp.monitoring.datacenter.dto.DataCenterPatchRequest;
import com.bank.dcp.monitoring.datacenter.dto.DataCenterRequest;
import com.bank.dcp.monitoring.datacenter.dto.DataCenterResponse;
import com.bank.dcp.monitoring.datacenter.entity.DataCenter;
import com.bank.dcp.monitoring.datacenter.mapper.DataCenterMapper;
import com.bank.dcp.monitoring.datacenter.repository.DataCenterRepository;
import lombok.RequiredArgsConstructor;
import com.bank.dcp.monitoring.audit.MonitoringAuditService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DataCenterService {
    private final MonitoringAuditService audit;
    private final DataCenterRepository repository;
    private final DataCenterMapper mapper;

    public Page<DataCenterResponse> list(Pageable pageable) {
        Pageable safePageable = PageableValidator.validate(
                pageable,
                Constants.SortFields.NAME,
                Constants.SortFields.CODE,
                Constants.SortFields.NAME,
                Constants.SortFields.LOCATION,
                Constants.SortFields.STATUS,
                Constants.SortFields.CREATED_AT
        );

        return repository.findAll(safePageable).map(mapper::toResponse);
    }

    public DataCenterResponse getById(UUID id) {
        return mapper.toResponse(getDataCenterById(id));
    }

    @Transactional
    public DataCenterResponse create(DataCenterRequest request) {
        DataCenter entity = mapper.toEntity(request);
        DataCenter savedEntity = repository.saveAndFlush(entity);

        var response = mapper.toResponse(savedEntity);
        audit.append("CREATE", "DATA_CENTER", savedEntity.getId(), null, response);
        return response;
    }

    @Transactional
    public DataCenterResponse patch(UUID id, DataCenterPatchRequest request) {
        DataCenter entity = repository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.DATA_CENTER, id));
        var before = mapper.toResponse(entity);
        if (Objects.nonNull(request.status()) && !entity.getStatus().canTransitionTo(request.status())) {
            throw new BusinessRuleViolationException(Constants.Messages.INVALID_INFRASTRUCTURE_STATUS_TRANSITION);
        }
        mapper.patch(request, entity);

        DataCenter savedEntity = repository.saveAndFlush(entity);
        var response = mapper.toResponse(savedEntity);
        audit.append("PATCH", "DATA_CENTER", id, before, response);
        return response;
    }

    @Transactional
    public void deactivate(UUID id) {
        DataCenter entity = repository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.DATA_CENTER, id));
        var before = mapper.toResponse(entity);
        if (!entity.getStatus().canTransitionTo(InfrastructureStatus.INACTIVE)) {
            throw new BusinessRuleViolationException(Constants.Messages.DECOMMISSIONED_INFRASTRUCTURE_DEACTIVATION);
        }
        mapper.deactivate(entity);
        repository.saveAndFlush(entity);
        audit.append("DEACTIVATE", "DATA_CENTER", id, before, mapper.toResponse(entity));
    }

    private DataCenter getDataCenterById(UUID id) {
        return repository.getDataCenterById(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.DATA_CENTER, id));
    }
}
