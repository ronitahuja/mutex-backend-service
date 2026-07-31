# Terminal, Project Image, and Container Lifecycle

Last reviewed: 2026-07-31

## Recruiter-Time Project Images

The Spring Boot backend uses Docker Java against the configured `docker.host`, defaulting to `unix:///var/run/docker.sock`.

Docker images are prepared before candidates join, but only from an explicit
preparation commit:

- Wizard navigation, draft identity creation, activation selection, ZIP upload,
  and starter-file edits persist data without invoking Docker.
- `PUT /api/recruiter/projects/{projectId}/finalize` saves the complete recruiter
  payload and synchronously builds the archived project image once.
- Owner-scoped project preparation/retry may rebuild legacy or failed projects.

`ProjectImageService` serializes builds per project and uses a unique immutable tag for every revision. Each artifact mapping is persisted in MongoDB collection `project_images` with `BUILDING`, `READY`, `FAILED`, or `RETIRED` state, archive/Dockerfile provenance, Docker image ID, and timestamps. Docker layer bytes remain in the configured Docker engine. `Project.imageStatus` and `Project.currentImageId` point to the published revision.

A replacement becomes current only after Docker reports a successful image ID and the READY mapping is saved. The former READY mapping is then retired and its old Docker tag is removed. If replacement fails, its mapping is marked FAILED, the previous image is not retired, and the project is not candidate-ready.

The recruiter Dockerfile remains authoritative for its base image, dependencies, command, and final user. The prepared build adds an editable copy of the starter project at `/workspace`, then restores the recruiter Dockerfile's final user.

Project dotenv values are deliberately not copied into that build context or baked into an image layer. Final save validates/encrypts them and snapshots the ciphertext/revision on the immutable `ProjectImage` mapping. Candidate container creation decrypts only the selected READY mapping and passes its normalized `KEY=VALUE` entries through Docker environment configuration. No `.env` file is created in `/workspace`, and public project/session APIs never return the values.

Obvious environment-inspection commands such as `env`, `printenv`, `/proc/*/environ`, `process.env`, and `os.environ` are never automatically allowed by `TerminalCommandPolicy`; they require recruiter review. This is defense in depth, not a cryptographic boundary: code running inside a container can generally inspect that container's process environment. Runtime credentials must therefore be assessment-scoped and short-lived; stronger secrecy from untrusted candidate code requires a separate secret-using service/broker rather than placing the credential in the candidate execution container.

## Candidate Workspace Creation

Candidate terminal setup requires:

- An authorized, unexpired `ProjectSession` owned by the verified candidate email.
- A project whose `imageStatus` is `READY`.
- The active READY `ProjectImage` referenced by `currentImageId`.

Candidate join never builds, pulls, retags, or falls back to a generic image. It creates an isolated container directly from the READY project image. If the mapping or local image is missing, setup returns actionable preparation feedback.

Provisioning is single-flight per candidate project-session. Concurrent WebSocket connections subscribe to one cached lookup/create/save operation instead of queueing blocking permits or competing Docker calls. The in-flight entry is removed when it terminates; a later reconnect then re-checks persistence and reuses the running container.

Interactive containers override the image entrypoint with a keep-alive shell process so short-lived recruiter commands cannot make the workspace exit before terminal attachment. They retain server-controlled TTY, `/workspace`, bridge network, memory/CPU limits, and random host bindings for ports 3000, 5173, 8080, and 4200.

The saved `TerminalSession` includes container ID/name, candidate/session binding, project-image mapping/tag, status, creation time, and deadline.

## Fixed Lifetime Contract

```text
ProjectAccess.startedAt + Project.estimatedMinutes = ProjectSession.expiresAt
ProjectSession.expiresAt = TerminalSession.expiresAt
```

Browser disconnect, terminal inactivity, an idle editor, or ordinary Submit
never ends the container early. Confirmed
`POST /api/candidate/projects/{sessionId}/finish` stops/removes it for explicit
early completion. New terminal sessions also schedule cleanup at the exact
persisted expiry; the timeout endpoint stops/removes every running container
before recording deadline completion. Exact-deadline and minute-based cleanup
remain idempotent fallback paths for offline/abandoned browsers and restarts,
and mark terminal rows `STOPPED`.

| Candidate event | Container action | TerminalSession status |
|---|---|---|
| WebSocket disconnect/reload | Keep workspace | `RUNNING` |
| Terminal inactivity | Keep workspace | `RUNNING` |
| Run tests | Execute inside current container | `RUNNING` |
| Ordinary Submit | Execute tests and keep workspace | `RUNNING` |
| Finish Test | Stop and remove every session container | `STOPPED` |
| Timeout endpoint | Stop and remove every session container | `STOPPED` |
| Exact/scheduled expiry | Stop and remove elapsed containers | `STOPPED` |

`DockerTerminalService.stopCandidateSession` first clears an in-flight
provisioning entry, then queries every `RUNNING` terminal row for the candidate
project-session. It sequentially stops and removes each container and persists
each row as `STOPPED`. This multi-row cleanup is intentional compatibility for
historical duplicate runtime rows.

Stop/remove operations are idempotent. Finish or timeout retry must not fail
merely because the container was already removed by an exact-deadline task.

## WebSocket Setup

`TerminalWebSocketHandler`:

1. Parses the supplied invitation-scoped JWT and rejects
   invalid/expired/non-candidate sockets.
2. Resolves the JWT tenant and rejects a deactivated organization before
   container or shell work.
3. Loads the same-email, token-project project session through the active, OTP-verified,
   fixed-deadline candidate-access guard.
4. Resolves the project's persisted READY image mapping.
5. Gets or creates the one deadline-bound container for that candidate session.
6. Rechecks that the WebSocket is still open before attaching a shell, so a development StrictMode/reload socket that already disconnected cannot create a second attachment.
7. Emits safe terminal-facing failure copy while retaining detailed infrastructure errors only in server logs.
8. Attaches a TTY shell and bridges xterm input/output.

There is no candidate-time Dockerfile/archive selection. Candidate email comes from the project session, never from a client container request.

The current browser transport still places the candidate JWT in the WebSocket
query string because browsers cannot add an Authorization header to the native
WebSocket constructor. The handler validates it, but a production-reviewed
short-lived socket ticket and restricted origin policy remain hardening work.

## Command Approval

`TerminalCommandPolicy` lets routine navigation, inspection, runtime, and
project build/test commands proceed immediately. It never treats shell
chaining, pipes, redirects, command substitution, destructive/privileged/
network commands, or write-capable Git operations as automatically allowed.

When review is required, the handler withholds Enter, stores one in-process
request containing project/session/candidate/command/time, and tells the
candidate that the recruiter was notified. The owning recruiter reads pending
requests from:

- `GET /api/terminal/approvals` for the authenticated recruiter's complete
  pending feed across owned projects.
- `GET /api/terminal/approvals/{projectId}`
- `POST /api/terminal/{sessionId}/approve-command?approved=true|false`

Both operations require `RECRUITER`; the service resolves project ownership
before returning or applying anything. Approval forwards the withheld Enter;
rejection sends Ctrl+C. The request is removed after one accepted decision or
when the candidate's last terminal socket closes.

The recruiter notification center also reads candidate-authored interview
messages after a cursor through
`GET /api/interview/chat/recruiter/notifications?after={ISO-8601 instant}`.
The query is limited to projects owned by the authenticated recruiter and is
ordered by message time.

Normal interview-chat history and writes pass through `InterviewChatService`.
Candidate access requires the authenticated email to own an active unexpired
project session. Recruiter access requires project ownership and an active
candidate grant. The server derives the persisted sender and timestamp and
does not trust those request-body fields.

Pending decisions are intentionally process-memory state because they refer to
a live shell line. A backend restart closes that shell; after reconnect, the
candidate must enter the command again. This workflow policy is not a security
sandbox, so container isolation/resource/network controls remain mandatory.

## Test Execution

Automated tests run in the candidate's existing running container. This evaluates the code the candidate actually edited and does not create a second pristine container. Test execution verifies candidate/session ownership, requires an unexpired session, and requires the candidate terminal to be open.

Tests never replace, stop, or remove the candidate workspace. The shared workspace remains alive until its fixed interview deadline.

`POST /api/execution/projects/{sessionId}/run` returns the current result only.
`POST /api/candidate/projects/{sessionId}/submit` runs the same evaluator and
then stores latest passed/total/timing metrics on `ProjectSession`. Neither
operation changes terminal state.

The execution service resolves the newest tenant-scoped `RUNNING`
`TerminalSession` and uses its container ID. If none exists it returns:

```text
Open the challenge terminal before running tests.
```

It never builds or starts a replacement container as an execution fallback.

## Finish Test Runtime Contract

`ProjectSessionService.finishProjectSession` invokes
`stopCandidateSession(sessionId)` before persisting `COMPLETED`. If Docker
cleanup fails, the finish request must not claim a fully completed transition
while a known runtime remains. On success:

```text
ProjectSession.status = COMPLETED
ProjectSession.submittedAt = server current time
TerminalSession.status = STOPPED
```

Latest ordinary-submission metrics are not cleared or recomputed by Finish.
Screen capture finalization is initiated by the browser before `/finish`; the
terminal service has no authority over browser MediaRecorder state.

## Deadline Close Contract

Terminal setup reuses `ProjectSessionService.getAuthorizedCandidateSession`,
so the persisted candidate deadline is checked before Docker provisioning or
shell attachment. Expected authorization failures close the socket with a
stable private WebSocket code:

- `4001`: the fixed interview deadline has expired.
- `4003`: candidate terminal access is forbidden or unauthorized.
- `4004`: the candidate session no longer exists.
- `4008`: the owning tenant was deactivated; the browser must clear the
  ordinary session and show contact-administrator guidance.

These closes are terminal and the browser must not reconnect. Unexpected
infrastructure failures remain retryable. Expected deadline rejection is
logged once at informational level rather than producing repeated exception
stacks.

## Safety and Cleanup

- Docker and ZIP/filesystem blocking work runs on bounded elastic.
- ZIP build extraction rejects paths escaping the temporary build root.
- ZIP build extraction rejects secret-key files, oversized expansion, and
  excessive archive entries.
- Candidate file trees omit `.mutex-runtime.Dockerfile`, `.env`, `.env.*`, and
  `*.env`. Direct candidate reads and writes to the same protected names return
  not found, so guessing a hidden path cannot bypass the tree filter.
- The generated runtime Dockerfile removes itself from `/workspace` after the
  build context is copied. Runtime environment values remain Docker
  environment injection and are never materialized as candidate-visible env
  files.
- Partial container start/persistence failure removes the orphan container.
- Failed unpublished and retired image tags are cleaned up without replacing the published mapping prematurely.
- Stop/remove operations remain idempotent.
- No client may supply an image, image mapping, container ID, host port, resource limit, or Docker command.
- Bridge networking, WebSocket origin/query-token transport, signalling
  frame/rate bounds, and preview authorization still require further
  production hardening. Screen sender/receiver identity and ownership are
  validated before relay registration.
## Operational pagination

Pending command approvals are a bounded in-process operational queue exposed
as `PageResponse<CommandApprovalRequest>`. Global reads authorize every item
against recruiter project ownership before slicing. Candidate file-tree reads
enumerate only the requested 100-entry page and return a server-owned total;
protected env/runtime paths and dependency/build output are excluded.
