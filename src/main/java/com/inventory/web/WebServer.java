package com.inventory.web;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.inventory.exception.AuthenticationException;
import com.inventory.exception.InventoryException;
import com.inventory.exception.ProductNotFoundException;
import com.inventory.service.AuthService;
import com.inventory.service.ChatbotService;
import com.inventory.service.CsvReportService;
import com.inventory.service.InventoryService;
import com.inventory.service.OrderService;
import com.inventory.service.CustomerCommunicationService;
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

    record ProductReq(String name, String category, String type, double price, int quantity, int reorderLevel) {}
    record SupplierReq(String name, String email, String phone, String address, String productsSupplied) {}
    record OrderItemReq(int productId, int quantity) {}
    record OrderReq(String customerName, List<OrderItemReq> items) {}
    record FeedbackReq(String customerName, String email, String orderId, int rating, String category, String message) {}
    record ContactReq(String name, String email, String subject, String message) {}
    record QtyReq(int productId, int quantity) {}
    record AuthReq(String email, String username, String password) {}
    record StaffReq(String username, String email, String displayName, String password) {}
    record StaffUpdateReq(String username, String email, String displayName) {}
    record ActiveReq(Boolean active) {}
    record PasswordReq(String currentPassword, String newPassword) {}
    record ChatbotReq(String message) {}

    private final InventoryService svc = new InventoryService();
    private final AuthService auth = new AuthService();
    private final CsvReportService reports = new CsvReportService();
    private final OrderService orders = new OrderService();
    private final CustomerCommunicationService communication = new CustomerCommunicationService();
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
            if (!ex.getRequestURI().getPath().startsWith("/api/auth/")) {
                user = auth.authenticate(sessionToken(ex));
                String path = ex.getRequestURI().getPath();
                boolean customerRoute = path.startsWith("/api/orders")
                    || ("GET".equals(ex.getRequestMethod()) && ("/api/products".equals(path)
                        || "/api/feedback/featured".equals(path) || "/api/config".equals(path)))
                    || ("POST".equals(ex.getRequestMethod()) && ("/api/feedback".equals(path)
                        || "/api/contact".equals(path) || "/api/chatbot/message".equals(path)));
                if (!customerRoute) {
                    auth.requireStaff(user);
                }
            }
            result = route(ex, user);
            if (user != null && "STAFF".equals(user.role())
                && !ex.getRequestURI().getPath().startsWith("/api/auth/")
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
                if (seg.length == 3 && seg[2].equals("signup") && method.equals("POST")) {
                    AuthReq request = gson.fromJson(body, AuthReq.class);
                    return startSession(ex, auth.createAccount(request.email(), request.password()));
                }
                if (seg.length == 3 && seg[2].equals("login") && method.equals("POST")) {
                    AuthReq request = gson.fromJson(body, AuthReq.class);
                    if (request == null) throw new InventoryException("Username and password are required");
                    String identifier = request.username() == null ? request.email() : request.username();
                    return startSession(ex, auth.login(identifier, request.password()));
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
                if (seg.length == 2 && method.equals("GET")) return svc.listProducts(q.get("q"), q.get("sort"));
                if (seg.length == 2 && method.equals("POST")) {
                    auth.requireAdmin(user);
                    ProductReq r = gson.fromJson(body, ProductReq.class);
                    return svc.addProduct(r.type(), r.name(), r.category(), r.price(), r.quantity(), r.reorderLevel());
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
                        r.price(), r.quantity(), r.reorderLevel());
                }
                if (seg.length == 4 && seg[3].equals("stock") && method.equals("POST")) {
                    auth.requireAdmin(user);
                    return svc.stockIn(Integer.parseInt(seg[2]), gson.fromJson(body, QtyReq.class).quantity());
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
                break;
            case "reports":
                auth.requireAdmin(user);
                if (seg.length == 3 && method.equals("GET")) return reports.create(seg[2]);
                break;
            case "chatbot":
                if (seg.length == 3 && seg[2].equals("message") && method.equals("POST")) {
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
                    if (!"CUSTOMER".equals(user.role())) auth.requireAdmin(user);
                    return orders.list(user, q.get("orderId"), q.get("from"), q.get("to"), q.get("status"));
                }
                if (seg.length == 2 && method.equals("POST")) {
                    if (!"CUSTOMER".equals(user.role())) {
                        throw new AuthenticationException(403, "Customer accounts are required to place orders");
                    }
                    OrderReq request = gson.fromJson(body, OrderReq.class);
                    if (request == null || request.items() == null) {
                        throw new InventoryException("Your cart is empty");
                    }
                    Map<Integer, Integer> quantities = new HashMap<>();
                    for (OrderItemReq item : request.items()) {
                        if (item == null) throw new InventoryException("Cart contains an invalid item");
                        try {
                            quantities.merge(item.productId(), item.quantity(), Math::addExact);
                        } catch (ArithmeticException e) {
                            throw new InventoryException("Cart quantity is too large", e);
                        }
                    }
                    return orders.place(request.customerName(), user.email(), quantities);
                }
                if (seg.length == 3 && method.equals("GET")) return orders.get(user, seg[2]);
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
                if (seg.length == 2 && method.equals("GET")) {
                    auth.requireAdmin(user);
                    return communication.feedback(false);
                }
                if (seg.length == 2 && method.equals("POST")) {
                    FeedbackReq request = gson.fromJson(body, FeedbackReq.class);
                    if (request == null) throw new InventoryException("Feedback fields are required");
                    return communication.feedback(request.customerName(), request.email(), request.orderId(),
                        request.rating(), request.category(), request.message());
                }
                if (seg.length == 3 && method.equals("DELETE")) {
                    auth.requireAdmin(user);
                    communication.deleteFeedback(Integer.parseInt(seg[2]));
                    return Map.of("ok", true);
                }
                break;
            case "config":
                if (seg.length == 2 && method.equals("GET")) {
                    return Map.of(
                        "email", System.getenv().getOrDefault("PROJECT_EMAIL", "demo@example.test"),
                        "phone", System.getenv().getOrDefault("PROJECT_PHONE", "+91 00000 00000 (demo)"),
                        "address", System.getenv().getOrDefault("PROJECT_ADDRESS", "India (demo)"),
                        "hours", System.getenv().getOrDefault("PROJECT_HOURS", "Monday–Saturday, 9 AM–6 PM"));
                }
                break;
            case "contact":
                if (seg.length == 2 && method.equals("POST")) {
                    ContactReq request = gson.fromJson(body, ContactReq.class);
                    if (request == null) throw new InventoryException("Contact fields are required");
                    return communication.contact(request.name(), request.email(), request.subject(), request.message());
                }
                if (seg.length == 2 && method.equals("GET")) {
                    auth.requireAdmin(user);
                    return communication.contacts();
                }
                break;
            case "sales":
                if (method.equals("GET")) return svc.recentSales();
                if (method.equals("POST")) { QtyReq r = gson.fromJson(body, QtyReq.class); return svc.sell(r.productId(), r.quantity()); }
                break;
            case "suggestions":
                if (method.equals("GET")) return svc.suggestions();
                break;
            case "forecast":
                if (method.equals("GET")) return svc.forecast(positiveInt(q.get("productId"), "product ID"));
                break;
            case "notifications":
                if (seg.length == 2 && method.equals("GET")) return svc.stockNotifications();
                if (seg.length == 4 && seg[3].equals("read") && method.equals("POST")) {
                    svc.markStockNotificationRead(positiveLong(seg[2], "stock alert ID"));
                    return Map.of("ok", true);
                }
                break;
            case "requests":
                if (seg.length == 2 && method.equals("GET")) return svc.pendingRequests();
                if (seg.length == 2 && method.equals("POST")) { QtyReq r = gson.fromJson(body, QtyReq.class); return svc.queueRequest(r.productId(), r.quantity()); }
                if (seg.length == 3 && seg[2].equals("fulfil") && method.equals("POST")) {
                    auth.requireAdmin(user);
                    return svc.fulfilNext();
                }
                break;
            case "report":
                if (method.equals("GET")) return svc.report();
                break;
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
