package com.inventory.model;

import java.util.List;

public record DemandForecast(int productId, String productName, int currentStock, int minimumStock,
                             boolean available, String message, long historicalSales30Days,
                             long currentSales7Days, Double weightedAverageDaily,
                             Long demandNext7Days, Long demandNext30Days, Long recommendedStock,
                             Long suggestedReplenishment, List<ForecastPoint> history,
                             List<ForecastPoint> forecast) {}
