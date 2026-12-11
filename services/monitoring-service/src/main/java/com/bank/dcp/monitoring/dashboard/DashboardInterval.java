package com.bank.dcp.monitoring.dashboard;

import com.bank.dcp.monitoring.common.Constants;

public enum DashboardInterval {
    HOUR(Constants.Dashboard.HOUR_INTERVAL),
    DAY(Constants.Dashboard.DAY_INTERVAL);

    private final String databaseTruncationUnit;

    DashboardInterval(String databaseTruncationUnit) {
        this.databaseTruncationUnit = databaseTruncationUnit;
    }

    public String getDatabaseTruncationUnit() {
        return databaseTruncationUnit;
    }
}
