package com.bank.dcp.ecology.catalog.dto;

import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import java.util.UUID;

public class DataObjectFilter {
    private UUID sourceId;
    private String name;
    private String category;
    private String dataType;
    private String owner;
    private String checksum;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant createdFrom;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant createdTo;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant modifiedFrom;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant modifiedTo;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant lastAccessedFrom;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant lastAccessedTo;
    private Long minSizeBytes;
    private Long maxSizeBytes;
    private DataObjectStatus status;
    private boolean includeInactive;
    public UUID getSourceId() { return sourceId; }
    public void setSourceId(UUID sourceId) { this.sourceId = sourceId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getDataType() { return dataType; }
    public void setDataType(String dataType) { this.dataType = dataType; }
    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }
    public Instant getCreatedFrom() { return createdFrom; }
    public void setCreatedFrom(Instant createdFrom) { this.createdFrom = createdFrom; }
    public Instant getCreatedTo() { return createdTo; }
    public void setCreatedTo(Instant createdTo) { this.createdTo = createdTo; }
    public Instant getModifiedFrom() { return modifiedFrom; }
    public void setModifiedFrom(Instant modifiedFrom) { this.modifiedFrom = modifiedFrom; }
    public Instant getModifiedTo() { return modifiedTo; }
    public void setModifiedTo(Instant modifiedTo) { this.modifiedTo = modifiedTo; }
    public Instant getLastAccessedFrom() { return lastAccessedFrom; }
    public void setLastAccessedFrom(Instant lastAccessedFrom) { this.lastAccessedFrom = lastAccessedFrom; }
    public Instant getLastAccessedTo() { return lastAccessedTo; }
    public void setLastAccessedTo(Instant lastAccessedTo) { this.lastAccessedTo = lastAccessedTo; }
    public Long getMinSizeBytes() { return minSizeBytes; }
    public void setMinSizeBytes(Long minSizeBytes) { this.minSizeBytes = minSizeBytes; }
    public Long getMaxSizeBytes() { return maxSizeBytes; }
    public void setMaxSizeBytes(Long maxSizeBytes) { this.maxSizeBytes = maxSizeBytes; }
    public DataObjectStatus getStatus() { return status; }
    public void setStatus(DataObjectStatus status) { this.status = status; }
    public boolean isIncludeInactive() { return includeInactive; }
    public void setIncludeInactive(boolean includeInactive) { this.includeInactive = includeInactive; }
}
