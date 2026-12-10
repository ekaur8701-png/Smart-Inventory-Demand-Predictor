package com.inventory.db;

import com.inventory.exception.InventoryException;
import java.sql.*;

/** JDBC connection + schema creation (H2 embedded database stored in ./data). */
public final class Database {
    private static final String URL = "jdbc:h2:./data/inventory";
    private Database() {}

    public static Connection get() throws SQLException {
        return DriverManager.getConnection(URL, "sa", "");
    }

    public static void init() {
        try (Connection c = get(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS products (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100) NOT NULL, category VARCHAR(60), " +
                "type VARCHAR(20) NOT NULL, price DOUBLE NOT NULL, quantity INT NOT NULL, reorder_level INT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS sales (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, product_id INT NOT NULL, quantity INT NOT NULL, " +
                "total DOUBLE NOT NULL, sale_date DATE NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS users (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, email VARCHAR(254) NOT NULL UNIQUE, " +
                "password_hash VARCHAR(200) NOT NULL, role VARCHAR(20) NOT NULL DEFAULT 'STAFF')");
            s.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(20) NOT NULL DEFAULT 'STAFF'");
            s.execute("UPDATE users SET role='STAFF' WHERE role IS NULL OR role=''");
            s.execute("CREATE TABLE IF NOT EXISTS sessions (" +
                "token_hash CHAR(64) PRIMARY KEY, user_id INT NOT NULL, expires_at TIMESTAMP NOT NULL, " +
                "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");
            s.execute("CREATE TABLE IF NOT EXISTS suppliers (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(120) NOT NULL, email VARCHAR(254), " +
                "phone VARCHAR(40), address VARCHAR(500), products_supplied VARCHAR(1000))");
            s.execute("CREATE TABLE IF NOT EXISTS orders (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, order_number VARCHAR(40) NOT NULL UNIQUE, " +
                "customer_name VARCHAR(120) NOT NULL, customer_email VARCHAR(254) NOT NULL, " +
                "status VARCHAR(20) NOT NULL DEFAULT 'Pending', total DOUBLE NOT NULL, created_at TIMESTAMP NOT NULL)");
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
        } catch (SQLException e) {
            throw new InventoryException("Could not initialise database", e);
        }
    }
}
