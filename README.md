# Smart Inventory Demand Predictor

A Java web application for managing inventory, tracking demand, serving customer orders, and planning replenishment. The demand predictor is rule-based: it estimates daily demand from recent sales and combines it with product lead time and a safety buffer; it does not use machine learning.

## Features

- Product catalog with search, category filtering, sorting, editing, stock adjustments, validation, and deletion safeguards.
- Dynamic dashboard with stock quantity/value, sales, revenue, low-stock counts, order counts, category mix, and seller rankings.
- Demand-based restock suggestions and a FIFO pending restock-request queue.
- Supplier management for administrator accounts.
- Customer registration, shopping cart, transactional checkout, order history, and order status management.
- Stock validation and decrement, order item snapshots, sales history updates, and inventory restoration when an eligible order is cancelled.
- PDF receipt generation after a successful order commit, unique invoice numbers, and receipt downloads.
- CSV downloads for inventory, sales, orders, and suppliers. Generated reports are also written under `reports/`.
- Product-level 7-day and 30-day demand forecasts using a weighted moving average over recorded daily sales.
- Persistent low, critical, and out-of-stock notifications with an unread count and restock shortcut.
- Customer feedback and contact forms, with administrator review and feedback deletion.
- A shared, rule-based Smart Assistant for live product, sales, restock, and website-help questions.
- Role-aware access: new signups are customers; existing accounts migrate as staff; administrators can create, edit, activate/deactivate, reset, and delete staff accounts.
- Unique staff usernames, profile and password self-service, account session revocation, and administrator-visible login and activity history.
- Staff can view/search inventory, dashboards, and sales and record sales; only administrators can change product records, manage suppliers, or manage staff accounts.
- Passwords use salted PBKDF2 hashes; session tokens are hashed in the database.
- Responsive home/about content and a four-column footer matching the existing visual theme.

## Technologies

- Java 25, Maven, JDK `HttpServer`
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
| `users` | Email, unique username, display name, password hash, role, and active status |
| `sessions` | Hashed login sessions and expiration |
| `account_activity` | Staff login attempts and account activity history; retained after account deletion |
| `suppliers` | Supplier contact and product details |
| `orders` | Customer, total, status, and timestamp for each order |
| `order_items` | Product-name/price snapshots and quantities per order |
| `invoices` | Unique invoice number and generated PDF path |
| `customer_feedback` | Customer rating and feedback message |
| `contact_messages` | Submitted contact form messages |
| `catalog_migrations` | Existing one-time demo catalog migration marker |

Order creation locks the requested stock rows and commits the order, order items, stock reductions, and sales entries in one transaction. Cancelling an eligible order restores inventory in a transaction. Completed and already-cancelled orders cannot be cancelled/reopened.

## Installation and run

1. Install JDK 25 and Maven.
2. From this directory, build and run:

   ```text
   mvn clean package
   java -jar target/smart-inventory-1.0.jar
   ```

   For development, `mvn compile exec:java` is also available.
3. Open `http://localhost:8080`.

Set `PORT` to change the listening port. On first startup, configure `ADMIN_EMAIL` and `ADMIN_PASSWORD` to create the initial administrator. Both variables are required together; the password is hashed before it is stored. If not configured, registered accounts have customer access and the first admin must be bootstrapped later. Do not put credentials in frontend files or commit them.

Existing user rows are migrated to the `STAFF` role. New self-service registrations receive the `CUSTOMER` role. Administrators can create staff logins from the Team page.

Staff log in with their unique username or email address. Administrators manage staff on the Team page; changing a staff password or deactivating an account revokes that account's active sessions. Staff can review their own profile and change their password from My account. Account roles are set only by server-side provisioning and cannot be changed through staff self-service.

Contact information in the footer accepts `PROJECT_EMAIL`, `PROJECT_PHONE`, `PROJECT_ADDRESS`, and `PROJECT_HOURS`. The defaults are clearly marked demo details. Social profile links are intentionally not configured; no project accounts are fabricated.

## Workflow

1. Sign in as an administrator and add inventory and supplier records.
2. Staff can record sales, adjust stock, and review dashboard and restock suggestions.
3. Customers register, browse available products, add quantities to a cart, and place an order.
4. Checkout validates live stock and persists the order and item snapshots transactionally; a PDF receipt and invoice record are generated after commit.
5. Customers view order history and download receipts. Administrators search/filter orders and update status.
6. Administrators review feedback and contact messages and download CSV reports.

## Demand forecasting and stock alerts

The dashboard forecast uses the existing sales table and excludes sales attached to cancelled orders. It buckets the last 30 calendar days by product, including days with no recorded sales, then applies increasing weights to more recent days. Forecast totals are rounded up to whole units. At least seven distinct sale days in that 30-day window are required; otherwise the dashboard shows historical/current totals but does not invent a forecast or stock recommendation. Forecasts are estimates, not guaranteed sales. Recommended stock is the 30-day forecast plus the product's existing `reorder_level`.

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

The floating assistant is part of the shared single-page interface, so it remains available across the home, dashboard, inventory, sales, restock, and about views. It uses Java keyword/phrase rules, normalization, and one-character product-token typo matching; it does not call an external AI service.

`ChatbotService` reads products through `ProductDao`, restock/demand estimates through `InventoryService`, and sales through `SaleDao`. `SaleDao` provides read-only date-range and all-time aggregates; no chatbot request writes to inventory, sales, orders, or a new table. Customer accounts can ask for public product availability/prices and website help. Internal stock-risk, restock, and sales analytics require staff access. Customer details are not included in chatbot responses.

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

No screenshots are currently included in this repository. Add current application screenshots here after launching with representative demo data.

## API overview

- Authentication/profile: `/api/auth/signup`, `/api/auth/login`, `/api/auth/me`, `/api/auth/password`, `/api/auth/logout`
- Administrator staff management: `/api/admin/staff` (list/create), `/api/admin/staff/{id}` (edit/delete), `/api/admin/staff/{id}/status`, `/api/admin/staff/{id}/password`, `/api/admin/staff/{id}/history?type=login|activity`
- Products, stock, sales, suggestions, restock requests, and dashboard: `/api/products`, `/api/sales`, `/api/suggestions`, `/api/requests`, `/api/report`
- Orders and receipts: `/api/orders`, `/api/orders/{orderId}`, `/api/orders/{orderId}/status`, `/api/orders/{orderId}/receipt`
- Suppliers and CSV reports: `/api/suppliers`, `/api/reports/{inventory|sales|orders|suppliers}`
- Feedback and contacts: `/api/feedback`, `/api/feedback/featured`, `/api/contact`
- Rule-based chatbot: `POST /api/chatbot/message`

The application is intended for local coursework evaluation. Configure HTTPS, privacy terms, contact details, account lifecycle controls, and payment processing before exposing it as a production store. Checkout currently records an unpaid order; it does not process payments.
