# Smart Irrigation System

A full-stack precision irrigation application built with Java 25, Maven,
HTML, CSS, and JavaScript. It includes sensor monitoring, irrigation
predictions, crop management, weather data, password reset by email,
administration tools, a chatbot, and text-to-speech.

## Features

- User registration, login, logout, roles, sessions, and password reset
- Soil moisture, temperature, humidity, and rainfall sensor readings
- Random Forest irrigation predictions with agronomic safety overrides
- Logistic Regression, Random Forest, and vector-search model comparisons
- Crop creation, listing, updating, and deletion
- Live weather lookup using Open-Meteo
- Protected admin statistics, users, and audit logs
- Verified inbound telemetry webhooks
- AI chat with a local Tamil/English fallback
- Responsive PWA frontend with offline service-worker support

## Technology

| Area | Technology |
|---|---|
| Backend | Java 25, JDK HTTP server |
| Build | Maven |
| Database | PostgreSQL/Supabase or embedded H2 |
| Password security | BCrypt |
| Machine learning | Logistic Regression, Random Forest, and vector search |
| Frontend | HTML5, CSS3, vanilla JavaScript |
| Email | Jakarta Mail/Angus Mail with SMTP |
| Deployment | Docker, Docker Compose, and Nginx |

## Project Structure

```text
smart-irrigation-system-java/
|-- pom.xml
|-- backend-java/
|   |-- pom.xml
|   |-- Dockerfile
|   |-- docker-compose.yml
|   |-- .env.example
|   |-- public/                 Frontend pages, CSS, JavaScript, and PWA assets
|   |-- src/main/java/com/smartirrigation/
|   |   |-- App.java             Application entry point and routes
|   |   |-- Database.java        PostgreSQL/H2 connection and schema setup
|   |   |-- handlers/            REST API and static-file handlers
|   |   |-- model/               Irrigation and vector models
|   |   `-- util/                JSON, email, and NLP utilities
|   `-- src/test/java/com/smartirrigation/
`-- database/
    `-- training_dataset.csv
```

## Prerequisites

- JDK 25
- Maven 3.9 or newer
- Docker and Docker Compose for container deployment
- A PostgreSQL/Supabase database for shared or production use

Check the local tools:

```powershell
java -version
mvn -version
docker --version
```

## Local Setup

### 1. Configure the environment

Copy the example file in `backend-java/`:

```powershell
cd backend-java
Copy-Item .env.example 
```

For a local run, the database can run in embedded H2 mode without database
configuration. Configure `DB_URL`, `DB_USER`, and `DB_PASSWORD` when a
PostgreSQL database is required. Do not commit `.env` or real credentials.

Optional environment variables:

| Variable | Purpose |
|---|---|
| `PORT` | HTTP server port; default is `5000` |
| `FORCE_LOCAL_DB` | Force the embedded H2 database |
| `REQUIRE_REMOTE_DB` | Prevent fallback to H2 when remote database access is required |
| `LOCAL_DB_URL` | Override the local H2 JDBC URL |
| `SMTP_HOST`, `SMTP_PORT` | SMTP server settings |
| `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` | SMTP credentials and sender |
| `GEMINI_API_KEY`, `OPENAI_API_KEY`, `GROQ_API_KEY` | Optional AI provider API keys |
| `WEBHOOK_SECRET` | HMAC secret for telemetry webhooks |
| `ADMIN_SECRET_KEY` | Admin bootstrap secret |
| `DEBUG_VECTORS` | Enable `/debug/vectors` |

If SMTP or an AI provider is not configured, the application uses its built-in
development/email fallback or local NLP chat engine.

### 2. Run with Maven

From the repository root:

```powershell
mvn -pl backend-java -am clean package
mvn -pl backend-java -am exec:java -Dexec.mainClass="com.smartirrigation.App"
```

Alternatively, build and run the standalone JAR from `backend-java/`:

```powershell
cd backend-java
mvn clean package
java -jar target/smart-irrigation-backend.jar
```

Open:

- Application: http://localhost:5000/
- Default frontend route: http://localhost:5000/index.html

Set another port with `PORT`:

```powershell
$env:PORT="8081"
java -jar target/smart-irrigation-backend.jar
```

## Docker Deployment

The Compose configuration starts two Java backend containers and an Nginx
load balancer on port `8080`.

In `backend-java/.env`, set:

```text
DB_URL=jdbc:postgresql://host:5432/database
DB_USER=database_user
DB_PASSWORD=database_password
```

Then start the stack:

```powershell
cd backend-java
docker compose up --build
```

Open http://localhost:8080/. Nginx uses client-IP affinity because some
application sessions are process-local.

Stop the stack:

```powershell
docker compose down
```

## Render Deployment

Use the repository-level `render.yaml` Blueprint:

1. Push the repository to GitHub.
2. In Render, choose **New > Blueprint** and select the repository.
3. Review and apply `smart-irrigation-db` and `smart-irrigation-system`.
4. Configure optional secrets in the Render service environment: SMTP,
   AI-provider API keys, `WEBHOOK_SECRET`, and `ADMIN_*` values.

The service runs with `REQUIRE_REMOTE_DB=true`, so deployments require the
managed PostgreSQL database to be reachable. Render's `PORT` variable is read
automatically. `/api/health` is used as the service health check.

## Database Behavior

- PostgreSQL is used when `DB_URL` is configured and reachable.
- H2 is used as an embedded fallback for local development unless
  `REQUIRE_REMOTE_DB=true`.
- The embedded database is stored as `smart_irrigation_local.mv.db` relative
  to the working directory.
- The application initializes required tables and schema additions at startup.

To force H2 for tests or local work:

```powershell
$env:FORCE_LOCAL_DB="true"
java -jar target/smart-irrigation-backend.jar
```

## Tests

Run all backend tests:

```powershell
mvn -pl backend-java test
```

## Main API Routes

| Route | Purpose |
|---|---|
| `/api/signup`, `/api/login`, `/api/logout` | Authentication |
| `/api/auth/me` | Current authenticated user |
| `/api/auth/forgot-password/*` | Request and verify password-reset OTP |
| `/api/sensors/latest`, `/api/sensors/history` | Sensor data |
| `/api/sensors/simulate` | Generate a simulated sensor reading |
| `/api/irrigation/predict` | Predict irrigation state |
| `/api/irrigation/toggle`, `/api/irrigation/status` | Manual irrigation control |
| `/api/irrigation/history`, `/api/irrigation/model` | Irrigation logs and model details |
| `/api/irrigation/vector-search` | Vector-similarity lookup |
| `/api/crops`, `/api/crops/{id}` | Crop collection and item operations |
| `/api/weather` | Live weather lookup |
| `/api/chat`, `/api/tts` | Chat assistant and speech output |
| `/api/admin/users`, `/api/admin/stats`, `/api/admin/audit-logs` | Admin operations |
| `/api/webhooks/telemetry` | HMAC-verified telemetry webhook |

Most data and action endpoints require authentication. Admin endpoints require
an admin role.

## Machine Learning

The irrigation model is trained at startup:

- Generates 10,000 synthetic, FAO-56-inspired samples
- Uses an 80/20 shuffled training/test split
- Compares Logistic Regression, Random Forest, and vector search
- Uses the Random Forest as the active model
- Applies moisture and rainfall safety limits to predictions
- Exports a training dataset to `database/` and `public/`

The model is an educational decision-support system and does not replace
validated agronomy or field calibration.
