package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.SaleDao;
import com.inventory.db.SupplierDao;
import com.inventory.db.OrderDao;
import com.inventory.db.RestockDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.*;
import com.inventory.model.Supplier;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** Business logic. Uses List, Map, Queue and Comparator from the Collections framework. */
public class InventoryService {
    private final ProductDao productDao = new ProductDao();
    private final SaleDao saleDao = new SaleDao();
    private final SupplierDao supplierDao = new SupplierDao();
    private final OrderDao orderDao = new OrderDao();
    private final RestockDao restockDao = new RestockDao();
    private final DemandEstimator estimator = new DemandEstimator();
    private final ForecastService forecastService = new ForecastService();
    private final StockAlertService stockAlertService = new StockAlertService();
    private final Queue<StockRequest> pending = new LinkedList<>();   // FIFO queue of restock requests
    private int requestSeq = 1;

    private static final Map<String, Comparator<Product>> SORTS = new HashMap<>();
    static {
        SORTS.put("name", Comparator.comparing(p -> p.getName().toLowerCase()));
        SORTS.put("quantity", Comparator.comparingInt(Product::getQuantity));
        SORTS.put("price", Comparator.comparingDouble(Product::getPrice));
    }

    public List<Product> listProducts(String query, String sort) {
        List<Product> list = productDao.findAll();
        if (query != null && !query.isBlank()) {
            String q = query.toLowerCase(Locale.ROOT);
            list = list.stream().filter(p -> p.getName().toLowerCase(Locale.ROOT).contains(q)
                    || (p.getCategory() != null && p.getCategory().toLowerCase(Locale.ROOT).contains(q)))
                    .collect(Collectors.toList());
        }
        Comparator<Product> cmp = SORTS.get(sort == null ? "" : sort);
        if (cmp != null) list.sort(cmp);
        return list;
    }

    public Product addProduct(String type, String name, String category, double price, double purchasePrice,
                              int qty, int reorder) {
        if (name == null || name.isBlank()) throw new InventoryException("Product name is required");
        if (!Double.isFinite(price) || price < 0 || !Double.isFinite(purchasePrice) || purchasePrice < 0 || qty < 0 || reorder < 0) {
            throw new InventoryException("Prices must be finite and non-negative; quantity and reorder level cannot be negative");
        }
        Product p = ProductFactory.create(0, type, name.trim(), category == null ? "" : category.trim(),
            price, purchasePrice, qty, reorder);
        int id = productDao.insert(p);
        return productDao.findById(id);
    }

    public Product updateProduct(int id, String type, String name, String category, double price,
                                 double purchasePrice, int qty, int reorder) {
        if (name == null || name.isBlank()) throw new InventoryException("Product name is required");
        if (!Double.isFinite(price) || price < 0 || !Double.isFinite(purchasePrice) || purchasePrice < 0 || qty < 0 || reorder < 0) {
            throw new InventoryException("Prices must be finite and non-negative; quantity and reorder level cannot be negative");
        }
        Product existing = productDao.findById(id);
        if (qty != existing.getQuantity()) {
            throw new InventoryException("Use a sale or a received restock to change available stock");
        }
        Product updated = ProductFactory.create(id, type, name.trim(),
            category == null ? "" : category.trim(), price, purchasePrice, qty, reorder);
        productDao.update(updated);
        return productDao.findById(id);
    }

    public List<Supplier> suppliers(String query) { return supplierDao.findAll(query); }

    public Supplier addSupplier(String name, String email, String phone, String address, String productsSupplied) {
        if (name == null || name.isBlank()) throw new InventoryException("Supplier name is required");
        validateSupplierEmail(email);
        return supplierDao.insert(new Supplier(0, name.trim(), clean(email), clean(phone), clean(address), clean(productsSupplied)));
    }

    public Supplier updateSupplier(int id, String name, String email, String phone, String address, String productsSupplied) {
        if (id <= 0 || name == null || name.isBlank()) throw new InventoryException("Supplier ID and name are required");
        validateSupplierEmail(email);
        return supplierDao.update(new Supplier(id, name.trim(), clean(email), clean(phone), clean(address), clean(productsSupplied)));
    }

    public void deleteSupplier(int id) {
        if (id <= 0) throw new InventoryException("Invalid supplier ID");
        supplierDao.delete(id);
    }

    public List<com.inventory.model.Restock> restocks(String status, Integer supplierId) {
        if (status != null && !status.isBlank()
                && !List.of("PENDING", "RECEIVED").contains(status.toUpperCase(Locale.ROOT))) {
            throw new InventoryException("Restock status must be PENDING or RECEIVED");
        }
        if (supplierId != null && supplierId <= 0) throw new InventoryException("Invalid supplier ID");
        return restockDao.findAll(status == null ? null : status.toUpperCase(Locale.ROOT), supplierId);
    }

    public com.inventory.model.Restock createRestock(int productId, int quantity, int supplierId,
                                                     double unitCost, LocalDate restockDate) {
        if (productId <= 0 || supplierId <= 0 || quantity <= 0 || !Double.isFinite(unitCost) || unitCost < 0) {
            throw new InventoryException("Product, supplier, positive quantity, and valid purchase cost are required");
        }
        productDao.findById(productId);
        return restockDao.create(productId, supplierId, quantity, unitCost,
            restockDate == null ? LocalDate.now() : restockDate);
    }

    public com.inventory.model.Restock receiveRestock(long id) {
        if (id <= 0) throw new InventoryException("Invalid restock ID");
        return restockDao.receive(id);
    }

    private void validateSupplierEmail(String email) {
        if (email != null && !email.isBlank()
                && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new InventoryException("Enter a valid supplier email address");
        }
    }

    private String clean(String value) { return value == null ? "" : value.trim(); }

    public void deleteProduct(int id) { productDao.delete(id); }

    public synchronized Product stockIn(int id, int qty) {
        if (qty <= 0) throw new InventoryException("Quantity must be positive");
        Product p = productDao.findById(id);
        if (qty > Integer.MAX_VALUE - p.getQuantity()) {
            throw new InventoryException("Stock quantity exceeds the maximum supported value");
        }
        productDao.updateQuantity(id, p.getQuantity() + qty);
        return productDao.findById(id);
    }

    public synchronized Sale sell(int id, int qty) {
        return saleDao.recordSale(id, qty, LocalDate.now());
    }

    public List<Sale> recentSales() { return saleDao.recent(50); }

    public List<Suggestion> suggestions() {
        LocalDate since = LocalDate.now().minusDays(DemandEstimator.WINDOW_DAYS);
        List<Suggestion> out = new ArrayList<>();
        Map<Integer, Integer> unitsSold = saleDao.unitsSoldByProductSince(since);
        for (Product p : productDao.findAll()) {
            out.add(estimator.estimate(p, unitsSold.getOrDefault(p.getId(), 0)));
        }
        Map<String, Integer> rank = Map.of("OUT", 0, "LOW", 1, "OK", 2);
        out.sort(Comparator.comparing((Suggestion s) -> rank.get(s.status())).thenComparingDouble(Suggestion::daysLeft));
        return out;
    }

    public DemandForecast forecast(int productId) {
        return forecastService.forecast(productId);
    }

    public StockAlertService.NotificationSummary stockNotifications() {
        return stockAlertService.notifications();
    }

    public void markStockNotificationRead(long id) {
        stockAlertService.markRead(id);
    }

    public synchronized StockRequest queueRequest(int productId, int qty) {
        if (qty <= 0) throw new InventoryException("Quantity must be positive");
        Product p = productDao.findById(productId);
        StockRequest r = new StockRequest(requestSeq++, productId, p.getName(), qty,
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd MMM HH:mm")));
        pending.offer(r);
        return r;
    }

    public synchronized List<StockRequest> pendingRequests() { return new ArrayList<>(pending); }

    /** Receives the oldest request (FIFO) and adds the stock. */
    public synchronized StockRequest fulfilNext() {
        StockRequest r = pending.peek();
        if (r == null) throw new InventoryException("No pending requests");
        stockIn(r.getProductId(), r.getQuantity());
        pending.remove();
        return r;
    }

    public Map<String, Object> report() {
        List<Product> all = productDao.findAll();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalProducts", all.size());
        m.put("totalStock", all.stream().mapToInt(Product::getQuantity).sum());
        m.put("stockValue", all.stream().mapToDouble(Product::costValue).sum());
        m.put("lowStock", suggestions().stream().filter(s -> !s.status().equals("OK")).count());
        m.put("revenue", saleDao.totalRevenue());
        m.put("unitsSold", (int) saleDao.totalUnits());
        m.put("totalSales", saleDao.all().size());
        m.put("totalOrders", orderDao.findAll(null, null, null, null).size());
        LocalDate today = LocalDate.now();
        m.put("todaySales", saleDao.summary(today, today.plusDays(1)));
        LocalDate month = today.withDayOfMonth(1);
        m.put("monthlySales", saleDao.summary(month, month.plusMonths(1)));
        List<com.inventory.model.Restock> allRestocks = restockDao.findAll(null, null);
        m.put("pendingRestock", allRestocks.stream().filter(r -> "PENDING".equals(r.status())).count());
        m.put("recentSales", saleDao.recent(5));
        m.put("recentRestocks", allRestocks.stream().limit(5).toList());
        m.put("outOfStock", all.stream().filter(p -> p.getQuantity() == 0).count());
        m.put("topSellers", saleDao.topSellers(5));
        List<Map<String, Object>> sellers = saleDao.topSellers(Integer.MAX_VALUE);
        m.put("leastSeller", sellers.isEmpty() ? null : sellers.get(sellers.size() - 1));
        Map<String, Long> byCat = all.stream().collect(Collectors.groupingBy(
            p -> p.getCategory().isBlank() ? "Uncategorised" : p.getCategory(), TreeMap::new, Collectors.counting()));
        m.put("byCategory", byCat);
        return m;
    }
}
