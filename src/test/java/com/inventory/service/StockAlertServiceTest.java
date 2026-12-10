package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.StockNotificationDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.Product;
import com.inventory.model.StockNotification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StockAlertServiceTest {
    private static final String URL = "jdbc:h2:mem:stock_alert_service_tests;DB_CLOSE_DELAY=-1";

    @BeforeEach
    void createSchema() throws Exception {
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS stock_notifications");
            s.execute("DROP TABLE IF EXISTS products");
            s.execute("CREATE TABLE products(id INT PRIMARY KEY, name VARCHAR(100) NOT NULL)");
            s.execute("CREATE TABLE stock_notifications(id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "product_id INT NOT NULL UNIQUE, quantity INT NOT NULL, minimum_stock INT NOT NULL, " +
                "status VARCHAR(30) NOT NULL, is_read BOOLEAN NOT NULL DEFAULT FALSE, " +
                "active BOOLEAN NOT NULL DEFAULT TRUE, updated_at TIMESTAMP NOT NULL, " +
                "FOREIGN KEY(product_id) REFERENCES products(id) ON DELETE CASCADE)");
            s.execute("INSERT INTO products(id,name) VALUES(1,'Desk Lamp')");
        }
    }

    @Test
    void classifiesLowCriticalAndOutOfStockLevels() {
        assertEquals("Out of Stock", StockAlertService.statusFor(0, 10));
        assertEquals("Critical Stock", StockAlertService.statusFor(5, 10));
        assertEquals("Low Stock", StockAlertService.statusFor(6, 10));
        assertNull(StockAlertService.statusFor(11, 10));
        assertNull(StockAlertService.statusFor(1, 0));
        assertThrows(InventoryException.class, () -> StockAlertService.statusFor(-1, 10));
    }

    @Test
    void reusesOneUnresolvedAlertAndResetsReadStateWhenStockChanges() {
        AtomicReference<Product> current =
            new AtomicReference<>(new Product(1, "Desk Lamp", "Lighting", "GENERAL", 25, 5, 10));
        ProductDao products = new ProductDao() {
            @Override
            public List<Product> findAll() {
                return List.of(current.get());
            }
        };
        StockNotificationDao notifications = new StockNotificationDao(StockAlertServiceTest::connection);
        StockAlertService service = new StockAlertService(products, notifications);

        StockAlertService.NotificationSummary first = service.notifications();
        assertEquals(1, first.notifications().size());
        long alertId = first.notifications().get(0).id();
        service.markRead(alertId);
        assertEquals(0, service.notifications().unreadCount());
        assertEquals(1, service.notifications().notifications().size());
        assertTrue(service.notifications().notifications().get(0).read());

        current.set(new Product(1, "Desk Lamp", "Lighting", "GENERAL", 25, 3, 10));
        StockAlertService.NotificationSummary changed = service.notifications();
        assertEquals(1, changed.notifications().size());
        assertEquals(alertId, changed.notifications().get(0).id());
        assertFalse(changed.notifications().get(0).read());
        assertEquals(3, changed.notifications().get(0).quantity());

        current.set(new Product(1, "Desk Lamp", "Lighting", "GENERAL", 25, 11, 10));
        assertTrue(service.notifications().notifications().isEmpty());

        current.set(new Product(1, "Desk Lamp", "Lighting", "GENERAL", 25, 0, 10));
        StockNotification reopened = service.notifications().notifications().get(0);
        assertEquals(alertId, reopened.id());
        assertEquals("Out of Stock", reopened.status());
        assertEquals(1, service.notifications().notifications().size());
    }

    private static Connection connection() throws java.sql.SQLException {
        return DriverManager.getConnection(URL, "sa", "");
    }
}
