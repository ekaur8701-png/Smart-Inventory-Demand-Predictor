package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.SaleDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.DemandForecast;
import com.inventory.model.ForecastPoint;
import com.inventory.model.Product;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ForecastService {
    public static final int HISTORY_DAYS = 30;
    public static final int CURRENT_DAYS = 7;
    public static final int MIN_SALES_DAYS = 7;

    private final ProductDao productDao;
    private final SaleDao saleDao;

    public ForecastService() {
        this(new ProductDao(), new SaleDao());
    }

    public ForecastService(ProductDao productDao, SaleDao saleDao) {
        this.productDao = productDao;
        this.saleDao = saleDao;
    }

    public DemandForecast forecast(int productId) {
        if (productId <= 0) throw new InventoryException("A valid product ID is required");

        Product product = productDao.findById(productId);
        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(HISTORY_DAYS - 1L);
        Map<LocalDate, Long> dailySales = saleDao.dailyUnitsByProduct(productId, firstDay, today.plusDays(1));
        List<ForecastPoint> history = new ArrayList<>();
        long historyTotal = 0;
        long currentTotal = 0;
        double weightedUnits = 0;
        int weightTotal = 0;
        long observedDays = dailySales.values().stream().filter(units -> units > 0).count();

        for (int day = 0; day < HISTORY_DAYS; day++) {
            LocalDate date = firstDay.plusDays(day);
            long units = dailySales.getOrDefault(date, 0L);
            historyTotal = addUnits(historyTotal, units);
            if (!date.isBefore(today.minusDays(CURRENT_DAYS - 1L))) {
                currentTotal = addUnits(currentTotal, units);
            }
            int weight = day + 1;
            weightedUnits += (double) units * weight;
            weightTotal += weight;
            history.add(new ForecastPoint(date.toString(), units));
        }

        if (observedDays < MIN_SALES_DAYS) {
            return new DemandForecast(product.getId(), product.getName(), product.getQuantity(),
                product.getReorderLevel(), false,
                "At least 7 distinct sale days in the last 30 days are needed to estimate demand.",
                historyTotal, currentTotal, null, null, null, null, null, history, List.of());
        }

        double average = weightedUnits / weightTotal;
        long demand7 = roundedDemand(average * CURRENT_DAYS);
        long demand30 = roundedDemand(average * HISTORY_DAYS);
        long recommendedStock;
        try {
            recommendedStock = Math.addExact(demand30, product.getReorderLevel());
        } catch (ArithmeticException e) {
            throw new InventoryException("The forecast exceeds the supported stock range", e);
        }
        long suggestedReplenishment = Math.max(0L, recommendedStock - product.getQuantity());
        List<ForecastPoint> forecast = new ArrayList<>();
        for (int day = 1; day <= HISTORY_DAYS; day++) {
            forecast.add(new ForecastPoint(today.plusDays(day).toString(), average));
        }
        return new DemandForecast(product.getId(), product.getName(), product.getQuantity(),
            product.getReorderLevel(), true, "Estimate based on a 30-day weighted moving average.",
            historyTotal, currentTotal, average, demand7, demand30, recommendedStock,
            suggestedReplenishment, history, forecast);
    }

    private long addUnits(long total, long units) {
        try {
            return Math.addExact(total, units);
        } catch (ArithmeticException e) {
            throw new InventoryException("Sales history exceeds the supported range", e);
        }
    }

    private long roundedDemand(double demand) {
        if (!Double.isFinite(demand) || demand < 0 || demand > Long.MAX_VALUE) {
            throw new InventoryException("The forecast exceeds the supported stock range");
        }
        return (long) Math.ceil(demand);
    }
}
