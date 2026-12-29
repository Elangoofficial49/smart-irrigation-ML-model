<div align="center">

# AgroPulse

### Smart irrigation insights for more informed growing

An interactive precision-irrigation application for monitoring field conditions,
exploring irrigation recommendations, and managing crop operations.

[Open the live application](https://smart-irrigation-system-znj7.onrender.com)
&nbsp; · &nbsp;
[Health check](https://smart-irrigation-system-znj7.onrender.com/api/health)

</div>

> [!IMPORTANT]
> The live Render deployment is currently being debugged. Some features may be
> unavailable or behave unexpectedly while deployment issues are being resolved.

## Contents

[Overview](#at-a-glance) · [Local setup](#get-started-locally) ·
[Configuration](#configuration) · [Render](#deploy-to-render) ·
[API](#api-overview) · [Machine learning](#machine-learning-notes) ·
[Tests](#run-tests)

## At a glance

AgroPulse combines a Java REST API, a responsive web interface, and an
irrigation decision-support model in one application. It brings sensor readings,
crop records, weather information, and irrigation recommendations together in
a single operational dashboard.

### What you can do

| Monitor | Decide | Manage |
| --- | --- | --- |
| Review soil moisture, temperature, humidity, rainfall, and sensor history. | Explore irrigation predictions and model information. | Maintain crop records, accounts, and administrative audit data. |
| Check field and irrigation status. | Compare model outputs and use safety overrides as decision support. | Use password reset, telemetry webhooks, and the assistant tools. |

Other features include weather lookups, a chatbot with a local Tamil/English
fallback, text-to-speech, and installable PWA support.

## Built with

| Layer | Technologies |
| --- | --- |
| Application server | Java 25, JDK `HttpServer` |
| Web client | HTML, CSS, vanilla JavaScript |
| Persistence | PostgreSQL for shared deployments; embedded H2 for local development |
| Machine learning | Random Forest, Logistic Regression, and vector similarity |
| Authentication | Session-based authentication and BCrypt password hashing |
| Email | Brevo transactional email API |
| Build and tests | Maven, JUnit 5 |
| Hosting | Render Blueprint and Docker |

## Get started locally

### Requirements

- JDK 25
- Maven 3.9 or newer

Verify your tools:

```powershell
java -version
mvn -version
```

### Run the application

From the repository root in PowerShell:

```powershell
cd backend-java
Copy-Item .env.example .env
mvn clean package
java -jar target/smart-irrigation-backend.jar
```

Then open:

- **Application:** <http://localhost:5000/>
- **Health check:** <http://localhost:5000/api/health>

The server reads the port from `PORT` and defaults to `5000`. To use another
port in PowerShell:

```powershell
$env:PORT = "8081"
java -jar target/smart-irrigation-backend.jar
```

The local database can use embedded H2. Configure PostgreSQL values in `.env`
when you want to use a shared database. Keep `.env` local and never commit real
credentials.

## Configuration

Set values in `backend-java/.env` for local development or in the hosting
provider's environment settings for deployment. Environment variables take
precedence over local `.env` values.

| Variable | Purpose |
| --- | --- |
| `PORT` | HTTP port; defaults to `5000`. Render provides this automatically. |
| `DB_URL` | PostgreSQL JDBC URL. |
| `DB_USER`, `DB_PASSWORD` | Database credentials when not embedded in `DB_URL`. |
| `REQUIRE_REMOTE_DB` | Disable H2 fallback when the remote database is unavailable. |
| `FORCE_LOCAL_DB` | Force embedded H2; useful for local work and tests. |
| `LOCAL_DB_URL` | Optional H2 JDBC URL override. |
| `TRUST_PROXY` | Trust forwarded client IP headers when behind a proxy. |
| `BREVO_API_KEY` | Brevo transactional email API key for password-reset email. |
| `BREVO_SENDER_EMAIL` | Verified sender email address in Brevo. Falls back to `SMTP_FROM` when omitted. |
| `BREVO_SENDER_NAME` | Optional sender display name; defaults to `AgroPulse`. |
| `GEMINI_API_KEY`, `OPENAI_API_KEY`, `GROQ_API_KEY` | Optional AI provider credentials. |
| `WEBHOOK_SECRET`, `WEBHOOK_FARM_USER` | Optional telemetry webhook verification and account configuration. |
| `ADMIN_USERNAME`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Optional administrator account bootstrap settings. |
| `ADMIN_SECRET_KEY` | Optional signup key for assigning the administrator role. |
| `DEBUG_VECTORS` | Set to `true` to expose the vector-debug endpoint. |

### Password reset email

Set `BREVO_API_KEY` and `BREVO_SENDER_EMAIL` in `backend-java/.env` for local
development or in the Render service's **Environment** settings for deployment.
The sender address must be verified in Brevo. Keep the API key out of source
control; the application cannot use a developer's local `.env` file after
deployment. Review the Render service logs for Brevo configuration or API
status errors if an email does not arrive. Check the recipient's spam folder as well.

Use unique administrator credentials in production; do not deploy sample
credentials from `.env.example`.

## Deploy to Render

The repository-level [`render.yaml`](../render.yaml) Blueprint provisions a
web service and managed PostgreSQL database. The web service is built from
[`Dockerfile`](./Dockerfile) using Java 25.

1. Push the repository to GitHub.
2. In Render, choose **New → Blueprint** and connect the repository.
3. Review the services defined by `render.yaml` and apply the Blueprint.
4. Add optional production settings (such as Brevo API, AI provider, and webhook
   credentials) to the web service's environment.
5. Wait for the deployment to finish, then open the live application.

Render supplies `PORT`; the application listens on that port. The service uses
`/api/health` for its health check and requires the managed PostgreSQL database
when `REQUIRE_REMOTE_DB=true`.

## API overview

The API is served by the same application as the web client.

| Area | Routes |
| --- | --- |
| Health | `GET /api/health` |
| Authentication | `/api/signup`, `/api/login`, `/api/logout`, `/api/auth/me` |
| Password reset | `/api/auth/forgot-password/request`, `/api/auth/forgot-password/verify`, `/api/auth/forgot-password/reset` |
| Sensors | `/api/sensors/latest`, `/api/sensors/history`, `/api/sensors/simulate` |
| Irrigation | `/api/irrigation/predict`, `/toggle`, `/status`, `/history`, `/model`, `/vector-search` |
| Crops | `/api/crops`, `/api/crops/{id}` |
| Weather and assistant | `/api/weather`, `/api/chat`, `/api/tts` |
| Administration | `/api/admin/users`, `/api/admin/stats`, `/api/admin/audit-logs` |
| Telemetry integration | `/api/webhooks/telemetry` |

Most data and action routes require authentication. Administrative routes require
an administrator account; the telemetry endpoint verifies signed requests.

## Machine-learning notes

The irrigation model is trained when the application starts. It generates
10,000 synthetic, FAO-56-inspired samples, uses an 80/20 shuffled train/test
split, and compares Logistic Regression, Random Forest, and vector similarity.
Random Forest is the active prediction model, with moisture and rainfall safety
overrides applied to its recommendations.

The generated training data is exported under `database/` and `public/`.
Recommendations are educational decision support; they are not a substitute
for agronomic expertise, field measurements, or local calibration.

## Run tests

From the repository root:

```powershell
mvn -pl backend-java test
```

## Project layout

```text
smart-irrigation-system-java/
├── pom.xml
├── render.yaml
├── database/
│   └── training_dataset.csv
└── backend-java/
    ├── Dockerfile
    ├── pom.xml
    ├── public/                 Web pages, styles, scripts, and PWA assets
    └── src/
        ├── main/java/com/smartirrigation/
        │   ├── App.java        Application entry point and HTTP routes
        │   ├── Database.java   PostgreSQL/H2 setup and schema initialization
        │   ├── handlers/       API and static-file handlers
        │   ├── model/          Irrigation and vector models
        │   └── util/           Email, JSON, and language utilities
        └── test/java/          Unit and model tests
```
