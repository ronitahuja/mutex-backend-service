# Project and Candidate Session Module

Last reviewed: 2026-07-31

## Domain Boundary

All assessment projects are recruiter-owned. Platform admins manage accounts, not project content. Candidates do not browse public templates or create empty projects.

`Project` contains recruiter ownership, metadata, source archive key, Dockerfile path, tests, estimated minutes, AI options, indexing/image lifecycle state, the current published image-mapping ID, and timestamps.

Optional project dotenv content is a write-only authoring field. The backend validates and normalizes it and stores AES-GCM ciphertext in the project's MongoDB `env` field plus a non-secret revision internally. It exposes only `environmentConfigured`. Omitting `environmentFile` preserves the existing value; an explicit empty string clears it. Neither recruiter nor candidate project/session responses include plaintext, ciphertext, or the revision.

`ProjectSession` is one invitation-scoped candidate attempt. It contains:

- Tenant ID, candidate email, and recruiter project ID.
- Status and mutable elapsed timer state.
- Terminal completion timestamp in `submittedAt`.
- Latest ordinary test-submission timestamp, passed/total count, and
  submission-elapsed seconds.
- `accessStartedAt`: the `ProjectAccess.startedAt` for this invitation.
- `expiresAt`: fixed interview deadline.

It does not copy source, tests, Dockerfile, archive details, or LLM options.
Those remain on the recruiter-owned `Project`; Docker state belongs to
`TerminalSession`.

`ProjectAccess` separately owns invitation delivery and join state. New/retried deliveries generate an opaque 256-bit URL token and persist only `invitationTokenHash`; raw token appears only in the emailed `/interview/{token}` link. Invitations move through `PENDING` to `INVITED`, or retryable `DELIVERY_FAILED`; retry rotates the token/hash. Successful token-scoped OTP login produces `JOINED`.

An active unjoined row without `invitationTokenHash` is a pre-token invitation and is returned as `LINK_UPDATE_REQUIRED`. Sharing that candidate again explicitly upgrades the same row and sends a fresh secure link; loading the access list has no delivery side effect.

After OTP verification, candidate session creation queries the newest active `ProjectSession` for the exact recruiter project and normalized candidate email using `findFirstByProjectIdAndUserIdAndActiveOrderByCreatedAtDesc(..., 1)`. A session from the same invitation start is resumed subject to its fixed deadline. An active session from an earlier invitation is marked `EXPIRED` before a fresh session is created.

Candidate OTP re-entry uses that same fixed deadline. When a current session
matches project, normalized email, and `accessStartedAt`, authentication checks
its stored `expiresAt` rather than recalculating from mutable recruiter project
duration. `COMPLETED` and elapsed sessions remain closed even if their date is
later edited. A future-deadline legacy `SUBMITTED` row created by the former
submit-ends-attempt behavior is the narrow compatibility exception and is
normalized back to `ACTIVE`.

## Recruiter Project APIs

Project CRUD, generation, upload, file/test management, invitations, LLM policy, and recordings are under `/api/recruiter/projects`. `ProjectService` always checks `Project.ownerId` against the authenticated recruiter.

Candidate recording upload/complete transports are narrow `CANDIDATE` exceptions under the recruiter path. The controller verifies candidate identity and `ScreenRecordingService` requires the exact active candidate session. MediaRecorder segments are staged under an R2-only ordered-parts prefix; completion assembles the single WebM object and removes those parts. Mongo stores one final `storageKey`, never a chunk-key array. Ordinary Submit runs project-owned tests and records latest result metrics while leaving recording/session active. Finish Test or timeout finalizes recording and terminal state. Recruiter access enrichment returns newest `sessionStatus` independently of terminal `completedAt`; combined with completed non-empty recording metadata, the sibling frontend can distinguish live, recording, and no-recording.

Deletion soft-deactivates the project and associated access and recording records. LLM configuration is embedded only in the project.

Candidate share returns sanitized processed access rows. Duplicate active Invited/Joined requests are idempotent and preserve OTP/start state; delivery failures remain stored and retryable. Share/access responses enrich each row with terminal `completedAt` and latest ordinary-submission time, passed/total tests, and elapsed seconds. `GET .../access` returns active rows newest-first so recruiter refresh restores the same candidates, authoritative status, completion time, and Results-tab metrics.

## Candidate Session APIs

All routes require role `CANDIDATE`:

| Method and path | Purpose | Lifecycle effect |
|---|---|---|
| `POST /api/candidate/projects` | Create or resume the exact invitation-scoped session | Creates `ACTIVE` or returns the resumable attempt |
| `GET /api/candidate/projects` | List owned candidate sessions | None |
| `GET /api/candidate/projects/{id}` | Read one owned session and server remaining time | May normalize resumable legacy state |
| `GET/PUT /api/candidate/projects/{id}/files/content` | Read or update an allowed workspace file | None |
| `GET /api/candidate/projects/{id}/tree` | Read paginated safe workspace paths | None |
| `GET /api/candidate/projects/{id}/download` | Download the owned project archive | None |
| `POST /api/candidate/projects/{id}/submit` | Run tests and persist latest result metrics | Remains `ACTIVE` |
| `POST /api/candidate/projects/{id}/finish` | Explicitly finish early | Stops runtime and writes `COMPLETED` |
| `POST /api/candidate/projects/{id}/timeout` | Complete at/past the fixed deadline | Stops runtime and writes terminal `SUBMITTED` |
| `PUT /api/candidate/projects/{id}/timer` | Persist elapsed seconds | Remains `ACTIVE` |

## Session Creation

`ProjectSessionService.createCandidateProjectSession`:

1. Requires role `CANDIDATE` and a nonblank recruiter project ID.
2. Loads exact `ProjectAccess` by project/email.
3. Requires `active == 1`, OTP verified, and non-null `startedAt`. An active row missing invitation verification returns `CANDIDATE_VERIFICATION_REQUIRED`; a valid candidate JWT by itself never bypasses this project-specific gate.
4. Loads the recruiter project.
5. Calculates `startedAt + estimatedMinutes`.
6. Rejects an already elapsed deadline or non-positive configured duration.
7. Returns the latest session when it belongs to the same invitation start,
   preserving its original deadline, latest results, and completion state.
8. Otherwise expires an earlier active session and creates a new invitation-scoped session.

The deadline is fixed once the session exists. Later recruiter edits to project duration must not change an in-progress session.

`POST /api/candidate/projects` is intentionally idempotent and is the frontend's single create/resume authority. It handles same-invitation resume and earlier-invitation retirement inside one access-checked operation, avoiding unsafe client inference from the candidate session list.

The preceding public entry APIs never accept candidate email/project. They resolve those identities from the SHA-256 hash of the opaque invitation token, and token verification returns the mapped project ID only after OTP success.

## Authorization on Every Session Operation

For a requested session, the service requires:

- Session exists with `active == 1`.
- JWT candidate email equals `ProjectSession.candidateEmail`.
- Exact project access exists, remains active, is OTP verified, and has a start time.
- `ProjectSession.accessStartedAt` equals current access start.
- `expiresAt` is still in the future.

Workspace mutations, execution, AI, interview chat, terminal, and screen
signalling additionally require the shared live-attempt predicate. The
candidate detail read may return ended metadata so the frontend can render a
terminal state, but an ended row is not writable or executable.

`ProjectResponse` includes `expiresAt` and ceiling-rounded server-calculated `remainingSeconds`; the frontend uses the latter for its countdown without timezone interpretation or early firing. At zero, the browser finalizes capture and calls the authenticated timeout endpoint. The backend accepts the at/past-deadline attempt idempotently, finalizes recording, stops/removes its containers, and persists `SUBMITTED` with `submittedAt = expiresAt`. An atomic 30-second scheduler marks an elapsed `ACTIVE` session `EXPIRED` only when that client completion never arrives.

Before that deadline, `/submit` may be called repeatedly. It first executes the
project's tests against the existing candidate terminal container. Each
successful call then
persists `lastSubmissionAt`, `lastSubmissionPassedTests`,
`lastSubmissionTotalTests`, and `lastSubmissionElapsedSeconds` without changing
`ACTIVE`. `/finish` is the separate early-completion endpoint: it stops the
runtime and persists `COMPLETED` at the actual finish time. A future-deadline
legacy `SUBMITTED` row is normalized to `ACTIVE` for compatibility.

`lastSubmissionElapsedSeconds` is server-calculated from
`accessStartedAt`—falling back to session `createdAt` for legacy data—to the
latest submission time. It is not the test suite's millisecond duration and is
not derived by the recruiter browser.

The server deadline is authoritative even when the browser has cached session
data or its timers were throttled. Candidate REST reads return `410 Gone`
after expiry, and terminal setup translates that same result into WebSocket
close code `4001`; neither path may continue provisioning or reconnecting.

## Files, Submit, Finish, and Timeout

File/tree operations are scoped through the authorized session before
Docker/R2 work. Container paths must remain normalized beneath `/workspace`,
and R2 keys remain under server-owned prefixes.

### Repeatable Submit

`POST /submit` returns `ApiResponse<ExecutionResult>` with message
`Tests completed`. The controller order is:

1. Execute recruiter-owned tests in the candidate's current running container.
2. Persist only the newest aggregate result/timing metrics.
3. Return the same execution result.

It does not set `submittedAt`, finalize recording, stop Docker, disable AI or
chat, or change session status. Public test cases may expose safe diagnostics;
hidden tests must not reveal commands, paths, expected values, or raw output.

### Explicit Finish Test

`POST /finish` is scoped from `CandidateRequestScope`, not request-body
identity. It accepts:

- `ACTIVE`;
- legacy `SUBMITTED`; or
- already `COMPLETED` as an idempotent success.

It rejects other ended states, stops/removes the candidate runtime through
`DockerTerminalService.stopCandidateSession`, and saves `COMPLETED` with
`submittedAt` equal to current server time. Latest ordinary-submission metrics
are preserved.

The frontend finalizes candidate capture before invoking this endpoint.
Recording completion remains independently candidate-authenticated; Finish
must not accept recording keys or candidate identity from the body.

### Deadline Timeout

`POST /timeout` rejects calls while `expiresAt` is still future. At/past the
deadline it:

1. Finalizes an existing recording when present.
2. Stops/removes every running container for the project session.
3. Saves status `SUBMITTED`.
4. Uses the authoritative `expiresAt` as `submittedAt`.
5. Advances persisted elapsed seconds to the fixed deadline when possible.

Retry is idempotent for terminal `SUBMITTED` or `COMPLETED` rows and still
ensures runtime cleanup.

The scheduled fallback does not impersonate a successful browser completion.
Every 30 seconds it atomically marks remaining elapsed `ACTIVE` attempts
`EXPIRED`; recruiter product projection distinguishes this abandoned/offline
state from `COMPLETED`.

## Session State Matrix

| Persisted state | Workspace access before deadline | Product access status | Meaning |
|---|---|---|---|
| `ACTIVE` | Allowed | `JOINED` | Candidate may edit, run, submit, chat, and share |
| Future legacy `SUBMITTED` | Normalized to `ACTIVE` | Becomes `JOINED` after normalization | Compatibility with old submit-ends-session data |
| `COMPLETED` | Denied | `COMPLETED` | Candidate explicitly finished |
| Deadline `SUBMITTED` | Denied | `COMPLETED` | Browser completed the timeout workflow |
| `EXPIRED` | Denied | `EXPIRED` | Offline/abandoned scheduler fallback |

Changing project duration or manually moving a deadline is not permission to
reopen `COMPLETED` or elapsed state.

## Recruiter Result Projection

`RecruiterController` scopes session lookup to tenant, project, normalized
candidate email, the exact invitation `accessStartedAt`, and `active == 1`.
From at most 100 matching compatibility rows it independently chooses:

- newest non-null `submittedAt` for `completedAt`;
- effective current session status;
- newest `lastSubmissionAt` row for the four Results metrics; and
- in-process `screenLive` sender presence.

`ProjectAccessResponse` exposes:

```text
completedAt
sessionStatus
screenLive
lastSubmissionAt
lastSubmissionPassedTests
lastSubmissionTotalTests
lastSubmissionElapsedSeconds
```

Ordinary Submit updates only the last-submission fields. `completedAt` remains
null until explicit Finish Test or deadline completion. The recruiter frontend
therefore does not derive completion or elapsed time from its own clock.

## Persistence

- `projects`: recruiter-owned project definitions.
- `project_access`: invitation, verification, start, and active state.
- `project_sessions`: candidate attempt, deadline, terminal completion, and
  latest ordinary-submission metrics.
- `terminal_sessions`: Docker container metadata and mirrored expiry.
- `project_images`: versioned project-to-Docker-image artifact mappings with BUILDING/READY/FAILED/RETIRED lifecycle, archive/Dockerfile provenance, and the encrypted environment snapshot/revision that belongs to that prepared runtime. Docker image bytes remain in the Docker engine.

Soft-delete uses integer `active` filters. `projectArchiveKey` contains the R2 object key for the owning project's ZIP archive.

`POST /api/recruiter/projects/draft` creates the empty owner-scoped draft and
returns its MongoDB identity before the authoring wizard opens. It uses safe
defaults and `Untitled Challenge`, so it remains visible and resumable even
when the recruiter leaves immediately or a later request fails. Debounced
ordinary updates persist its authoring fields without starting indexing or
Docker preparation.

A draft-to-`ACTIVE` update calls the same authoritative usable-index
verification used by candidate sharing: persisted indexing must be
`COMPLETED` with a positive chunk count and MongoDB `project_embeddings` must
contain a current-model document with non-empty content and `fileEmbedding`.
Direct API calls cannot activate a challenge while indexing is absent,
running, failed, or being replaced.

## Project list and file-tree pagination

Candidate project sessions and recruiter project/candidate directories are
server-paginated. Candidate and recruiter file-tree endpoints return
`PageResponse<String>` with a default/maximum page size of 100. Candidate
container enumeration excludes dependency/build directories plus dotenv and
generated runtime files before paging. Recruiter archive trees apply the same
dependency/build/cache hiding rules, and a project with no archive returns an
empty page without contacting R2. Uploaded project ZIPs are capped at 100 MB.
R2 archive tree reads collect only the requested response slice while counting
visible entries and reject project archives above 5,000 files. Full tree
traversal is reserved for background semantic indexing.

## Verification

Focused coverage includes repeatable submission, latest-result replacement,
active-status preservation, finish runtime teardown, timeout idempotency,
legacy future-`SUBMITTED` normalization, cross-invitation rejection, and
recruiter access-result projection. The complete backend suite passed on
2026-07-31 with 260 tests, zero failures, errors, or skips.
