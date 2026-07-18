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

## Non-Functional Requirements
- **Architecture**: Fully reactive architecture (Spring WebFlux) for scalability.
- **Deployment**: Containerized deployment.
- **Security**: Stateless authentication using JWT.
- **Messaging**: Event-driven architecture utilizing Apache Kafka.
