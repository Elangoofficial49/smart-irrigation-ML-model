# Smart Irrigation System

A Java full-stack smart irrigation application with a REST API, embedded
frontend, PostgreSQL/H2 database support, sensor simulation, irrigation
machine-learning models, weather integration, crop management, authentication,
administration, chatbot, and text-to-speech features.

## Getting Started

### Prerequisites

- JDK 25
- Maven 3.9 or newer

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

## Documentation

See [backend-java/README.md](backend-java/README.md) for the full feature
overview, setup and configuration guide, API routes, and deployment details.

## Deploy to Render

The repository includes a Render Blueprint at `render.yaml`. It creates a
Docker-based Java web service and a managed PostgreSQL database.

**Live application:** https://smart-irrigation-system-znj7.onrender.com

**Status:** Currently being debugged.

1. Push this repository to GitHub.
2. In Render, select **New > Blueprint** and connect the repository.
3. Apply the Blueprint. Render provides `DB_URL` from the PostgreSQL service.
4. Wait for deployment, then open the live application.

Render supplies `PORT`; the application listens on it automatically. The
health endpoint is `GET /api/health`.
