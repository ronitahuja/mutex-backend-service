# Product Requirements Document (PRD)

## Platform Overview
Mutex is a B2B and B2C vibecoding interview platform.

## Target Audience
- **B2B**: Companies conducting coding interviews via recruiter dashboards.
- **B2C**: Individual developers practicing coding challenges.

## Role Hierarchy
The platform uses a 4-tier role hierarchy:
1. **Admin**: Superadmin and platform owner.
2. **Tenant Admin**: Company account managers.
3. **User/Recruiter**: Interviewers and company recruiters.
4. **Candidate/Practice User**: Interviewees and self-practice users.

## Core Features
Based on the existing codebase, Mutex offers the following core capabilities:
- **Live IDE**: Built with Monaco editor backend support.
- **Docker-based Code Execution**: Secure, isolated code execution environments.
- **AI Copilot Chat**: Multi-LLM support including OpenAI, Claude, and Gemini.
- **Screen Recording & Proctoring**: Capability to record video chunks for candidate proctoring.
- **Real-time Terminal**: Interactive terminal streaming via WebSockets.
- **Authentication**: OTP-based access for candidates.
- **Project Management**: Template management, test case execution, and recruiter project sharing.
- **Tenant Onboarding**: Tenant admin onboarding and recruiter provisioning.
- **Dashboard Account Profiles**: Authenticated users can update their display name and sign out through the shared frontend account experience.

## Non-Functional Requirements
- **Architecture**: Fully reactive architecture (Spring WebFlux) for scalability.
- **Production Deployment**: The production service may be containerized, independently of the local-development workflow.
- **Local Development**: Spring Boot must run directly on the developer laptop while Redis, Kafka, and ZooKeeper remain containerized and reusable.
- **Security**: Stateless authentication using JWT.
- **Messaging**: Event-driven architecture utilizing Apache Kafka.
- **Configuration**: Secrets and external endpoints must come from environment variables; `MONGODB_URI` is required for the current Atlas-backed workflow.
- **Developer Experience**: A single `./run.sh` command must prepare dependency infrastructure and start the local backend on port `8080`.

## Local Development Acceptance Criteria

- `docker compose config` resolves to only `zookeeper`, `kafka`, and `redis`; it does not contain a backend application service.
- Redis and Kafka are reachable by the local Java process through ports `6379` and `9092` respectively.
- Compose health checks gate backend startup so dependency readiness is deterministic.
- Kafka advertises a host listener for the laptop and an internal listener for Docker networking.
- The Java command for `MainApplication` runs from the local JDK/Maven classpath rather than inside a backend container.
- Redis data survives ordinary container recreation through the named `redis_data` volume.
- Existing shared infrastructure can be reused without unnecessary teardown or image rebuilds.

## Operational Constraints

- The sibling web service assumes the local API is available at `http://localhost:8080`.
- A port conflict must be resolved by identifying the listener; unrelated processes must never be terminated automatically.
- Local development documentation must never contain real database credentials, cloud keys, API keys, or JWT secrets.

## Profile Update Acceptance Criteria

- Learner and recruiter JWTs can update only their own display name through authenticated `PUT /api/auth/me`.
- Tenant-admin JWTs can update only their own display name through `PUT /api/tenant-admin/me`.
- Names are trimmed, validated to 2–120 characters, persisted reactively, and returned in sanitized API responses.
- Candidate accounts cannot use the shared account update endpoint, and the endpoint does not alter login email or password.

## Last Updated

2026-07-19
