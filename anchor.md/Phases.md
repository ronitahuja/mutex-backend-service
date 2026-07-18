# Development Roadmap

## Product Phases

- [COMPLETED] **Phase 1 - Foundation**: Spring Boot WebFlux setup, MongoDB integration, JWT auth, role-based access
- [COMPLETED] **Phase 2 - Core IDE**: Monaco editor backend support, Docker terminal service, WebSocket PTY, file tree management
- [COMPLETED] **Phase 3 - AI Integration**: Multi-LLM chat (OpenAI/Claude/Gemini), code indexing, embedding pipeline, MCP client
- [COMPLETED] **Phase 4 - Recruiter Platform**: Project management, candidate OTP access, screen recording, project sharing
- [COMPLETED] **Phase 5 - Admin & Tenant**: Admin dashboard, template management, tenant admin onboarding, recruiter provisioning
- [IN PROGRESS] **Phase 6 - Test Execution**: ExecutionController and TestCaseExecutionService exist but need full integration
- [PLANNED] **Phase 7 - Real-time Code Sync**: Live collaborative editing between recruiter and candidate
- [PLANNED] **Phase 8 - Analytics & Evaluation**: Candidate scoring, session analytics, performance metrics
- [PLANNED] **Phase 9 - Multi-tenant Workspace Isolation**: Tenant-scoped data isolation, custom branding per tenant
- [PLANNED] **Phase 10 - Production Hardening**: Rate limiting, audit logging, monitoring, horizontal scaling

## Developer Workflow Milestones

- [COMPLETED] **Hybrid Local Runtime**: Removed the backend from the development Compose stack; Spring Boot now runs locally while Redis, Kafka, and ZooKeeper remain in Docker.
- [COMPLETED] **Dependency Readiness**: Added Redis/Kafka/ZooKeeper health checks and host-accessible Redis/Kafka listeners.
- [COMPLETED] **Shared Infrastructure Reuse**: Added stable shared container/network naming and the persistent external `redis_data` volume.
- [COMPLETED] **Single Backend Entry Point**: `./run.sh` loads local configuration, prepares shared dependencies, and starts Maven from `main/`.
- [COMPLETED] **Compose Consolidation**: `main/compose.yaml` references the root infrastructure definition rather than maintaining a second divergent stack.
- [COMPLETED] **Anchor Handoff Refresh**: All backend and frontend anchor documents now describe the current full-stack workflow.
- [COMPLETED] **Dashboard Profile APIs**: Added authenticated, role-aware display-name updates for practice, recruiter, and tenant-admin accounts to support the shared frontend account menu.

## Current Focus

1. Preserve the hybrid local runtime while continuing Phase 6 test-execution integration.
2. Verify backend changes proportionally with Maven tests/builds and an application startup check when runtime configuration changes.
3. Keep frontend API/WebSocket compatibility at `localhost:8080`.

## Last Updated

2026-07-19
