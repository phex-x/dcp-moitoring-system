package com.bank.dcp.monitoring.measurement.dto;
import java.math.BigDecimal;
import io.swagger.v3.oas.annotations.media.Schema;
@Schema(description="Статистика выбранных измерений; энергия не восстанавливается из мощности")
public record MeasurementAggregateResponse(
 @Schema(description="Количество измерений") long count,
 @Schema(description="Минимальная мощность, W; null для пустой выборки", nullable=true) BigDecimal minPowerW,
 @Schema(description="Максимальная мощность, W; null для пустой выборки", nullable=true) BigDecimal maxPowerW,
 @Schema(description="Средняя мощность измерений, W, HALF_UP до 6 знаков; null для пустой выборки", nullable=true) BigDecimal averagePowerW,
 @Schema(description="Сумма энергии интервалов, kWh; null интервалы считаются нулём") BigDecimal totalEnergyKwh) {}
