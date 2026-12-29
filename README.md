# Smart Irrigation System

A Java full-stack smart irrigation application with a REST API, embedded
frontend, PostgreSQL/H2 database support, sensor simulation, irrigation
machine-learning models, weather integration, crop management, authentication,
administration, chatbot, and text-to-speech features.

## Getting Started

### Prerequisites

- JDK 25
- Maven 3.9 or newer
- Docker and Docker Compose (optional)

### Run locally

```powershell
cd backend-java
Copy-Item .env.example .env
mvn clean package
java -jar target/smart-irrigation-backend.jar
```

Open http://localhost:5000/. The application uses the embedded H2 database
when no remote PostgreSQL database is configured.

### Run tests

```powershell
mvn -pl backend-java test
```

### Run with Docker Compose

Configure `DB_URL`, `DB_USER`, and `DB_PASSWORD` in `backend-java/.env`, then:

```powershell
cd backend-java
docker compose up --build
```

Open http://localhost:8080/.

## Documentation

See [backend-java/README.md](backend-java/README.md) for complete setup,
configuration, API, database, Docker, and machine-learning details.

## Deploy to Render

The repository includes a Render Blueprint at `render.yaml`. It creates the
Java Docker web service and a managed PostgreSQL database.

1. Push this repository to GitHub.
2. In Render, select **New > Blueprint** and connect the repository.
3. Apply the blueprint. Render provides `DB_URL` from the PostgreSQL service.
4. Wait for the first deployment, then open the generated `*.onrender.com` URL.
5. Add an optional Render environment variable `RENDER_EXTERNAL_URL` only when
   integrating a service that needs to know the public application URL.

Render supplies `PORT`; the application listens on it automatically. The
health endpoint is `GET /api/health`.
