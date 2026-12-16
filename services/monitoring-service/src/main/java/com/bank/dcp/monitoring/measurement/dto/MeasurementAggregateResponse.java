package com.bank.dcp.monitoring.measurement.dto;
import java.math.BigDecimal;
public record MeasurementAggregateResponse(
  long count,
  BigDecimal minPowerW,
  BigDecimal maxPowerW,
  BigDecimal averagePowerW,
  BigDecimal totalEnergyKwh) {}
