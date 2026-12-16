package com.bank.dcp.ecology.source.service;

import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.validation.CatalogPredicates;
import com.bank.dcp.ecology.source.dto.DataSourceFilter;
import com.bank.dcp.ecology.source.entity.DataSource;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import org.springframework.data.jpa.domain.Specification;

final class DataSourceSpecifications {
    private DataSourceSpecifications() {}

    static Specification<DataSource> matching(DataSourceFilter filter) {
        return (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            if (filter.getStatus() != null) predicates.add(cb.equal(root.get("status"), filter.getStatus()));
            else if (!filter.isIncludeInactive()) predicates.add(cb.equal(root.get("status"), DataSourceStatus.ACTIVE));
            if (filter.getType() != null) predicates.add(cb.equal(root.get("type"), filter.getType()));
            if (filter.getOwnerUserId() != null) predicates.add(cb.equal(root.get("ownerUserId"), filter.getOwnerUserId()));
            CatalogPredicates.contains(predicates, cb, root.get("name"), filter.getName());
            CatalogPredicates.contains(predicates, cb, root.get("department"), filter.getDepartment());
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
