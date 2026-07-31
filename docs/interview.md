# Candidate–Recruiter Interview Chat

Last reviewed: 2026-07-31

The interview module persists the project/candidate conversation used during
an active assessment. It is a REST-backed history and notification service;
the backend does not trust browser-supplied sender identity or timestamps.

## Endpoints

| Method and path | Role | Purpose |
|---|---|---|
| `GET /api/interview/chat/{projectId}/{candidateEmail}` | `RECRUITER` or `CANDIDATE` | Authorized paginated pair history |
| `POST /api/interview/chat` | `RECRUITER` or `CANDIDATE` | Save one authorized message |
| `GET /api/interview/chat/recruiter/notifications?after={instant}` | `RECRUITER` | Bounded cursor feed of candidate-authored messages |

Security configuration permits only authenticated recruiter/candidate roles.
Every operation additionally performs tenant, project, pair, and lifecycle
authorization.

## Message Model

`InterviewChat` is stored in `interview_chats` with:

- `id`;
- `active`;
- `tenantId`;
- recruiter `projectId`;
- normalized `candidateEmail`;
- server-derived `sender` (`RECRUITER` or `CANDIDATE`);
- trimmed message;
- server-generated `timestamp`.

The browser cannot choose persisted `active`, tenant, sender, timestamp, or ID
as authority.

Indexes support:

```text
tenantId + active + sender + timestamp + _id
tenantId + projectId + candidateEmail + active + timestamp
```

The first supports recruiter notification cursor reads; the second supports
bounded pair history.

## Save Contract

`POST /api/interview/chat` accepts the transport-shaped `InterviewChat`
payload for compatibility, but `InterviewChatService.saveMessage` rebuilds the
document after validation.

Required behavior:

1. `projectId` must be nonblank.
2. Message is trimmed and must contain 1–2,000 characters.
3. Tenant is taken from authenticated request scope.
4. Candidate sender email is taken from the authenticated candidate.
5. Recruiter sender is derived from `ROLE_RECRUITER`.
6. Timestamp is `Instant.now()` on the server.
7. The exact project/candidate pair is authorized before persistence.

A candidate cannot use a request-body `candidateEmail` to send into another
candidate's room. A recruiter may select the target candidate email, but only
for a project the recruiter owns and for which a candidate access row exists.

## Candidate Authorization

Candidate chat authorization requires:

- candidate JWT scoped to the same tenant and project;
- normalized authenticated email equal to the chat candidate;
- newest active `ProjectSession` for tenant/project/candidate;
- canonical session status `ACTIVE`; and
- future `expiresAt`.

Ordinary Run and Submit preserve `ACTIVE`, so candidate chat remains available
after either action. Chat must not return `Candidate chat is no longer active`
merely because the candidate submitted tests.

Explicit Finish Test, timeout, scheduled expiry, revocation, tenant
deactivation, or an elapsed deadline blocks new candidate reads/writes as
appropriate. A future legacy `SUBMITTED` session is normalized through the
candidate workspace/session flow before chat continues; chat itself does not
silently reopen arbitrary ended data.

## Recruiter Authorization

Recruiter history/message access requires:

1. Authenticated recruiter tenant.
2. Active recruiter-owned project matched by tenant and owner ID.
3. Candidate access existence for the normalized email.

Unauthorized or cross-owner pair reads return a not-found style response so
the endpoint does not disclose whether another recruiter's project or
candidate conversation exists.

Recruiter access to persisted history does not require the candidate session
to remain live. This permits authorized review after Finish Test or deadline
completion. Live-chat controls in the frontend remain active-session-only.

## Paginated History

History accepts:

```text
page=0
size=50
search=
```

`PageSpec` validates the page and bounds size to the shared maximum. Mongo
filters by:

```text
active=1
tenantId
projectId
normalized candidateEmail
optional escaped message regex
```

The database query requests newest-first timestamp order for pagination. The
service reverses a descending page before returning it so messages within the
visible page render chronologically.

The response is:

```text
ApiResponse<PageResponse<InterviewChat>>
```

The service never loads the entire conversation into memory.

## Recruiter Notification Feed

The notification endpoint accepts an ISO-8601 `after` cursor. It aggregates:

1. Active messages in the recruiter tenant.
2. Candidate-authored messages only.
3. `timestamp > after`.
4. Ascending `timestamp`, then `_id`.
5. Lookup into active projects.
6. Exact recruiter ownership.
7. Maximum 100 messages.

The caller cannot submit project IDs to widen the feed. Ownership is derived
from the authenticated recruiter.

## Relationship to Candidate Completion

Chat history is durable evidence and is not deleted by ordinary Submit or
Finish Test. Lifecycle effects are:

| Event | Candidate can send more | Recruiter can read history | Stored history |
|---|---|---|---|
| Run | Yes | Yes | Preserved |
| Ordinary Submit | Yes | Yes | Preserved |
| Finish Test | No | Yes | Preserved |
| Timeout completion | No | Yes | Preserved |
| Scheduled expiry | No | Yes, while project/access ownership remains | Preserved |
| Revocation/project deletion | No | Subject to current ownership/active filters | Soft-delete policy applies |

## Security and Privacy

- Message bodies are not written to request lifecycle logs.
- Candidate email is normalized before queries and persistence.
- Sender and timestamp are server-owned.
- Pair access is tenant scoped.
- Search uses escaped patterns.
- Message size is bounded.
- Notifications are capped and ownership-filtered in Mongo aggregation.
- Candidate chat activity never extends `ProjectSession.expiresAt`.

## Verification Expectations

Tests for this module should cover:

- candidate identity mismatch;
- recruiter wrong-owner access;
- missing candidate access;
- ordinary Submit preserving active chat;
- Finish/timeout/expiry denying new candidate messages;
- server-derived sender/timestamp;
- 2,000-character bound;
- chronological page projection;
- notification ownership and 100-row cap.

The complete backend suite passed on 2026-07-31 with 260 tests, zero failures,
errors, or skips.
