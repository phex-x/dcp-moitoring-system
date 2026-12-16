package com.bank.dcp.ecology.catalog.entity;

import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "data_objects")
public class DataObject {
    @Id
    private UUID id;
    @Column(name = "source_id", nullable = false, updatable = false)
    private UUID sourceId;
    @Column(name = "external_object_id", nullable = false, length = 255, updatable = false)
    private String externalObjectId;
    @Column(nullable = false, length = 255)
    private String name;
    @Column(name = "data_type", nullable = false, length = 64)
    private String dataType;
    @Column(length = 100)
    private String category;
    @Column(name = "owner_ref", length = 255)
    private String ownerRef;
    @Column(name = "size_bytes")
    private Long sizeBytes;
    @Column(name = "record_count")
    private Long recordCount;
    @Column(name = "created_at_source")
    private Instant createdAtSource;
    @Column(name = "modified_at_source")
    private Instant modifiedAtSource;
    @Column(name = "last_accessed_at")
    private Instant lastAccessedAt;
    @Column(name = "retention_until")
    private Instant retentionUntil;
    @Column(name = "checksum_sha256", length = 64)
    private String checksumSha256;
    @Column(name = "parent_object_id", updatable = false)
    private UUID parentObjectId;
    @Column(name = "version_no")
    private Integer versionNo;
    @Column(name = "is_derived", nullable = false)
    private boolean isDerived;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> metadata;
    @Column(name = "discovered_at", nullable = false, updatable = false)
    private Instant discoveredAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DataObjectStatus status = DataObjectStatus.ACTIVE;

    public DataObject() {}

    @PrePersist
    private void initialize() {
        Instant now = Instant.now();
        if (id == null) id = UUID.randomUUID();
        discoveredAt = now;
        updatedAt = now;
    }

    @PreUpdate
    private void updateTimestamp() { updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getSourceId() { return sourceId; }
    public void setSourceId(UUID sourceId) { this.sourceId = sourceId; }
    public String getExternalObjectId() { return externalObjectId; }
    public void setExternalObjectId(String externalObjectId) { this.externalObjectId = externalObjectId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDataType() { return dataType; }
    public void setDataType(String dataType) { this.dataType = dataType; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getOwnerRef() { return ownerRef; }
    public void setOwnerRef(String ownerRef) { this.ownerRef = ownerRef; }
    public Long getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(Long sizeBytes) { this.sizeBytes = sizeBytes; }
    public Long getRecordCount() { return recordCount; }
    public void setRecordCount(Long recordCount) { this.recordCount = recordCount; }
    public Instant getCreatedAtSource() { return createdAtSource; }
    public void setCreatedAtSource(Instant createdAtSource) { this.createdAtSource = createdAtSource; }
    public Instant getModifiedAtSource() { return modifiedAtSource; }
    public void setModifiedAtSource(Instant modifiedAtSource) { this.modifiedAtSource = modifiedAtSource; }
    public Instant getLastAccessedAt() { return lastAccessedAt; }
    public void setLastAccessedAt(Instant lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }
    public Instant getRetentionUntil() { return retentionUntil; }
    public void setRetentionUntil(Instant retentionUntil) { this.retentionUntil = retentionUntil; }
    public String getChecksumSha256() { return checksumSha256; }
    public void setChecksumSha256(String checksumSha256) { this.checksumSha256 = checksumSha256; }
    public UUID getParentObjectId() { return parentObjectId; }
    public void setParentObjectId(UUID parentObjectId) { this.parentObjectId = parentObjectId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public boolean isDerived() { return isDerived; }
    public void setDerived(boolean derived) { isDerived = derived; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
    public Instant getDiscoveredAt() { return discoveredAt; }
    public void setDiscoveredAt(Instant discoveredAt) { this.discoveredAt = discoveredAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public DataObjectStatus getStatus() { return status; }
    public void setStatus(DataObjectStatus status) { this.status = status; }
}
