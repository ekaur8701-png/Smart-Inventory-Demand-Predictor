package com.inventory.web;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.inventory.exception.AuthenticationException;
import com.inventory.exception.InventoryException;
import com.inventory.exception.ProductNotFoundException;
import com.inventory.model.Product;
import com.inventory.service.AuthService;
import com.inventory.service.ChatbotService;
import com.inventory.service.CsvReportService;
import com.inventory.service.InventoryService;
import com.inventory.service.OrderService;
import com.inventory.service.CustomerCommunicationService;
import com.inventory.service.BusinessSettingsService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** REST API + static page server using the JDK built-in HttpServer (no framework needed). */
public class WebServer {
    private static final Map<String, String> IMAGE_TYPES = Map.of(
        "/images/pen.jpg", "image/jpeg",
        "/images/notebook.jpg", "image/jpeg",
        "/images/books.jpg", "image/jpeg",
        "/images/mouse.jpg", "image/jpeg",
        "/images/keyboard.jpg", "image/jpeg",
        "/images/headphones.jpg", "image/jpeg",
        "/images/calculator.jpg", "image/jpeg",
        "/images/cable.png", "image/png"
    );

    record ProductReq(String name, String category, String type, double price, double purchasePrice,
                      int quantity, int reorderLevel) {}
    record SupplierReq(String name, String email, String phone, String address, String productsSupplied) {}
    record QtyReq(int productId, int quantity) {}
    record RestockReq(int productId, int quantity, int supplierId, double unitCost, String restockDate) {}
    record SettingsReq(String shopName, String phone, String email, String address, String openingHours) {}
    record AuthReq(String email, String username, String password) {}
    record RegisterReq(String email, String displayName, String password) {}
    record StaffReq(String username, String email, String displayName, String password) {}
    record StaffUpdateReq(String username, String email, String displayName) {}
    record ActiveReq(Boolean active) {}
    record PasswordReq(String currentPassword, String newPassword) {}
    record ChatbotReq(String message) {}
    record OrderItemReq(int productId, int quantity) {}
    record OrderReq(String customerName, List<OrderItemReq> items, String addressLine, String city,
                    String state, String postalCode, String phone, String shippingMethod,
                    String paymentMethod) {}
    record FeedbackReq(String customerName, String orderId, int rating, String category, String message) {}
    record ContactReq(String name, String subject, String message) {}

    private final InventoryService svc = new InventoryService();
    private final AuthService auth = new AuthService();
    private final CsvReportService reports = new CsvReportService();
    private final OrderService orders = new OrderService();
    private final CustomerCommunicationService communication = new CustomerCommunicationService();
    private final BusinessSettingsService businessSettings = new BusinessSettingsService();
    private final ChatbotService chatbot = new ChatbotService();
    private final Gson gson = new Gson();

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", this::api);
        server.createContext("/", this::page);
        server.start();
        System.out.println("Smart Inventory running at http://localhost:" + port);
    }

    private void page(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String resource = "/static/index.html";
        String contentType = "text/html; charset=utf-8";
        if (!path.equals("/")) {
            contentType = IMAGE_TYPES.get(path);
            if (contentType == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }
            resource = "/static" + path;
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
        }
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }
            byte[] body = in.readAllBytes();
            ex.getResponseHeaders().add("Content-Type", contentType);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
        } finally { ex.close(); }
    }

    private void api(HttpExchange ex) throws IOException {
        int status = 200; Object result;
        AuthService.User user = null;
        try {
            String path = ex.getRequestURI().getPath();
            if (!"/api/auth/login".equals(path) && !"/api/auth/register".equals(path)) {
                user = auth.authenticate(sessionToken(ex));
            }
            result = route(ex, user);
            if (user != null && "STAFF".equals(user.role())
                && !("GET".equals(ex.getRequestMethod())
                    && "/api/notifications".equals(ex.getRequestURI().getPath()))) {
                auth.recordStaffActivity(user, ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            }
        } catch (AuthenticationException e) { status = e.getStatus(); result = Map.of("error", e.getMessage());
        } catch (ProductNotFoundException e) { status = 404; result = Map.of("error", e.getMessage());
        } catch (InventoryException e) { status = 400; result = Map.of("error", e.getMessage());
        } catch (Exception e) { e.printStackTrace(); status = 500; result = Map.of("error", "Server error: " + e.getMessage()); }
        try {
            if (result instanceof CsvReportService.Download download) {
                ex.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + download.filename() + "\"");
                ex.sendResponseHeaders(status, download.content().length);
                ex.getResponseBody().write(download.content());
            } else if (result instanceof OrderService.ReceiptDownload download) {
                ex.getResponseHeaders().set("Content-Type", "application/pdf");
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + download.filename() + "\"");
                ex.sendResponseHeaders(status, download.content().length);
                ex.getResponseBody().write(download.content());
            } else {
                byte[] out = gson.toJson(result).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                ex.sendResponseHeaders(status, out.length);
                ex.getResponseBody().write(out);
            }
        } finally { ex.close(); }
    }

    private Object route(HttpExchange ex, AuthService.User user) throws IOException {
        String method = ex.getRequestMethod();
        String[] seg = ex.getRequestURI().getPath().substring(1).split("/");   // api, products, 3, stock
        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
        String path = ex.getRequestURI().getPath();
        String body = readRequestBody(ex, path);
        String res = seg.length > 1 ? seg[1] : "";

        switch (res) {
            case "auth":
                if (seg.length == 3 && seg[2].equals("login") && method.equals("POST")) {
                    AuthReq request = gson.fromJson(body, AuthReq.class);
                    if (request == null) throw new InventoryException("Username and password are required");
                    String identifier = request.username() == null ? request.email() : request.username();
                    return startSession(ex, auth.login(identifier, request.password()));
                }
                if (seg.length == 3 && seg[2].equals("register") && method.equals("POST")) {
                    RegisterReq request = gson.fromJson(body, RegisterReq.class);
                    if (request == null) throw new InventoryException("Email, name, and password are required");
                    return startSession(ex, auth.createAccount(request.email(), request.displayName(), request.password()));
                }
                if (seg.length == 3 && seg[2].equals("me") && method.equals("GET")) {
                    return auth.authenticate(sessionToken(ex));
                }
                if (seg.length == 3 && seg[2].equals("password") && method.equals("POST")) {
                    PasswordReq request = gson.fromJson(body, PasswordReq.class);
                    if (request == null) throw new InventoryException("Password fields are required");
                    auth.changePassword(auth.authenticate(sessionToken(ex)), sessionToken(ex),
                        request.currentPassword(), request.newPassword());
                    return Map.of("ok", true);
                }
                if (seg.length == 3 && seg[2].equals("logout") && method.equals("POST")) {
                    auth.logout(sessionToken(ex));
                    ex.getResponseHeaders().add("Set-Cookie", "SI_SESSION=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
                    return Map.of("ok", true);
                }
                break;
            case "admin":
                if (seg.length == 3 && seg[2].equals("customers") && method.equals("GET")) {
                    return auth.customerAccounts(user);
                }
                if (seg.length == 3 && seg[2].equals("staff") && method.equals("GET")) {
                    return auth.staffAccounts(user);
                }
                if (seg.length == 3 && seg[2].equals("staff") && method.equals("POST")) {
                    StaffReq request = gson.fromJson(body, StaffReq.class);
                    if (request == null) throw new InventoryException("Staff account fields are required");
                    return auth.createStaffAccount(user, request.username(), request.email(),
                        request.displayName(), request.password());
                }
                if (seg.length == 4 && seg[2].equals("staff") && method.equals("PUT")) {
                    StaffUpdateReq request = gson.fromJson(body, StaffUpdateReq.class);
                    if (request == null) throw new InventoryException("Staff account fields are required");
                    return auth.updateStaffAccount(user, Integer.parseInt(seg[3]), request.username(),
                        request.email(), request.displayName());
                }
                if (seg.length == 4 && seg[2].equals("staff") && method.equals("DELETE")) {
                    auth.deleteStaffAccount(user, Integer.parseInt(seg[3]));
                    return Map.of("deleted", true);
                }
                if (seg.length == 5 && seg[2].equals("staff") && seg[4].equals("status")
                    && method.equals("POST")) {
                    ActiveReq request = gson.fromJson(body, ActiveReq.class);
                    if (request == null || request.active() == null) {
                        throw new InventoryException("Account status is required");
                    }
                    auth.setStaffActive(user, Integer.parseInt(seg[3]), request.active());
                    return Map.of("ok", true);
                }
                if (seg.length == 5 && seg[2].equals("staff") && seg[4].equals("password")
                    && method.equals("POST")) {
                    PasswordReq request = gson.fromJson(body, PasswordReq.class);
                    if (request == null) throw new InventoryException("A new password is required");
                    auth.resetStaffPassword(user, Integer.parseInt(seg[3]), request.newPassword());
                    return Map.of("ok", true);
                }
                if (seg.length == 5 && seg[2].equals("staff") && seg[4].equals("history")
                    && method.equals("GET")) {
                    return auth.staffHistory(user, Integer.parseInt(seg[3]), q.get("type"));
                }
                break;
            case "products":
                if (seg.length == 2 && method.equals("GET")) {
                    List<Product> products = svc.listProducts(q.get("q"), q.get("sort"));
                    if ("CUSTOMER".equals(user.role())) {
                        return products.stream().map(this::customerProduct).toList();
                    }
                    return products;
                }
                if (seg.length == 2 && method.equals("POST")) {
                    auth.requireAdmin(user);
                    ProductReq r = gson.fromJson(body, ProductReq.class);
                    return svc.addProduct(r.type(), r.name(), r.category(), r.price(), r.purchasePrice(),
                        r.quantity(), r.reorderLevel());
                }
                if (seg.length == 3 && method.equals("DELETE")) {
                    auth.requireAdmin(user);
                    svc.deleteProduct(Integer.parseInt(seg[2]));
                    return Map.of("ok", true);
                }
                if (seg.length == 3 && method.equals("PUT")) {
                    auth.requireAdmin(user);
                    ProductReq r = gson.fromJson(body, ProductReq.class);
                    return svc.updateProduct(Integer.parseInt(seg[2]), r.type(), r.name(), r.category(),
                        r.price(), r.purchasePrice(), r.quantity(), r.reorderLevel());
                }
                break;
            case "suppliers":
                auth.requireAdmin(user);
                if (seg.length == 2 && method.equals("GET")) return svc.suppliers(q.get("q"));
                if (seg.length == 2 && method.equals("POST")) {
                    SupplierReq r = gson.fromJson(body, SupplierReq.class);
                    return svc.addSupplier(r.name(), r.email(), r.phone(), r.address(), r.productsSupplied());
                }
                if (seg.length == 3 && method.equals("PUT")) {
                    SupplierReq r = gson.fromJson(body, SupplierReq.class);
                    return svc.updateSupplier(Integer.parseInt(seg[2]), r.name(), r.email(), r.phone(),
                        r.address(), r.productsSupplied());
                }
                if (seg.length == 3 && method.equals("DELETE")) {
                    svc.deleteSupplier(Integer.parseInt(seg[2]));
                    return Map.of("ok", true);
                }
                if (seg.length == 4 && seg[3].equals("restocks") && method.equals("GET")) {
                    return svc.restocks(null, Integer.parseInt(seg[2]));
                }
                break;
            case "restocks":
                auth.requireAdmin(user);
                if (seg.length == 2 && method.equals("GET")) return svc.restocks(q.get("status"), null);
                if (seg.length == 2 && method.equals("POST")) {
                    RestockReq r = gson.fromJson(body, RestockReq.class);
                    if (r == null) throw new InventoryException("Restock details are required");
                    java.time.LocalDate date = java.time.LocalDate.now();
                    if (r.restockDate() != null && !r.restockDate().isBlank()) {
                        try {
                            date = java.time.LocalDate.parse(r.restockDate());
                        } catch (java.time.format.DateTimeParseException e) {
                            throw new InventoryException("Enter a valid restock date", e);
                        }
                    }
                    return svc.createRestock(r.productId(), r.quantity(), r.supplierId(), r.unitCost(), date);
                }
                if (seg.length == 4 && seg[3].equals("receive") && method.equals("POST")) {
                    return svc.receiveRestock(positiveLong(seg[2], "restock ID"));
                }
                break;
            case "settings":
                auth.requireAdmin(user);
                if (seg.length == 2 && method.equals("GET")) return businessSettings.get();
                if (seg.length == 2 && method.equals("PUT")) {
                    SettingsReq r = gson.fromJson(body, SettingsReq.class);
                    if (r == null) throw new InventoryException("Business settings are required");
                    return businessSettings.update(Map.of(
                        "shopName", nullToEmpty(r.shopName()),
                        "phone", nullToEmpty(r.phone()),
                        "email", nullToEmpty(r.email()),
                        "address", nullToEmpty(r.address()),
                        "openingHours", nullToEmpty(r.openingHours())));
                }
                break;
            case "config":
                if (seg.length == 2 && method.equals("GET")) {
                    Map<String, String> settings = businessSettings.get();
                    return Map.of(
                        "email", configuredOrDefault(settings.get("email"), "demo@example.test"),
                        "phone", configuredOrDefault(settings.get("phone"), "+91 00000 00000 (demo)"),
                        "address", configuredOrDefault(settings.get("address"), "India (demo)"),
                        "hours", configuredOrDefault(settings.get("openingHours"), "Monday–Saturday, 9 AM–6 PM"));
                }
                break;
            case "reports":
                auth.requireAdmin(user);
                if (seg.length == 3 && method.equals("GET")) return reports.create(seg[2]);
                break;
            case "chatbot":
                if (seg.length == 3 && seg[2].equals("message") && method.equals("POST")) {
                    auth.requireStaff(user);
                    ChatbotReq request;
                    try {
                        request = gson.fromJson(body, ChatbotReq.class);
                    } catch (JsonParseException e) {
                        throw new InventoryException("Send a valid chatbot message.", e);
                    }
                    if (request == null) throw new InventoryException("Please enter a message.");
                    return chatbot.respond(request.message(), user.role());
                }
                break;
            case "orders":
                if (seg.length == 2 && method.equals("GET")) {
                    return orders.list(user, q.get("orderId"), q.get("from"), q.get("to"), q.get("status"));
                }
                if (seg.length == 3 && method.equals("GET")) {
                    return orders.get(user, seg[2]);
                }
                if (seg.length == 2 && method.equals("POST")) {
                    auth.requireCustomer(user);
                    OrderReq request = gson.fromJson(body, OrderReq.class);
                    if (request == null || request.items() == null) {
                        throw new InventoryException("Order details are required");
                    }
                    Map<Integer, Integer> quantities = new LinkedHashMap<>();
                    for (OrderItemReq item : request.items()) {
                        if (quantities.put(item.productId(), item.quantity()) != null) {
                            throw new InventoryException("Each product can appear only once in the cart");
                        }
                    }
                    return orders.place(request.customerName(), user.email(), quantities,
                        request.addressLine(), request.city(), request.state(), request.postalCode(),
                        request.phone(), request.shippingMethod(), request.paymentMethod());
                }
                if (seg.length == 4 && seg[3].equals("status") && method.equals("PUT")) {
                    auth.requireAdmin(user);
                    Map<?, ?> request = gson.fromJson(body, Map.class);
                    return orders.updateStatus(user, seg[2], String.valueOf(request.get("status")));
                }
                if (seg.length == 4 && seg[3].equals("receipt") && method.equals("GET")) {
                    return orders.receipt(user, seg[2]);
                }
                break;
            case "feedback":
                if (seg.length == 3 && seg[2].equals("featured") && method.equals("GET")) {
                    return communication.featuredFeedback();
                }
                if (seg.length == 2 && method.equals("POST")) {
                    auth.requireCustomer(user);
                    FeedbackReq request = gson.fromJson(body, FeedbackReq.class);
                    if (request == null) throw new InventoryException("Feedback details are required");
                    return communication.feedback(request.customerName(), user.email(), request.orderId(),
                        request.rating(), request.category(), request.message());
                }
                if (seg.length == 2 && method.equals("GET")) {
                    auth.requireAdmin(user);
                    return communication.feedback(false);
                }
                if (seg.length == 3 && method.equals("DELETE")) {
                    auth.requireAdmin(user);
                    communication.deleteFeedback(Integer.parseInt(seg[2]));
                    return Map.of("ok", true);
                }
                break;
            case "contact":
                if (seg.length == 2 && method.equals("POST")) {
                    auth.requireCustomer(user);
                    ContactReq request = gson.fromJson(body, ContactReq.class);
                    if (request == null) throw new InventoryException("Contact details are required");
                    return communication.contact(request.name(), user.email(), request.subject(), request.message());
                }
                if (seg.length == 2 && method.equals("GET")) {
                    auth.requireAdmin(user);
                    return communication.contacts();
                }
                break;
            case "sales":
                auth.requireStaff(user);
                if (method.equals("GET")) return svc.recentSales();
                if (method.equals("POST")) { QtyReq r = gson.fromJson(body, QtyReq.class); return svc.sell(r.productId(), r.quantity()); }
                break;
            case "suggestions":
                auth.requireAdmin(user);
                if (method.equals("GET")) return svc.suggestions();
                break;
            case "forecast":
                auth.requireAdmin(user);
                if (method.equals("GET")) return svc.forecast(positiveInt(q.get("productId"), "product ID"));
                break;
            case "notifications":
                auth.requireStaff(user);
                if (seg.length == 2 && method.equals("GET")) return svc.stockNotifications();
                if (seg.length == 4 && seg[3].equals("read") && method.equals("POST")) {
                    svc.markStockNotificationRead(positiveLong(seg[2], "stock alert ID"));
                    return Map.of("ok", true);
                }
                break;
            case "report":
                auth.requireAdmin(user);
                if (method.equals("GET")) return svc.report();
                break;
            case "dashboard":
                auth.requireStaff(user);
                Map<String, Object> report = svc.report();
                if ("ADMIN".equals(user.role())) return report;
                return Map.of(
                    "totalProducts", report.get("totalProducts"),
                    "totalStock", report.get("totalStock"),
                    "lowStock", report.get("lowStock"),
                    "outOfStock", report.get("outOfStock"),
                    "todaySales", report.get("todaySales"),
                    "recentSales", report.get("recentSales"));
        }
        throw new InventoryException("Unknown endpoint: " + method + " " + ex.getRequestURI().getPath());
    }

    private int positiveInt(String value, String label) {
        if (value == null || value.isBlank()) throw new InventoryException("A valid " + label + " is required");
        try {
            int parsed = Integer.parseInt(value);
            if (parsed > 0) return parsed;
        } catch (NumberFormatException ignored) {
            // Report malformed request values as client errors.
        }

        throw new InventoryException("A valid " + label + " is required");
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private String configuredOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private Map<String, Object> customerProduct(Product product) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", product.getId());
        item.put("name", product.getName());
        item.put("category", product.getCategory());
        item.put("type", product.getType());
        item.put("price", product.getPrice());
        item.put("quantity", product.getQuantity());
        item.put("reorderLevel", product.getReorderLevel());
        return item;
    }

    private long positiveLong(String value, String label) {
        if (value == null || value.isBlank()) throw new InventoryException("A valid " + label + " is required");
        try {
            long parsed = Long.parseLong(value);
            if (parsed > 0) return parsed;
        } catch (NumberFormatException ignored) {
            // Report malformed request values as client errors.
        }
        throw new InventoryException("A valid " + label + " is required");
    }

    private String readRequestBody(HttpExchange ex, String path) throws IOException {
        if (!"/api/chatbot/message".equals(path)) {
            return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        }
        final int maxBytes = 4096;
        String contentLength = ex.getRequestHeaders().getFirst("Content-Length");
        if (contentLength != null) {
            try {
                if (Long.parseLong(contentLength) > maxBytes) {
                    throw new InventoryException("Chatbot request is too large.");
                }
            } catch (NumberFormatException e) {
                throw new InventoryException("Invalid chatbot request size.", e);
            }
        }
        byte[] bytes = ex.getRequestBody().readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) throw new InventoryException("Chatbot request is too large.");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Object startSession(HttpExchange ex, AuthService.Session session) {
        ex.getResponseHeaders().add("Set-Cookie", "SI_SESSION=" + session.token() +
            "; Path=/; Max-Age=604800; HttpOnly; SameSite=Lax");
        return session.user();
    }

    private String sessionToken(HttpExchange ex) {
        String cookieHeader = ex.getRequestHeaders().getFirst("Cookie");
        if (cookieHeader == null) return null;
        for (String cookie : cookieHeader.split(";")) {
            String[] parts = cookie.trim().split("=", 2);
            if (parts.length == 2 && parts[0].equals("SI_SESSION")) return parts[1];
        }
        return null;
    }

    private Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            m.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return m;
    }
}
