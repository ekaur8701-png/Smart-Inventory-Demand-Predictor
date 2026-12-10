package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.SaleDao;
import com.inventory.exception.InventoryException;
import com.inventory.exception.ProductNotFoundException;
import com.inventory.model.DemandForecast;
import com.inventory.model.Product;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForecastServiceTest {
    private static final Product PRODUCT =
        new Product(4, "Desk Lamp", "Lighting", "GENERAL", 25, 20, 10);

    @Test
    void forecastsFromWeightedSalesAndCalculatesStockRecommendation() {
        Map<LocalDate, Long> sales = new HashMap<>();
        LocalDate firstDay = LocalDate.now().minusDays(ForecastService.HISTORY_DAYS - 1L);
        for (int day = 0; day < ForecastService.HISTORY_DAYS; day++) {
            sales.put(firstDay.plusDays(day), day == ForecastService.HISTORY_DAYS - 1 ? 4L : 1L);
        }

        DemandForecast forecast = service(sales).forecast(PRODUCT.getId());

        assertTrue(forecast.available());
        assertEquals(33L, forecast.historicalSales30Days());
        assertEquals(10L, forecast.currentSales7Days());
        assertEquals(555.0 / 465.0, forecast.weightedAverageDaily(), 0.0001);
        assertEquals(9L, forecast.demandNext7Days());
        assertEquals(36L, forecast.demandNext30Days());
        assertEquals(46L, forecast.recommendedStock());
        assertEquals(26L, forecast.suggestedReplenishment());
        assertEquals(ForecastService.HISTORY_DAYS, forecast.history().size());
        assertEquals(ForecastService.HISTORY_DAYS, forecast.forecast().size());
    }

    @Test
    void leavesPredictionsUnavailableWithInsufficientSalesHistory() {
        Map<LocalDate, Long> sales = new HashMap<>();
        for (int day = 0; day < ForecastService.MIN_SALES_DAYS - 1; day++) {
            sales.put(LocalDate.now().minusDays(day), 2L);
        }

        DemandForecast forecast = service(sales).forecast(PRODUCT.getId());

        assertFalse(forecast.available());
        assertNull(forecast.weightedAverageDaily());
        assertNull(forecast.demandNext7Days());
        assertNull(forecast.demandNext30Days());
        assertNull(forecast.recommendedStock());
        assertTrue(forecast.forecast().isEmpty());
        assertTrue(forecast.message().contains("7 distinct sale days"));
    }

    @Test
    void validatesProductIdsAndMissingProducts() {
        ForecastService forecast = service(Map.of());

        assertThrows(InventoryException.class, () -> forecast.forecast(0));
        assertThrows(ProductNotFoundException.class, () -> forecast.forecast(99));
    }

    private ForecastService service(Map<LocalDate, Long> sales) {
        ProductDao products = new ProductDao() {
            @Override
            public Product findById(int id) {
                if (id != PRODUCT.getId()) throw new ProductNotFoundException(id);
                return PRODUCT;
            }
        };
        SaleDao saleDao = new SaleDao() {
            @Override
            public Map<LocalDate, Long> dailyUnitsByProduct(int id, LocalDate from, LocalDate to) {
                return sales;
            }
        };
        return new ForecastService(products, saleDao);
    }
}
