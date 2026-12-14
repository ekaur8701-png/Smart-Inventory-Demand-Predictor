# Smart Inventory Demand Predictor

A Java 21 web application for managing a physical shop's inventory, sales, suppliers, replenishment, staff access, and demand. Forecasting uses recorded sales with a weighted moving average; it does not use machine learning.

## Features

- Product catalog with search, category filtering, sorting, selling/purchase prices, validation, and deletion safeguards that preserve transaction history.
- Startup adds a 25+ item demo catalog with product-specific photos/illustrations when the saved catalog has fewer than 25 items; existing products are preserved and not duplicated.
- Database-backed owner dashboard with inventory totals, current-day/month/all-time sales, low/out-of-stock counts, pending restocks, and recent activity.
- Home, dashboard, and respective tabs (Feedback, Alerts, Sales history, Customers, Team, and Suppliers) include fictional reviews, alerts, activity history, and sample profiles; each is labeled demo-only and kept separate from real customer, staff, supplier, inventory, and transaction records. Sample profiles cannot sign in, be selected for restocks, or affect account counts.
- Persistent restock records linked to suppliers, including purchase costs and pending/received states; inventory changes only on receipt.
- Supplier management for administrator accounts.
- Customer sign-up and login with a persistent, HttpOnly session cookie; customers can shop, check out, review their own orders, and send feedback or contact messages.
- Administrator views for registered customers, customer orders, feedback, and contact messages; all records are stored in the embedded H2 database.
- Staff/admin sales lock stock and commit inventory deduction plus sales history together; overselling is rejected.
- CSV downloads for inventory, sales, orders, and suppliers. Generated reports are also written under `reports/`.
- Product-level 7-day and 30-day demand forecasts using a weighted moving average over recorded daily sales, available on the administrator dashboard and Forecast tab.
- Persistent low, critical, and out-of-stock notifications with an unread count and restock shortcut.
- Administrator review of retained feedback and messages.
- An internal rule-based assistant for live product, low-stock, sales, revenue, and restock questions.
- Internal-only role access; administrators can create, edit, activate/deactivate, reset, and delete staff accounts.
- Unique staff usernames, profile and password self-service, account session revocation, and administrator-visible login and activity history.
- Staff can view/search inventory, permitted sales, and stock alerts, and record sales. Product changes, suppliers, restocks, forecasts, full reports, business settings, and staff management are administrator-only.
- Passwords use salted PBKDF2 hashes; session tokens are hashed in the database.
- Responsive internal management interface matching the existing visual theme.

## Technologies

- Java 21, Maven, JDK `HttpServer`
- JDBC and embedded H2 database
- Gson for JSON
- Apache PDFBox for PDF receipts
- HTML, CSS, and vanilla JavaScript

## Java concepts used

Packages and classes, encapsulation, inheritance and polymorphism (`Product` subclasses), factory abstraction, records, interfaces provided by JDBC, `ArrayList`, `HashMap`, `Queue`, `Comparator`, prepared statements, JDBC transactions, custom exceptions, Java Date/Time API, password hashing, and file handling for PDF/CSV reports.

## Database structure

The schema is created and migrated idempotently by `Database.init()` at application startup. The H2 database is stored at `./data/inventory`.

| Table | Purpose |
|---|---|
| `products` | Product catalog and on-hand stock |
| `sales` | Sales activity, including sales linked to customer orders |
| `restocks` | Supplier-linked quantities, dates, costs, and receipt status |
| `users` | Email, unique username, display name, password hash, role, and active status |
| `sessions` | Hashed login sessions and expiration |
| `account_activity` | Staff login attempts and account activity history; retained after account deletion |
| `suppliers` | Supplier contact and product details |
| `orders`, `order_items`, `invoices` | Customer checkout, order history, and receipts |
| `customer_feedback`, `contact_messages` | Preserved legacy feedback/messages; administrator review remains available |
| `business_settings` | Administrator-managed shop details |
| `catalog_migrations` | Legacy migration marker; startup no longer replaces inventory or sales |

Sale recording and restock receipt use database transactions. A pending restock does not affect on-hand quantity; receipt locks the transaction and can be applied only once. Product deletion is blocked when historical sales, orders, or restocks reference the product.

## Installation and run

1. Install JDK 21 and Maven.
2. From this directory, build and run:

   ```text
   mvn clean package
   java -jar target/smart-inventory-1.0.jar
   ```

   For development, `mvn compile exec:java` is also available.
3. Open `http://localhost:8080`.

Set `PORT` to change the listening port. Configure `ADMIN_EMAIL` and `ADMIN_PASSWORD` together to provision the initial administrator; passwords are hashed before storage. Do not put credentials in frontend files or commit them.

Existing account records and roles are preserved. Customers can sign up from the Customer option on the login screen; sign-up creates a customer account and signs them in. Admin and staff accounts continue to use the Admin / staff option. The browser remembers an active session for up to seven days using an HttpOnly cookie; passwords are never stored in browser storage. The last successfully used login ID is remembered separately for customer and staff/admin sign-in. Administrators can review registered customers, orders, feedback, and contact messages from their dashboard.

Staff log in with their unique username or email address. Administrators manage staff on the Team page; changing a staff password or deactivating an account revokes that account's active sessions. Staff can review their own profile and change their password from My account. Account roles are set only by server-side provisioning and cannot be changed through staff self-service.

Shop contact information and business settings are maintained by an administrator in Business Settings.

## Workflow

1. Sign in as an administrator to maintain inventory, suppliers, staff, and business settings, and review customer accounts and messages.
2. Customers register, browse product photos and prices, enter shipping details, choose standard/express delivery and a payment method, place orders, review order history, and submit feedback or contact messages. Checkout is a demo and does not process payments.
3. Staff search stock and record in-person sales.
4. Administrators save pending restocks with supplier, date, quantity, and unit purchase cost.
5. Confirm receipt when stock physically arrives; only then does the application increase inventory.
6. Review sales, alerts, reports, customer orders, and database-backed demand forecasts.

## Demand forecasting and stock alerts

The dashboard and Forecast tab use the existing sales table and exclude sales attached to cancelled orders. They bucket the last 30 calendar days by product, including days with no recorded sales, then apply increasing weights to more recent days. Forecast totals are rounded up to whole units. At least seven distinct sale days in that 30-day window are required; otherwise the dashboard shows historical/current totals but does not invent a forecast or stock recommendation. Forecasts are estimates, not guaranteed sales. Recommended stock is the 30-day forecast plus the product's existing `reorder_level`.

The existing `products.reorder_level` column is the minimum-stock threshold, so no additional product column is needed. Zero quantity is **Out of Stock**; positive quantity at or below half the threshold (rounded up) is **Critical Stock**; remaining quantities at or below the threshold are **Low Stock**. A single persistent notification row per product tracks the current unresolved stock issue. Quantity/status changes update that row and make it unread; resolving an alert deactivates it, and a later issue reuses the same row. The alert list is reconciled against current stock on dashboard/alert reads and refreshed while staff are signed in.

Staff and administrators can use these authenticated endpoints:

```text
GET  /api/forecast?productId={id}
GET  /api/notifications
POST /api/notifications/{id}/read
```

Run the focused forecasting and stock-alert tests with:

```text
mvn -Dtest=ForecastServiceTest,StockAlertServiceTest test
```

## Smart Assistant

The floating internal assistant is available to authenticated shop staff and administrators. It uses Java keyword/phrase rules, normalization, and one-character product-token typo matching; it does not call an external AI service.

`ChatbotService` reads products through `ProductDao`, restock/demand estimates through `InventoryService`, and sales through `SaleDao`. It uses current database records, does not alter business data, and never includes customer details.

Messages are limited to 500 characters, request bodies are size-limited, and user text is never interpreted as SQL or inserted into HTML. The API endpoint is:

```text
POST /api/chatbot/message
Content-Type: application/json
{"message":"Which products should I restock?"}
```

Run the focused chatbot tests and the application from this directory:

```text
mvn test
mvn compile exec:java
```

To try the API from PowerShell, sign in with an existing account (replace the placeholders) and reuse its session cookie:

```powershell
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$credentials = @{ email = "YOUR_EMAIL"; password = "YOUR_PASSWORD" } | ConvertTo-Json
Invoke-RestMethod -Uri http://localhost:8080/api/auth/login -Method Post -WebSession $session -ContentType 'application/json' -Body $credentials
$question = @{ message = "Which products are running low?" } | ConvertTo-Json
Invoke-RestMethod -Uri http://localhost:8080/api/chatbot/message -Method Post -WebSession $session -ContentType 'application/json' -Body $question
```

## Screenshots

No screenshots are currently included in this repository.

## API overview

- Authentication/profile: `/api/auth/register`, `/api/auth/login`, `/api/auth/me`, `/api/auth/password`, `/api/auth/logout`
- Customer sign-up and customer-owned store data: `/api/auth/register`, `/api/products`, `/api/orders`, `/api/feedback`, `/api/contact`
- Administrator customer records and order/feedback/message review: `/api/admin/customers`, `/api/orders`, `/api/feedback`, `/api/contact`
- Administrator staff management: `/api/admin/staff` (list/create), `/api/admin/staff/{id}` (edit/delete), `/api/admin/staff/{id}/status`, `/api/admin/staff/{id}/password`, `/api/admin/staff/{id}/history?type=login|activity`
- Products, sales, suggestions, and role-limited dashboard: `/api/products`, `/api/sales`, `/api/suggestions`, `/api/dashboard`
- Restocks and supplier purchase history: `/api/restocks`, `/api/restocks/{id}/receive`, `/api/suppliers/{id}/restocks`
- Administrator-only suppliers, business settings, all-customer order management, and reports: `/api/suppliers`, `/api/settings`, `/api/orders`, `/api/reports/{inventory|sales|orders|suppliers}`
- Rule-based chatbot: `POST /api/chatbot/message`

Existing customer, order, invoice, and feedback records remain in H2. Startup supplements a catalog with demo items only when it has fewer than 25 products; it does not overwrite existing products or sales.
