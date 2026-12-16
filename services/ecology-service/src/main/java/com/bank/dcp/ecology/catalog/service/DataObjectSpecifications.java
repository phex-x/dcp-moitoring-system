package com.bank.dcp.ecology.catalog.service;

import com.bank.dcp.ecology.catalog.dto.DataObjectFilter;
import com.bank.dcp.ecology.catalog.entity.DataObject;
import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import com.bank.dcp.ecology.common.validation.CatalogPredicates;
import com.bank.dcp.ecology.common.validation.CatalogValidation;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import org.springframework.data.jpa.domain.Specification;

final class DataObjectSpecifications {
    private DataObjectSpecifications() {}

    static Specification<DataObject> matching(DataObjectFilter filter) {
        String checksum = CatalogValidation.checksum(filter.getChecksum());
        return (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            if (filter.getStatus() != null) predicates.add(cb.equal(root.get("status"), filter.getStatus()));
            else if (!filter.isIncludeInactive()) predicates.add(cb.equal(root.get("status"), DataObjectStatus.ACTIVE));
            if (filter.getSourceId() != null) predicates.add(cb.equal(root.get("sourceId"), filter.getSourceId()));
            if (checksum != null) predicates.add(cb.equal(root.get("checksumSha256"), checksum));
            CatalogPredicates.contains(predicates, cb, root.get("name"), filter.getName());
            CatalogPredicates.contains(predicates, cb, root.get("category"), filter.getCategory());
            CatalogPredicates.contains(predicates, cb, root.get("ownerRef"), filter.getOwner());
            CatalogPredicates.equalIgnoringCase(predicates, cb, root.get("dataType"), filter.getDataType());
            CatalogPredicates.range(predicates, cb, root.<Long>get("sizeBytes"), filter.getMinSizeBytes(), filter.getMaxSizeBytes());
            CatalogPredicates.range(predicates, cb, root.<Instant>get("createdAtSource"), filter.getCreatedFrom(), filter.getCreatedTo());
            CatalogPredicates.range(predicates, cb, root.<Instant>get("modifiedAtSource"), filter.getModifiedFrom(), filter.getModifiedTo());
            CatalogPredicates.range(predicates, cb, root.<Instant>get("lastAccessedAt"), filter.getLastAccessedFrom(), filter.getLastAccessedTo());
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
