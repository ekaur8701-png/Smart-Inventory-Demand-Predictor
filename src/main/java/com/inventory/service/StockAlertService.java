package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.StockNotificationDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.StockNotification;

import java.util.List;

public class StockAlertService {
    private final ProductDao productDao;
    private final StockNotificationDao notificationDao;

    public StockAlertService() {
        this(new ProductDao(), new StockNotificationDao());
    }

    public StockAlertService(ProductDao productDao, StockNotificationDao notificationDao) {
        this.productDao = productDao;
        this.notificationDao = notificationDao;
    }

    public NotificationSummary notifications() {
        notificationDao.synchronize(productDao.findAll());
        List<StockNotification> notifications = notificationDao.findActive();
        long unreadCount = notifications.stream().filter(notification -> !notification.read()).count();
        return new NotificationSummary(notifications, unreadCount);
    }

    public void markRead(long id) {
        notificationDao.markRead(id);
    }

    public static String statusFor(int quantity, int minimumStock) {
        if (quantity < 0 || minimumStock < 0) {
            throw new InventoryException("Stock quantity and minimum stock cannot be negative");
        }
        if (quantity == 0) return "Out of Stock";
        int criticalThreshold = minimumStock / 2 + minimumStock % 2;
        if (minimumStock > 0 && quantity <= criticalThreshold) return "Critical Stock";
        if (quantity <= minimumStock) return "Low Stock";
        return null;
    }

    public record NotificationSummary(List<StockNotification> notifications, long unreadCount) {}
}
