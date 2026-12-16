package com.bank.dcp.ecology.source.dto;

import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.enums.DataSourceType;
import java.util.UUID;

public class DataSourceFilter {
    private String name;
    private DataSourceType type;
    private UUID ownerUserId;
    private String department;
    private DataSourceStatus status;
    private boolean includeInactive;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public DataSourceType getType() { return type; }
    public void setType(DataSourceType type) { this.type = type; }
    public UUID getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(UUID ownerUserId) { this.ownerUserId = ownerUserId; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public DataSourceStatus getStatus() { return status; }
    public void setStatus(DataSourceStatus status) { this.status = status; }
    public boolean isIncludeInactive() { return includeInactive; }
    public void setIncludeInactive(boolean includeInactive) { this.includeInactive = includeInactive; }
}
