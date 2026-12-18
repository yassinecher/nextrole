# NextRole

**AI-assisted interview preparation and career development, with access to professional coaches.**

NextRole is a career platform built to support candidates across the job-search journey: preparing for interviews, improving professional materials, exploring opportunities and working with human coaches.

🌐 **Website:** https://thenextrole.tech

## Product areas

- **Interview preparation:** structured practice and AI-assisted feedback.
- **Professional coaching:** coach profiles, sessions and candidate support.
- **Career workflows:** candidate profiles, CVs, job opportunities and applications.
- **AI capabilities:** a dedicated AI service layer for model integrations and task-specific workflows.

The product is actively evolving. The website and repository may not expose every planned feature at the same time.

## Technical overview

The codebase is organized as a modular platform:

| Area | Technology |
|---|---|
| Backend services | Java 21, Spring Boot |
| Web application | Angular, TypeScript |
| Data | PostgreSQL |
| Messaging | RabbitMQ |
| Deployment | Kubernetes / k3s, Helm |
| Build and delivery | Jenkins, Docker / Jib |
| Email | Brevo integration |

The Maven parent project groups five backend modules: `account`, `gateway`, `ai`, `coach` and `career`. The Angular application is maintained in `web/`.

## Repository structure

```text
nextrole/
├── services/
│   ├── account/
│   ├── ai/
│   ├── career/
│   ├── coach/
│   └── gateway/
├── libs/
│   ├── platform-starter/
│   └── platform-test/
├── web/
├── deploy/
├── docker/
├── docs/
├── pom.xml
└── Jenkinsfile
```

## Documentation

- [Architecture notes](docs/architecture.md)
- [CV Studio plan](docs/cv-studio-plan.md)
- [Voice agent roadmap](docs/voice-agent-roadmap.md)

## Development

The repository includes an example environment file. Create your local `.env` from `.env.example` and provide your own credentials and service configuration. Never commit real secrets.

The root Docker Compose file currently provisions the PostgreSQL development database. Backend services and the Angular application can be run from their respective modules; consult their configuration and the deployment documentation before starting the full platform.

## Project status

NextRole is an evolving product. Architecture and feature documentation are maintained alongside implementation, and deployment configuration is included in this repository.

## Author

Developed by [Yassine Cherni](https://github.com/yassinecher).
