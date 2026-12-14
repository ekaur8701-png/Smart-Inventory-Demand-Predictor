package com.inventory.db;

import com.inventory.exception.InventoryException;
import java.sql.*;

/** JDBC connection + schema creation (H2 embedded database stored in ./data). */
public final class Database {
    private static final String URL = System.getProperty("inventory.db.url", "jdbc:h2:./data/inventory");
    private Database() {}

    public static Connection get() throws SQLException {
        return DriverManager.getConnection(URL, "sa", "");
    }

    public static void init() {
        try (Connection c = get(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS products (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100) NOT NULL, category VARCHAR(60), " +
                "type VARCHAR(20) NOT NULL, price DOUBLE NOT NULL, quantity INT NOT NULL, reorder_level INT NOT NULL, " +
                "purchase_price DOUBLE NOT NULL DEFAULT 0)");
            s.execute("ALTER TABLE products ADD COLUMN IF NOT EXISTS purchase_price DOUBLE NOT NULL DEFAULT 0");
            s.execute("CREATE TABLE IF NOT EXISTS sales (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, product_id INT NOT NULL, quantity INT NOT NULL, " +
                "total DOUBLE NOT NULL, sale_date DATE NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS stock_notifications (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, product_id INT NOT NULL UNIQUE, quantity INT NOT NULL, " +
                "minimum_stock INT NOT NULL, status VARCHAR(30) NOT NULL, is_read BOOLEAN NOT NULL DEFAULT FALSE, " +
                "active BOOLEAN NOT NULL DEFAULT TRUE, updated_at TIMESTAMP NOT NULL, " +
                "FOREIGN KEY (product_id) REFERENCES products(id) ON DELETE CASCADE)");
            s.execute("CREATE TABLE IF NOT EXISTS users (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, email VARCHAR(254) NOT NULL UNIQUE, " +
                "username VARCHAR(254) NOT NULL UNIQUE, display_name VARCHAR(120) NOT NULL DEFAULT '', " +
                "password_hash VARCHAR(200) NOT NULL, role VARCHAR(20) NOT NULL DEFAULT 'STAFF', " +
                "is_active BOOLEAN NOT NULL DEFAULT TRUE)");
            s.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS username VARCHAR(254)");
            s.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS display_name VARCHAR(120) NOT NULL DEFAULT ''");
            s.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(20) NOT NULL DEFAULT 'STAFF'");
            s.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS is_active BOOLEAN NOT NULL DEFAULT TRUE");
            s.execute("UPDATE users SET username=LOWER(email) WHERE username IS NULL OR username=''");
            s.execute("UPDATE users SET role='STAFF' WHERE role IS NULL OR role=''");
            s.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username ON users(username)");
            s.execute("CREATE TABLE IF NOT EXISTS sessions (" +
                "token_hash CHAR(64) PRIMARY KEY, user_id INT NOT NULL, expires_at TIMESTAMP NOT NULL, " +
                "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");
            s.execute("CREATE TABLE IF NOT EXISTS account_activity (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_user_id INT NOT NULL, subject_user_id INT, " +
                "actor_username VARCHAR(254) NOT NULL, subject_username VARCHAR(254), " +
                "action VARCHAR(80) NOT NULL, details VARCHAR(1000) NOT NULL, occurred_at TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS suppliers (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(120) NOT NULL, email VARCHAR(254), " +
                "phone VARCHAR(40), address VARCHAR(500), products_supplied VARCHAR(1000))");
            s.execute("CREATE TABLE IF NOT EXISTS restocks (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, product_id INT NOT NULL, supplier_id INT NOT NULL, " +
                "quantity INT NOT NULL, unit_cost DOUBLE NOT NULL, total_cost DOUBLE NOT NULL, " +
                "restock_date DATE NOT NULL, status VARCHAR(20) NOT NULL, created_at TIMESTAMP NOT NULL, " +
                "received_at TIMESTAMP, FOREIGN KEY(product_id) REFERENCES products(id), " +
                "FOREIGN KEY(supplier_id) REFERENCES suppliers(id), " +
                "CHECK(quantity > 0), CHECK(unit_cost >= 0), CHECK(status IN ('PENDING','RECEIVED')))");
            s.execute("CREATE TABLE IF NOT EXISTS orders (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, order_number VARCHAR(40) NOT NULL UNIQUE, " +
                "customer_name VARCHAR(120) NOT NULL, customer_email VARCHAR(254) NOT NULL, " +
                "status VARCHAR(20) NOT NULL DEFAULT 'Pending', total DOUBLE NOT NULL, created_at TIMESTAMP NOT NULL, " +
                "shipping_address VARCHAR(1000) NOT NULL DEFAULT '', shipping_phone VARCHAR(40) NOT NULL DEFAULT '', " +
                "shipping_method VARCHAR(30) NOT NULL DEFAULT 'STANDARD', " +
                "payment_method VARCHAR(30) NOT NULL DEFAULT 'CASH_ON_DELIVERY')");
            s.execute("ALTER TABLE orders ADD COLUMN IF NOT EXISTS shipping_address VARCHAR(1000) NOT NULL DEFAULT ''");
            s.execute("ALTER TABLE orders ADD COLUMN IF NOT EXISTS shipping_phone VARCHAR(40) NOT NULL DEFAULT ''");
            s.execute("ALTER TABLE orders ADD COLUMN IF NOT EXISTS shipping_method VARCHAR(30) NOT NULL DEFAULT 'STANDARD'");
            s.execute("ALTER TABLE orders ADD COLUMN IF NOT EXISTS payment_method VARCHAR(30) NOT NULL DEFAULT 'CASH_ON_DELIVERY'");
            s.execute("CREATE TABLE IF NOT EXISTS order_items (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, order_id INT NOT NULL, product_id INT NOT NULL, " +
                "product_name VARCHAR(120) NOT NULL, quantity INT NOT NULL, unit_price DOUBLE NOT NULL, " +
                "subtotal DOUBLE NOT NULL, FOREIGN KEY(order_id) REFERENCES orders(id))");
            s.execute("ALTER TABLE sales ADD COLUMN IF NOT EXISTS order_id INT");
            s.execute("CREATE TABLE IF NOT EXISTS invoices (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, invoice_number VARCHAR(40) NOT NULL UNIQUE, " +
                "order_id INT NOT NULL UNIQUE, file_path VARCHAR(1000) NOT NULL, created_at TIMESTAMP NOT NULL, " +
                "FOREIGN KEY(order_id) REFERENCES orders(id))");
            s.execute("CREATE TABLE IF NOT EXISTS customer_feedback (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, customer_name VARCHAR(120) NOT NULL, email VARCHAR(254) NOT NULL, " +
                "order_id VARCHAR(40), rating INT NOT NULL CHECK(rating BETWEEN 1 AND 5), " +
                "category VARCHAR(60) NOT NULL, message VARCHAR(2000) NOT NULL, created_at TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS contact_messages (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(120) NOT NULL, email VARCHAR(254) NOT NULL, " +
                "subject VARCHAR(200) NOT NULL, message VARCHAR(4000) NOT NULL, created_at TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS business_settings (" +
                "setting_key VARCHAR(60) PRIMARY KEY, setting_value VARCHAR(1000) NOT NULL)");
        } catch (SQLException e) {
            throw new InventoryException("Could not initialise database", e);
        }
    }
}
