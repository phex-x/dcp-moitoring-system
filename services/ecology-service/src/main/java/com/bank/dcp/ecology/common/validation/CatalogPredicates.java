package com.bank.dcp.ecology.common.validation;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import java.util.List;
import java.util.Locale;

public final class CatalogPredicates {
    private CatalogPredicates() {}

    public static void contains(List<Predicate> predicates, CriteriaBuilder cb, Path<String> field, String value) {
        if (value != null && !value.isBlank())
            predicates.add(cb.like(cb.lower(field), CatalogValidation.likePattern(value.strip()), '\\'));
    }

    public static void equalIgnoringCase(List<Predicate> predicates, CriteriaBuilder cb, Path<String> field, String value) {
        if (value != null && !value.isBlank())
            predicates.add(cb.equal(cb.lower(field), value.strip().toLowerCase(Locale.ROOT)));
    }

    public static <T extends Comparable<? super T>> void range(List<Predicate> predicates, CriteriaBuilder cb,
            Path<T> field, T lower, T upper) {
        if (lower != null) predicates.add(cb.greaterThanOrEqualTo(field, lower));
        if (upper != null) predicates.add(cb.lessThanOrEqualTo(field, upper));
    }
}
