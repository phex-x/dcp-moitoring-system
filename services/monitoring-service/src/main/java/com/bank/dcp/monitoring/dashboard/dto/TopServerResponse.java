package com.bank.dcp.monitoring.dashboard.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record TopServerResponse(UUID serverId, String serverName, BigDecimal energyKwh,
                                BigDecimal avgPowerW, long measurementCount) {}
